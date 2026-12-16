package com.dayplan.app

import android.app.AlarmManager
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat

object SettingsSheet {

    fun show(act: MainActivity) {
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, act.dp(6), 0, act.dp(6))
        }

        val cityText = act.tv(Store.city().ifEmpty { "未设置" }, 15f, C.INK)
        col.addView(row(act, "城市 · 天气用", cityText, "修改") {
            cityDialog(act) { cityText.text = Store.city() }
        })
        col.addView(divider(act))

        val goalText = act.tv(Store.waterGoal().toString() + " 杯", 15f, C.INK)
        col.addView(row(act, "每天喝水目标", goalText, "改") {
            goalDialog(act) {
                goalText.text = Store.waterGoal().toString() + " 杯"
                act.defaultPage.refresh()
            }
        })
        col.addView(divider(act))

        val timeText = act.tv(timeLabel(), 15f, C.INK)
        col.addView(row(act, "每天提醒时间", timeText, "改") {
            TimePickerDialog(
                act,
                { _, h, m ->
                    Store.setAlarmTime(h, m)
                    timeText.text = timeLabel()
                    if (Store.alarmOn()) Reminders.scheduleDaily(act)
                },
                Store.alarmHour(), Store.alarmMin(), true
            ).show()
        })

        val sw = Switch(act).apply {
            isChecked = Store.alarmOn()
            text = "每天早上提醒我过一遍"
            textSize = 14f
            setPadding(0, act.dp(8), 0, act.dp(8))
        }
        sw.setOnCheckedChangeListener { _, checked ->
            Store.setAlarmOn(checked)
            if (checked) Reminders.scheduleDaily(act) else Reminders.cancelDaily(act)
        }
        col.addView(sw)
        col.addView(divider(act))

        val soundText = act.tv(Store.soundName(), 15f, C.INK)
        col.addView(row(act, "开始后的声音", soundText, "选择") {
            SoundPicker.show(act) { soundText.text = Store.soundName() }
        })

        val musicText = act.tv(if (Store.musicName().isEmpty()) "还没选" else Store.musicName(), 15f, C.INK)
        col.addView(row(act, "我的音乐", musicText, if (Store.musicUri().isEmpty()) "选择" else "更换") {
            act.pickMusic()
        })
        col.addView(divider(act))

        col.addView(act.tv("提醒自检", 12.5f, C.SUB).apply { setPadding(0, act.dp(12), 0, act.dp(2)) })

        val nOn = notifOn(act)
        col.addView(row(act, "通知权限", act.tv(if (nOn) "已允许" else "没允许，提醒不会显示", 15f, if (nOn) C.ACCENT else C.WARN), "去设置") {
            runCatching {
                act.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName)
                )
            }
        })

        val eOn = exactOn(act)
        col.addView(row(act, "精确闹钟", act.tv(if (eOn) "已允许" else "没允许，会晚一些", 15f, if (eOn) C.ACCENT else C.WARN), "去设置") {
            runCatching {
                act.startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + act.packageName))
                )
            }
        })

        val bFree = batteryFree(act)
        col.addView(row(act, "省电限制", act.tv(if (bFree) "不受限制" else "受限制，后台会被杀", 15f, if (bFree) C.ACCENT else C.WARN), "去设置") {
            runCatching { act.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        })

        col.addView(row(act, "下一次两小时提醒", act.tv(nextLabel(), 15f, C.INK), "试一下") {
            Reminders.test(act)
            Toast.makeText(act, "应该马上弹出一条通知", Toast.LENGTH_SHORT).show()
        })
        col.addView(act.tv("上次提醒：" + lastLabel(), 12f, C.SUB).apply { setPadding(0, act.dp(2), 0, act.dp(8)) })

        col.addView(divider(act))

        col.addView(act.tv("备份", 12.5f, C.SUB).apply { setPadding(0, act.dp(12), 0, act.dp(2)) })
        col.addView(row(act, "导出备份", act.tv("存成 JSON 文件", 15f, C.INK), "导出") {
            confirmExport(act)
        })
        col.addView(row(act, "导入备份", act.tv("从备份文件恢复", 15f, C.INK), "导入") {
            confirmImport(act)
        })
        col.addView(divider(act))

        col.addView(row(act, "今天的数据", act.tv("清空后不可恢复", 15f, C.INK), "清空") { confirmReset(act) })
        col.addView(divider(act))

        col.addView(
            act.tv(
                "小米手机要在「设置 → 应用管理 → 日程管理」里打开自启动、把省电策略设成「无限制」，锁屏时的两小时提醒才稳。",
                12.5f, C.SUB
            ).apply { setPadding(0, act.dp(12), 0, act.dp(4)) }
        )
        col.addView(act.tv("版本 1.0.0 · 签名固定", 12f, C.SUB).apply { setPadding(0, act.dp(4), 0, act.dp(4)) })

        val sv = ScrollView(act).apply { isFillViewport = true }
        sv.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

        AlertDialog.Builder(act)
            .setTitle("设置")
            .setView(sv)
            .setPositiveButton("完成", null)
            .show()
    }

    private fun timeLabel(): String {
        val h = Store.alarmHour()
        val m = Store.alarmMin()
        return String.format(java.util.Locale.CHINA, "%02d:%02d", h, m)
    }

    private fun notifOn(ctx: Context): Boolean = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private fun exactOn(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun batteryFree(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    private fun nextLabel(): String {
        val at = Store.nextSlotAt()
        val now = System.currentTimeMillis()
        return when {
            at <= 0L -> "没排上（回默认页点开始今天）"
            at <= now -> Fmt.hm(at) + "（已过，点开始会重排）"
            else -> Fmt.hm(at) + "，还剩 " + Fmt.dur(at - now)
        }
    }

    private fun lastLabel(): String {
        val t = Store.lastSlotAt()
        return if (t <= 0L) "还没响过" else Fmt.hm(t)
    }

    private fun row(
        act: MainActivity,
        label: String,
        value: TextView,
        action: String?,
        onAction: (() -> Unit)?
    ): View {
        val r = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, act.dp(8), 0, act.dp(8))
        }
        val texts = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(act.tv(label, 12.5f, C.SUB))
        texts.addView(value)
        r.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (action != null && onAction != null) r.addView(act.chip(action, C.SOFT, C.ACCENT, onAction))
        return r
    }

    private fun divider(act: MainActivity): View = View(act).apply {
        setBackgroundColor(C.LINE)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, act.dp(1))
    }

    private fun cityDialog(act: MainActivity, onDone: () -> Unit) {
        val et = EditText(act).apply {
            setText(Store.city())
            setSingleLine()
            hint = "城市名，比如 杭州"
        }
        val wrap = FrameLayout(act).apply { setPadding(act.dp(20), act.dp(4), act.dp(20), 0) }
        wrap.addView(
            et,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )
        AlertDialog.Builder(act)
            .setTitle("设置城市")
            .setView(wrap)
            .setPositiveButton("确定") { _, _ ->
                val name = et.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                Toast.makeText(act, "正在查这个城市…", Toast.LENGTH_SHORT).show()
                Weather.geocode(name) { p ->
                    if (p == null) {
                        Toast.makeText(act, "没找到这个城市，换个写法再试", Toast.LENGTH_SHORT).show()
                    } else {
                        Store.setCity(p.first, p.second, p.third)
                        act.defaultPage.refresh()
                        onDone()
                        Toast.makeText(act, "已设为 " + p.first, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun goalDialog(act: MainActivity, onDone: () -> Unit) {
        val et = EditText(act).apply {
            setText(Store.waterGoal().toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            setTextColor(C.INK)
            setHintTextColor(C.SUB)
            setPadding(act.dp(12), act.dp(10), act.dp(12), act.dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = act.dp(10).toFloat()
                setColor(C.INPUT)
                setStroke(act.dp(1), C.LINE)
            }
        }
        val wrap = FrameLayout(act).apply { setPadding(act.dp(20), act.dp(4), act.dp(20), 0) }
        wrap.addView(
            et,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )
        AlertDialog.Builder(act)
            .setTitle("每天喝几杯水（1–20）")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                val v = et.text.toString().trim().toIntOrNull()
                if (v == null) {
                    Toast.makeText(act, "填个数字", Toast.LENGTH_SHORT).show()
                } else {
                    Store.setWaterGoal(v)
                    onDone()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmExport(act: MainActivity) {
        AlertDialog.Builder(act)
            .setTitle("导出备份？")
            .setMessage(
                "会包含日程记录、打卡、设置和绿边休息的数据，存成 JSON 文件。\n" +
                    "文件不含密码类信息，注意别发到公开的地方。"
            )
            .setPositiveButton("导出") { _, _ -> act.exportData() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmImport(act: MainActivity) {
        AlertDialog.Builder(act)
            .setTitle("导入备份？")
            .setMessage(
                "会用备份里的数据覆盖现在的日程记录、打卡和设置，绿边休息进度也一起恢复。\n" +
                    "建议先「导出备份」留一份当前的。"
            )
            .setPositiveButton("选择文件") { _, _ -> act.importData() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmReset(act: MainActivity) {
        AlertDialog.Builder(act)
            .setTitle("清空今天的记录？")
            .setMessage("时间线、打卡和今天的安排都会回到初始状态，历史里的前几天不受影响。")
            .setPositiveButton("清空") { _, _ ->
                Store.resetToday()
                Reminders.cancelSlot(act)
                SoundService.stop(act)
                act.defaultPage.refresh()
                act.dataPage.refresh()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}

object SoundPicker {
    fun show(act: MainActivity, onDone: (() -> Unit)? = null) {
        val names = arrayOf("关闭", "雨声", "风扇", "海浪", "溪流", "我的音乐", "重新选一首…")
        val keys = arrayOf("off", "rain", "fan", "waves", "stream", "music", "repick")
        val cur = keys.indexOf(Store.sound()).coerceAtLeast(0)
        AlertDialog.Builder(act)
            .setTitle("声音")
            .setSingleChoiceItems(names, cur) { dialog, which ->
                dialog.dismiss()
                val key = keys[which]
                if (key == "repick") {
                    act.pickMusic()
                    return@setSingleChoiceItems
                }
                Store.setSound(key)
                if (key == "music" && Store.musicUri().isEmpty()) {
                    act.pickMusic()
                } else if (Store.running()) {
                    if (key == "off") SoundService.stop(act) else SoundService.start(act, key)
                }
                onDone?.invoke()
                act.defaultPage.refresh()
            }
            .show()
    }
}
