package com.dayplan.app

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import java.util.Locale

/** 第一页：开始按钮、季节/天气/穿衣、卫生、喝水早餐、当天安排。 */
class DefaultPage(private val act: MainActivity) {
    private companion object {
    }

    private val scroll = ScrollView(act)
    private val col = LinearLayout(act)
    val view: View = scroll

    private var wx: Weather.Data? = null
    private var wxAt = 0L
    private var wxLoading = false

    init {
        scroll.isFillViewport = true
        scroll.setBackgroundColor(C.BG)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(act.dp(14), act.dp(6), act.dp(14), act.dp(28))
        scroll.addView(
            col,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )
    }

    fun refresh() {
        Store.ensureDay()
        render()
    }

    private fun render() {
        val keep = scroll.scrollY
        col.removeAllViews()

        val started = Store.started()
        val running = Store.running()
        val now = System.currentTimeMillis()

        val status = when {
            !started -> "今天还没开始"
            running -> "进行中 · 已 " + Fmt.dur(now - Store.startAt())
            else -> "今天已结束 · 共 " + Fmt.dur(Store.endAt() - Store.startAt())
        }
        val head = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, act.dp(6), 0, act.dp(10))
        }
        head.addView(act.tv(Fmt.md(now) + " · " + Weather.season(), 13f, C.SUB))
        head.addView(act.tv(status, 22f, C.INK, true).apply {
            setPadding(0, act.dp(4), 0, 0)
        })
        col.addView(head)

        col.addView(primaryButton(running, started))
        col.addView(restButtonRow())
        if (running) col.addView(soundRow(now))

        col.addView(weatherCard())
        col.addView(clothCard())
        col.addView(hygieneCard())
        col.addView(waterCard())
        col.addView(planCard())

        scroll.post { scroll.scrollTo(0, keep) }
    }

    private fun primaryButton(running: Boolean, started: Boolean): View {
        val label = when {
            !started -> "开始今天"
            running -> "结束今天"
            else -> "今天已结束"
        }
        val btn = MaterialButton(act).apply {
            text = label
            textSize = 17f
            isAllCaps = false
            cornerRadius = act.dp(14)
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(if (running) C.WARN else C.BTN)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                act.dp(52)
            )
        }
        btn.setOnClickListener {
            when {
                !Store.started() -> {
                    Store.start()
                    Reminders.scheduleNext(act)
                    if (Store.sound() != "off") SoundService.start(act, Store.sound())
                    act.dataPage.refresh()
                    render()
                }
                Store.running() -> confirmEnd()
                else -> Toast.makeText(act, "已结束，长按可以复位到今天开始", Toast.LENGTH_SHORT).show()
            }
        }
        btn.setOnLongClickListener {
            if (Store.started() && !Store.running()) {
                AlertDialog.Builder(act)
                    .setTitle("复位到今天开始？")
                    .setMessage(
                        "撤销结束，时间线接着 " + Fmt.hm(Store.startAt()) + " 继续，" +
                            "已经写下的记录都保留。"
                    )
                    .setPositiveButton("复位") { _, _ ->
                        Store.reopen()
                        Reminders.scheduleNext(act)
                        act.dataPage.refresh()
                        render()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            } else if (Store.running()) {
                Toast.makeText(act, "正在进行中，点一下是结束", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(act, "还没开始，点一下开始今天", Toast.LENGTH_SHORT).show()
            }
            true
        }

        val wrap = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(btn)
        wrap.addView(act.tv("点一下开始 / 结束 · 长按「今天已结束」复位", 11.5f, C.SUB).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, act.dp(7), 0, act.dp(9))
        })
        return wrap
    }

    private fun confirmEnd() {
        AlertDialog.Builder(act)
            .setTitle("结束今天？")
            .setMessage("时间线停在现在，记录都保留；到 0 点也会自动结束。")
            .setPositiveButton("结束") { _, _ ->
                Store.stop()
                Reminders.cancelSlot(act)
                SoundService.stop(act)
                act.dataPage.refresh()
                render()
            }
            .setNegativeButton("再等等", null)
            .show()
    }

    /** 只剩一个入口：绿边休息面板。 */
    private fun restButtonRow(): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, act.dp(2), 0, act.dp(12))
        }
        row.addView(act.chip("绿边休息") { RestSheet.show(act) { render() } })
        return row
    }

    private fun soundRow(now: Long): View {
        val start = Store.startAt()
        val k = ((now - start) / Reminders.SLOT_MS).toInt() + 1
        val nextAt = start + k * Reminders.SLOT_MS
        val soundOpen = now < start + SoundService.WINDOW_MS
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(2), act.dp(4), act.dp(2), act.dp(10))
        }
        val tip = if (nextAt > Reminders.cutoff()) "22:00 后不再提醒" else "下一格提醒 " + Fmt.hm(nextAt)
        row.addView(
            act.tv(tip, 12.5f, C.SUB),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(act.chip(if (soundOpen) "♪ " + Store.soundName() else "♪ 已过 30 分钟") {
            if (soundOpen) {
                SoundPicker.show(act) { render() }
            } else {
                Toast.makeText(act, "白噪音只在开始后 30 分钟内播放", Toast.LENGTH_SHORT).show()
            }
        })
        return row
    }

    private fun weatherCard(): View {
        val city = Store.city()
        val box = Box(act).title("今天 · " + Weather.season())
        box.line(Fmt.md(System.currentTimeMillis()))

        if (city.isEmpty()) {
            box.line("还没设置城市，天气和穿衣建议要它才能算。", 13f, C.WARN)
            box.body.addView(act.chip("设置城市") { SettingsSheet.show(act) })
            return box
        }

        val now = System.currentTimeMillis()
        val stale = (wx == null && now - wxAt > 5 * 60 * 1000L) || (wx != null && now - wxAt > 20 * 60 * 1000L)
        if (stale && !wxLoading) {
            wxLoading = true
            Weather.fetch { d ->
                wx = d
                wxLoading = false
                wxAt = System.currentTimeMillis()
                render()
            }
        }

        val d = wx
        if (d == null) {
            box.line(if (wxLoading) "正在取天气…" else "天气没取到，点刷新再试一次。", 13f, C.SUB)
            box.body.addView(act.chip("刷新") {
                wxAt = 0L
                render()
            })
            return box
        }

        box.line(
            "${d.city} · ${Weather.describe(d.code)} " +
                String.format(Locale.CHINA, "%.0f°C", d.temp) +
                "（体感 " + String.format(Locale.CHINA, "%.0f°", d.feels) + "）",
            14.5f, C.INK
        )
        box.line(
            "最高 " + String.format(Locale.CHINA, "%.0f°", d.tmax) +
                " / 最低 " + String.format(Locale.CHINA, "%.0f°", d.tmin) +
                (if (d.pop > 0) " · 降水 ${d.pop}%" else ""),
            12.5f, C.SUB
        )
        return box
    }

    private fun clothCard(): View {
        val box = Box(act).title("穿衣")
        val d = wx
        if (d != null) {
            box.line(Weather.clothing(d), 13.5f, C.ACCENT)
        } else {
            box.line("设置城市后，这里会给一句穿衣建议。", 13f, C.SUB)
        }
        val cb = CheckBox(act).apply {
            text = "按建议穿好了"
            textSize = 14f
            isChecked = Store.cloth()
            setPadding(0, act.dp(6), 0, 0)
        }
        cb.setOnCheckedChangeListener { _, v -> Store.setCloth(v) }
        box.body.addView(cb)
        return box
    }

    private fun hygieneCard(): View {
        val box = Box(act).title("卫生")
        val cb = CheckBox(act).apply {
            text = "洗漱、收拾好自己"
            textSize = 14f
            isChecked = Store.hyg()
            setPadding(0, act.dp(4), 0, 0)
        }
        cb.setOnCheckedChangeListener { _, v -> Store.setHyg(v) }
        box.body.addView(cb)
        return box
    }

    private fun waterCard(): View {
        val goal = Store.waterGoal()
        val box = Box(act).title("喝水 · 早餐")
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, act.dp(6), 0, 0)
        }
        row.addView(
            act.tv("今天喝了", 14f, C.INK),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(act.chip("−") {
            Store.setWater(Store.water() - 1)
            render()
        })
        row.addView(act.tv("  ${Store.water()} / $goal  ", 15f, C.INK, true))
        row.addView(act.chip("+") {
            Store.setWater(Store.water() + 1)
            render()
        })
        box.body.addView(row)

        val dots = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, act.dp(9), 0, 0)
        }
        for (i in 0 until minOf(goal, 12)) {
            val dot = View(act)
            dot.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(if (i < Store.water()) C.ACCENT else C.LINE)
            }
            dots.addView(
                dot,
                LinearLayout.LayoutParams(act.dp(10), act.dp(10)).apply { rightMargin = act.dp(7) }
            )
        }
        box.body.addView(dots)

        val drank = Store.water()
        box.line(
            if (drank >= goal) "$goal 杯目标达成 ✓" else "还差 ${goal - drank} 杯到今天的 $goal 杯",
            12.5f,
            if (drank >= goal) C.ACCENT else C.SUB
        )

        val cb = CheckBox(act).apply {
            text = "吃了早餐"
            textSize = 14f
            isChecked = Store.bf()
            setPadding(0, act.dp(6), 0, 0)
        }
        cb.setOnCheckedChangeListener { _, v -> Store.setBf(v) }
        box.body.addView(cb)
        return box
    }

    private fun planCard(): View {
        val box = Box(act).title("今天的安排")
        val arr = Store.plan()
        val groups = listOf("am" to "上午", "pm" to "下午", "eve" to "晚上")

        for ((p, label) in groups) {
            val head = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, act.dp(10), 0, act.dp(2))
            }
            head.addView(
                act.tv(label, 13.5f, C.ACCENT, true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            head.addView(act.chip("+ 添加") { addItemDialog(p) })
            box.body.addView(head)

            var any = false
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("p") != p) continue
                any = true
                val cb = CheckBox(act).apply {
                    text = o.optString("t")
                    textSize = 14f
                    isChecked = o.optBoolean("d")
                    setPadding(0, 0, 0, 0)
                }
                cb.setOnCheckedChangeListener { _, _ -> Store.togglePlan(i) }
                cb.setOnLongClickListener {
                    editItemDialog(i, o.optString("t"))
                    true
                }
                box.body.addView(cb)
            }
            if (!any) box.line("（空）", 12.5f, C.SUB)
        }
        box.line("勾选完成，长按可改文字或删掉", 11.5f, C.SUB)
        return box
    }

    private fun editItemDialog(i: Int, current: String) {
        val et = EditText(act).apply {
            setText(current)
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
            .setTitle("修改这一条")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isNotEmpty()) {
                    Store.setPlanText(i, t)
                    render()
                }
            }
            .setNeutralButton("删除") { _, _ ->
                Store.removePlan(i)
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun addItemDialog(p: String) {
        val et = EditText(act).apply {
            hint = "要加什么？"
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
        val wrap = FrameLayout(act).apply {
            setPadding(act.dp(20), act.dp(4), act.dp(20), 0)
        }
        wrap.addView(et, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(act)
            .setTitle("添加一条")
            .setView(wrap)
            .setPositiveButton("添加") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isNotEmpty()) {
                    Store.addPlan(p, t)
                    render()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
