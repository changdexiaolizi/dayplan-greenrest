package com.dayplan.app

import android.Manifest
import android.app.AlarmManager
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.dayplan.app.rest.RestService
import com.dayplan.app.rest.RestState
import com.dayplan.app.rest.RestStore
import com.dayplan.app.rest.TimeWindow
import com.dayplan.app.rest.WindowAlarm
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    lateinit var pager: ViewPager2
    lateinit var defaultPage: DefaultPage
    lateinit var dataPage: DataPage
    private lateinit var tabs: TabLayout
    private val ticker = Handler(Looper.getMainLooper())
    private val tickTask = object : Runnable {
        override fun run() {
            if (Store.running()) {
                dataPage.refresh()
                defaultPage.refresh()
            }
            ticker.postDelayed(this, 60_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Reminders.init(this)
        installCrashLog()
        build()
        askPermissions()
        if (Store.alarmOn()) Reminders.scheduleDaily(this)
        Reminders.scheduleNext(this)
        Reminders.scheduleMidnight(this)
        syncRest()
        handleIntent(intent)
    }

    /** 绿边休息：校准当天，按需拉起服务与时段闹钟。 */
    private fun syncRest() {
        val rs = RestStore(this)
        rs.rollDay()
        if (!rs.enabled) return
        WindowAlarm.schedule(this, rs.activeStart, rs.activeEnd)
        if (TimeWindow.contains(rs.activeStart, rs.activeEnd) && !RestState.running) {
            RestService.send(this, RestService.ACTION_START)
        }
    }

    /** 闪退时把堆栈留在本地，下次打开直接弹出来，方便定位。 */
    private fun installCrashLog() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                getSharedPreferences("dayplan", MODE_PRIVATE).edit()
                    .putString("last_crash", sw.toString().take(4000)).apply()
            }
            prev?.uncaughtException(t, e)
        }
    }

    private fun showLastCrash() {
        val sp = getSharedPreferences("dayplan", MODE_PRIVATE)
        val log = sp.getString("last_crash", "") ?: ""
        if (log.isEmpty()) return
        sp.edit().putString("last_crash", "").apply()
        AlertDialog.Builder(this)
            .setTitle("上次闪退了")
            .setMessage(log.take(1500))
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun build() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.BG)
            fitsSystemWindows = true
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(10), dp(2))
        }
        header.addView(
            tv("日程管理", 20f, C.INK, true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(chip("⚙ 设置") { SettingsSheet.show(this@MainActivity) })
        root.addView(header)

        tabs = TabLayout(this).apply {
            setBackgroundColor(C.BG)
            setSelectedTabIndicatorColor(C.ACCENT)
            tabTextColors = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
                intArrayOf(C.ACCENT, C.SUB)
            )
            tabMode = TabLayout.MODE_FIXED
        }
        root.addView(
            tabs,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        pager = ViewPager2(this).apply {
            orientation = ViewPager2.ORIENTATION_HORIZONTAL
            offscreenPageLimit = 2
            setBackgroundColor(C.BG)
        }
        root.addView(
            pager,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        setContentView(root)

        defaultPage = DefaultPage(this)
        dataPage = DataPage(this)

        pager.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = 2
            override fun getItemViewType(position: Int): Int = position

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val frame = FrameLayout(parent.context)
                frame.layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                val v = if (viewType == 0) defaultPage.view else dataPage.view
                (v.parent as? ViewGroup)?.removeView(v)
                v.layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                frame.addView(v)
                return object : RecyclerView.ViewHolder(frame) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        }

        TabLayoutMediator(tabs, pager) { tab, pos ->
            tab.text = if (pos == 0) "默认" else "数据"
        }.attach()
    }

    private fun askPermissions() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = getSystemService(AlarmManager::class.java)
            if (!am.canScheduleExactAlarms()) {
                val sp = getSharedPreferences("dayplan", MODE_PRIVATE)
                if (!sp.getBoolean("asked_exact", false)) {
                    sp.edit().putBoolean("asked_exact", true).apply()
                    runCatching {
                        startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }
                }
            }
        }
    }

    fun pickMusic() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        runCatching { startActivityForResult(i, 42) }
    }

    private fun queryName(uri: Uri): String {
        val n = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return n ?: (uri.lastPathSegment ?: "本地音乐")
    }

    private var pendingExport: String? = null

    /** 把两个 SharedPreferences（日程 + 绿边休息）打包成 JSON，让用户选位置存。 */
    fun exportData() {
        runCatching {
            val root = JSONObject()
                .put("app", "dayplan")
                .put("version", 1)
                .put("exportedAt", System.currentTimeMillis())
            val prefs = JSONObject()
            for (name in listOf("dayplan", "rest")) {
                val o = JSONObject()
                for ((k, v) in getSharedPreferences(name, MODE_PRIVATE).all) {
                    if (k == "last_crash") continue
                    when (v) {
                        is String -> o.put(k, JSONObject().put("t", "s").put("v", v))
                        is Int -> o.put(k, JSONObject().put("t", "i").put("v", v))
                        is Long -> o.put(k, JSONObject().put("t", "l").put("v", v))
                        is Boolean -> o.put(k, JSONObject().put("t", "b").put("v", v))
                        is Float -> o.put(k, JSONObject().put("t", "f").put("v", v.toDouble()))
                        is Set<*> -> o.put(
                            k,
                            JSONObject().put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
                        )
                        else -> o.put(k, JSONObject().put("t", "s").put("v", v.toString()))
                    }
                }
                prefs.put(name, o)
            }
            root.put("prefs", prefs)
            pendingExport = root.toString()

            val name = "日程管理备份-" +
                SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(Date()) + ".json"
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, name)
            }
            runCatching { startActivityForResult(i, 51) }
                .onFailure { Toast.makeText(this, "这台手机不支持选文件导出", Toast.LENGTH_SHORT).show() }
        }.onFailure {
            Toast.makeText(this, "导出失败：" + (it.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    /** 从备份文件恢复。 */
    fun importData() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching { startActivityForResult(i, 52) }
            .onFailure { Toast.makeText(this, "这台手机不支持选文件导入", Toast.LENGTH_SHORT).show() }
    }

    private fun importJson(text: String) {
        runCatching {
            val root = JSONObject(text)
            if (root.optString("app") != "dayplan") error("不是日程管理的备份文件")
            val prefs = root.getJSONObject("prefs")
            for (name in listOf("dayplan", "rest")) {
                if (!prefs.has(name)) continue
                val o = prefs.getJSONObject(name)
                val sp = getSharedPreferences(name, MODE_PRIVATE)
                sp.edit().clear().commit()
                val e = sp.edit()
                for (key in o.keys()) {
                    val wrap = o.optJSONObject(key) ?: continue
                    val v = wrap.opt("v")
                    when (wrap.optString("t")) {
                        "s" -> e.putString(key, v?.toString() ?: "")
                        "i" -> e.putInt(key, (v as? Number)?.toInt() ?: 0)
                        "l" -> e.putLong(key, (v as? Number)?.toLong() ?: 0L)
                        "b" -> e.putBoolean(key, v == true)
                        "f" -> e.putFloat(key, (v as? Number)?.toFloat() ?: 0f)
                        "ss" -> {
                            val arr = wrap.optJSONArray("v")
                            val set = HashSet<String>()
                            if (arr != null) for (j in 0 until arr.length()) set.add(arr.optString(j))
                            e.putStringSet(key, set)
                        }
                    }
                }
                e.apply()
            }
            Store.reload()
            Reminders.scheduleDaily(this)
            Reminders.scheduleMidnight(this)
            Reminders.scheduleNext(this)
            if (RestState.running) RestService.send(this, RestService.ACTION_RELOAD)
            syncRest()
            defaultPage.refresh()
            dataPage.refresh()
            Toast.makeText(this, "导入完成，数据已恢复", Toast.LENGTH_LONG).show()
        }.onFailure {
            Toast.makeText(this, "导入失败：" + (it.message ?: "文件读不了"), Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("选本地音乐 / 导出 / 导入")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            42 -> {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                Store.setMusicUri(uri.toString())
                Store.setMusicName(queryName(uri))
                Store.setSound("music")
                if (Store.running()) SoundService.start(this, "music")
                defaultPage.refresh()
            }
            51 -> {
                val json = pendingExport
                pendingExport = null
                if (json == null) return
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(json.toByteArray(Charsets.UTF_8))
                        os.flush()
                    } ?: error("写不进所选位置")
                    Toast.makeText(this, "已导出到所选位置", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(this, "导出失败：" + (it.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
            52 -> {
                runCatching {
                    val text = contentResolver.openInputStream(uri)?.use { ins ->
                        ins.bufferedReader(Charsets.UTF_8).readText()
                    } ?: error("读不到文件内容")
                    importJson(text)
                }.onFailure {
                    Toast.makeText(this, "导入失败：" + (it.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent?) {        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            handleIntent(intent)
        }
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val page = i.getIntExtra("page", -1)
        if (page in 0..1) pager.setCurrentItem(page, false)
        val slot = i.getIntExtra("slot", -1)
        if (slot >= 0) {
            pager.setCurrentItem(1, false)
            dataPage.openSlot(slot)
        }
        i.removeExtra("page")
        i.removeExtra("slot")
    }

    override fun onResume() {
        super.onResume()
        Store.ensureDay()
        defaultPage.refresh()
        dataPage.refresh()
        Reminders.scheduleNext(this)
        if (Store.alarmOn()) Reminders.scheduleDaily(this)
        Reminders.scheduleMidnight(this)
        ticker.removeCallbacks(tickTask)
        ticker.postDelayed(tickTask, 60_000L)
        showLastCrash()
        syncRest()
    }

    override fun onPause() {
        super.onPause()
        ticker.removeCallbacks(tickTask)
    }
}
