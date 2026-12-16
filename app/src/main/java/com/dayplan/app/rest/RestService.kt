package com.dayplan.app.rest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 前台服务：累计亮屏时长，满 1 小时挂绿边、休息 20 分钟。
 * 同时把当天的时间线记成红绿段：[{s,e,k}]，k=w 亮屏，k=r 绿边。
 */
class RestService : Service() {

    private lateinit var store: RestStore
    private lateinit var overlay: OverlayController
    private lateinit var detector: ForegroundDetector

    private val handler = Handler(Looper.getMainLooper())

    private var screenOn = true
    private var lastTick = 0L
    private var lastNotif = 0L
    private var lastSave = 0L
    private var testUntil = 0L
    private var relaxed = false
    private var relaxedCheck = 0L

    private var usedMs = 0L
    private var breakEndsAt = 0L
    private var nextBreakMin = 20
    private var paused = false
    private var segments = JSONArray()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            screenOn = intent?.action != Intent.ACTION_SCREEN_OFF
            onScreenChanged()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            step()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = RestStore(this)
        overlay = OverlayController(this)
        detector = ForegroundDetector(this)

        store.rollDay()
        usedMs = store.usedMs
        breakEndsAt = store.breakEndsAt
        nextBreakMin = store.nextBreakMin
        paused = store.paused
        segments = store.segArray()

        val now = System.currentTimeMillis()
        if (breakEndsAt in 1 until now) {
            // 进程被杀期间休息已经结束
            breakEndsAt = 0L
            usedMs = 0L
        }

        createChannel()
        startForegroundCompat()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )

        lastTick = now
        RestState.running = true
        publish()
        updateNotification()
        handler.post(ticker)

        if (store.enabled) {
            WindowAlarm.schedule(this, store.activeStart, store.activeEnd)
        }

        if (breakEndsAt > now) showOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                WindowAlarm.cancel(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SKIP -> skipBreak()
            ACTION_REST_NOW -> if (breakEndsAt <= System.currentTimeMillis() &&
                TimeWindow.contains(store.activeStart, store.activeEnd)
            ) {
                beginBreak()
            }
            ACTION_PAUSE -> {
                paused = !paused
                save()
                publish()
                updateNotification()
            }
            ACTION_TEST -> testOverlay()
            ACTION_RELOAD -> {
                // 导入备份后：重读持久化数据，按新状态继续
                store.rollDay()
                usedMs = store.usedMs
                breakEndsAt = store.breakEndsAt
                nextBreakMin = store.nextBreakMin
                paused = store.paused
                segments = store.segArray()
                if (breakEndsAt > now0()) {
                    showOverlay()
                } else {
                    breakEndsAt = 0L
                    overlay.hide()
                }
                save()
                publish()
                updateNotification()
            }
            ACTION_REFRESH -> if (overlay.isShowing) {
                overlay.hide()
                showOverlay()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        RestState.running = false
        handler.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(screenReceiver)
        } catch (e: Exception) {
            // 未注册
        }
        closeOpen(System.currentTimeMillis())
        overlay.hide()
        save()
        super.onDestroy()
    }

    private fun step() {
        val now = System.currentTimeMillis()
        val delta = if (lastTick == 0L) 0L else (now - lastTick).coerceIn(0L, 5_000L)
        lastTick = now

        if (store.rollDay()) {
            usedMs = 0L
            breakEndsAt = 0L
            nextBreakMin = 20
            paused = false
            segments = JSONArray()
            overlay.hide()
        }

        val inWindow = TimeWindow.contains(store.activeStart, store.activeEnd)

        // 离开生效时段：立刻收起绿边、结束这次休息
        if (!inWindow && breakEndsAt != 0L) {
            closeOpen(now)
            breakEndsAt = 0L
            testUntil = 0L
            overlay.hide()
            save()
        }

        val counting = !paused && screenOn && inWindow && breakEndsAt == 0L
        if (counting) {
            usedMs += delta
            touchWork(now)
        }

        if (breakEndsAt != 0L && now >= breakEndsAt) {
            finishBreak()
        } else if (breakEndsAt == 0L && inWindow && usedMs >= HOUR_MS) {
            beginBreak()
        }

        if (testUntil > 0L && now >= testUntil) {
            testUntil = 0L
            if (breakEndsAt <= now) overlay.hide()
        }

        // 时段外：服务直接停，通知一起消失；由精确闹钟在时段开始时叫醒
        if (!inWindow && testUntil <= 0L) {
            shutdownForWindow()
            return
        }

        if (breakEndsAt > now && now - relaxedCheck > 5_000L) {
            relaxedCheck = now
            val pkg = detector.currentPackage()
            val want = pkg != null && pkg != packageName && detector.isRelaxed(pkg)
            if (want != relaxed) {
                relaxed = want
                overlay.setRelaxed(want)
            }
        }

        publish()

        if (now - lastSave > 10_000L) {
            lastSave = now
            save()
        }
        if (now - lastNotif > 15_000L) {
            lastNotif = now
            updateNotification()
        }
    }

    private fun shutdownForWindow() {
        if (store.enabled) {
            WindowAlarm.schedule(this, store.activeStart, store.activeEnd)
        }
        closeOpen(System.currentTimeMillis())
        breakEndsAt = 0L
        testUntil = 0L
        overlay.hide()
        save()
        RestState.running = false
        RestState.inWindow = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            // 已经不是前台
        }
        stopSelf()
    }

    private fun beginBreak() {
        val now = System.currentTimeMillis()
        closeOpen(now)
        breakEndsAt = now + nextBreakMin * 60_000L
        usedMs = 0L
        relaxed = false
        overlay.setRelaxed(false)
        segments.put(JSONObject().put("s", now).put("e", 0L).put("k", "r"))
        showOverlay()
        save()
        publish()
        updateNotification()
    }

    private fun finishBreak() {
        val now = System.currentTimeMillis()
        closeOpen(now)
        breakEndsAt = 0L
        usedMs = 0L
        nextBreakMin = 20
        testUntil = 0L
        overlay.hide()
        save()
        publish()
        updateNotification()
    }

    private fun skipBreak() {
        val now = System.currentTimeMillis()
        closeOpen(now)
        breakEndsAt = 0L
        usedMs = 0L
        nextBreakMin = (nextBreakMin * 2).coerceAtMost(60)
        testUntil = 0L
        overlay.hide()
        save()
        publish()
        updateNotification()
    }

    private fun testOverlay() {
        testUntil = System.currentTimeMillis() + 10_000L
        showOverlay()
    }

    private fun onScreenChanged() {
        if (!screenOn) {
            closeOpen(System.currentTimeMillis())
            overlay.hide()
            save()
            publish()
            return
        }
        if (breakEndsAt > System.currentTimeMillis() || testUntil > System.currentTimeMillis()) {
            showOverlay()
        }
        updateNotification()
    }

    private fun showOverlay() {
        if (!overlay.canShow()) return
        overlay.show(
            widthDp = store.glowWidthDp,
            insetTopDp = store.insetTopDp.coerceAtLeast(0),
            insetBottomDp = store.insetBottomDp,
            cornerRadiusDp = store.cornerDp,
            breathing = store.breath,
            relaxed = relaxed
        )
    }

    // ---------- 红绿段时间线 ----------

    private fun openSegment(): JSONObject? {
        val n = segments.length()
        if (n == 0) return null
        val o = segments.optJSONObject(n - 1) ?: return null
        return if (o.optLong("e", 0L) == 0L) o else null
    }

    private fun closeOpen(now: Long) {
        val last = openSegment() ?: return
        last.put("e", now.coerceAtLeast(last.optLong("s", now)))
    }

    private fun touchWork(now: Long) {
        val last = openSegment()
        if (last != null && last.optString("k") == "w") {
            last.put("e", now)
            return
        }
        closeOpen(now)
        segments.put(JSONObject().put("s", now).put("e", now).put("k", "w"))
    }

    // ---------- 保存与状态 ----------

    private fun save() {
        store.usedMs = usedMs
        store.breakEndsAt = breakEndsAt
        store.nextBreakMin = nextBreakMin
        store.paused = paused
        store.saveSegArray(segments)
    }

    private fun publish() {
        RestState.running = true
        RestState.usedMs = usedMs
        RestState.breakEndsAt = breakEndsAt
        RestState.nextBreakMin = nextBreakMin
        RestState.paused = paused
        RestState.inWindow = TimeWindow.contains(store.activeStart, store.activeEnd)
        RestState.segments = segments.toString()
        RestState.rounds = countRounds()
    }

    private fun countRounds(): Int {
        var n = 0
        for (i in 0 until segments.length()) {
            if (segments.optJSONObject(i)?.optString("k") == "r") n++
        }
        return n
    }

    private fun createChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID, "绿边休息", NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            description = "常驻显示已用时间与剩余休息时间"
        }
        nm.createNotificationChannel(channel)
    }

    private fun startForegroundCompat() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun hh(minuteOfDay: Int): String {
        val m = minuteOfDay.coerceIn(0, 1439)
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    private fun updateNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.notify(NOTIF_ID, buildNotification())
        } catch (e: Exception) {
            // 通知权限被关
        }
    }

    private fun buildNotification(): Notification {
        val now = System.currentTimeMillis()

        val title: String
        val text: String
        when {
            paused -> {
                title = "已暂停"
                text = "计时暂停中，点按恢复"
            }
            !TimeWindow.contains(store.activeStart, store.activeEnd) -> {
                title = "不在时段内"
                text = "只在 ${hh(store.activeStart)} – ${hh(store.activeEnd)} 计时"
            }
            breakEndsAt > now -> {
                val left = (breakEndsAt - now + 59_999L) / 60_000L
                title = "该休息了"
                text = "绿边呼吸中 · 还剩 $left 分钟"
            }
            else -> {
                val usedMin = usedMs / 60_000L
                val leftMin = (HOUR_MS - usedMs).coerceAtLeast(0L) / 60_000L
                title = "屏幕时间"
                text = "已用 $usedMin 分 · 距休息 $leftMin 分"
            }
        }

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, com.dayplan.app.MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.dayplan.app.R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)

        builder.addAction(0, if (paused) "继续" else "暂停", actionPending(ACTION_PAUSE, 1))
        if (breakEndsAt > now) {
            builder.addAction(0, "跳过", actionPending(ACTION_SKIP, 2))
        } else {
            builder.addAction(0, "立刻休息", actionPending(ACTION_REST_NOW, 3))
        }
        return builder.build()
    }

    private fun actionPending(action: String, code: Int): PendingIntent = PendingIntent.getService(
        this, code,
        Intent(this, RestService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    companion object {
        const val CHANNEL_ID = "rest"
        const val NOTIF_ID = 43
        const val HOUR_MS = 60L * 60L * 1_000L

        const val ACTION_START = "com.dayplan.app.REST_START"
        const val ACTION_STOP = "com.dayplan.app.REST_STOP"
        const val ACTION_SKIP = "com.dayplan.app.REST_SKIP"
        const val ACTION_REST_NOW = "com.dayplan.app.REST_NOW"
        const val ACTION_PAUSE = "com.dayplan.app.REST_PAUSE"
        const val ACTION_TEST = "com.dayplan.app.REST_TEST"
        const val ACTION_REFRESH = "com.dayplan.app.REST_REFRESH"
        const val ACTION_RELOAD = "com.dayplan.app.REST_RELOAD"

        private fun now0(): Long = System.currentTimeMillis()

        fun send(context: Context, action: String) {
            val intent = Intent(context, RestService::class.java).setAction(action)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                // 后台启动受限
            }
        }
    }
}
