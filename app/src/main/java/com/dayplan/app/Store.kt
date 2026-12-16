package com.dayplan.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** 全 App 的数据：设置放 SharedPreferences，当天状态放一个 JSON。 */
object Store {
    private const val SP = "dayplan"
    private lateinit var app: Context
    private var day: JSONObject = JSONObject()
    private var key: String = ""

    private val sp get() = app.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun init(c: Context) {
        app = c.applicationContext
        ensureDay()
    }

    /** 导入备份后调用：丢掉内存里的当天数据，从 prefs 重新读。 */
    fun reload() {
        if (!::app.isInitialized) return
        key = ""
        day = JSONObject()
        ensureDay()
    }

    fun ready(): Boolean = ::app.isInitialized

    // ---------- 设置 ----------
    fun city(): String = sp.getString("city", "") ?: ""
    fun lat(): Double = (sp.getString("lat", "0") ?: "0").toDoubleOrNull() ?: 0.0
    fun lon(): Double = (sp.getString("lon", "0") ?: "0").toDoubleOrNull() ?: 0.0

    fun setCity(name: String, lat: Double, lon: Double) {
        sp.edit().putString("city", name).putString("lat", lat.toString()).putString("lon", lon.toString()).apply()
    }

    fun alarmOn(): Boolean = sp.getBoolean("alarm_on", true)
    fun setAlarmOn(v: Boolean) = sp.edit().putBoolean("alarm_on", v).apply()

    fun alarmHour(): Int = sp.getInt("alarm_h", 8)
    fun alarmMin(): Int = sp.getInt("alarm_m", 30)

    fun setAlarmTime(h: Int, m: Int) = sp.edit().putInt("alarm_h", h).putInt("alarm_m", m).apply()

    fun sound(): String = sp.getString("sound", "rain") ?: "rain"
    fun setSound(v: String) = sp.edit().putString("sound", v).apply()

    fun musicUri(): String = sp.getString("music", "") ?: ""
    fun setMusicUri(v: String) = sp.edit().putString("music", v).apply()

    fun musicName(): String = sp.getString("music_name", "") ?: ""
    fun setMusicName(v: String) = sp.edit().putString("music_name", v).apply()

    fun nextSlotAt(): Long = sp.getLong("next_slot", 0L)
    fun setNextSlotAt(v: Long) = sp.edit().putLong("next_slot", v).apply()

    fun lastSlotAt(): Long = sp.getLong("last_slot", 0L)
    fun setLastSlotAt(v: Long) = sp.edit().putLong("last_slot", v).apply()

    fun soundName(): String = when (sound()) {
        "rain" -> "雨声"
        "fan" -> "风扇"
        "waves" -> "海浪"
        "stream" -> "溪流"
        "music" -> "我的音乐"
        else -> "关闭"
    }

    // ---------- 当天 ----------
    fun ensureDay() {
        val k = LocalDate.now().toString()
        if (k == key && day.length() > 0) return
        val raw = sp.getString("day", null)
        val old = if (raw != null) runCatching { JSONObject(raw) }.getOrNull() else null
        if (old != null) {
            val oldKey = old.optString("date")
            if (oldKey == k) {
                day = old
                key = k
                return
            }
            if (oldKey.isNotEmpty()) {
                // 忘了结束的，按第二天 0 点自动结束
                if (old.optLong("start", 0L) > 0L && old.optLong("end", 0L) == 0L) {
                    old.put("end", midnightAfter(oldKey))
                }
                archive(old)
            }
        }
        day = newDay(k)
        key = k
        save()
    }

    private fun newDay(k: String): JSONObject = JSONObject()
        .put("date", k)
        .put("start", 0L)
        .put("end", 0L)
        .put("slots", JSONObject())
        .put("plan", defaultPlan())
        .put("hyg", false)
        .put("cloth", false)
        .put("water", 0)
        .put("bf", false)

    private fun defaultPlan(): JSONArray {
        val a = JSONArray()
        a.put(JSONObject().put("p", "am").put("t", "简单思考").put("d", false))
        a.put(JSONObject().put("p", "am").put("t", "浏览科技新闻").put("d", false))
        a.put(JSONObject().put("p", "pm").put("t", "刷手机").put("d", false))
        a.put(JSONObject().put("p", "pm").put("t", "浏览娱乐新闻").put("d", false))
        a.put(JSONObject().put("p", "eve").put("t", "散步").put("d", false))
        a.put(JSONObject().put("p", "eve").put("t", "读毛泽东相关文章").put("d", false))
        return a
    }

    fun save() {
        if (!::app.isInitialized) return
        sp.edit().putString("day", day.toString()).apply()
    }

    fun todayKey(): String = day.optString("date")

    fun started(): Boolean = day.optLong("start", 0L) > 0L
    fun startAt(): Long = day.optLong("start", 0L)
    fun endAt(): Long = day.optLong("end", 0L)
    fun running(): Boolean = started() && endAt() == 0L

    fun start(): Long {
        val t = System.currentTimeMillis()
        day.put("start", t)
        day.put("end", 0L)
        day.put("slots", JSONObject())
        save()
        return t
    }

    fun stop(): Long {
        val t = System.currentTimeMillis()
        day.put("end", t)
        save()
        return t
    }

    /** 到 0 点自动结束：结束时间记在第二天 0 点。 */
    fun endAtMidnight() {
        if (!running()) return
        day.put("end", midnightAfter(todayKey()))
        save()
    }

    /** 长按「结束今天」：撤销结束，接着原来的开始时间继续。 */
    fun reopen() {
        if (!started()) return
        day.put("end", 0L)
        save()
    }

    private fun midnightAfter(dateKey: String): Long {
        val d = runCatching { LocalDate.parse(dateKey) }.getOrNull() ?: LocalDate.now()
        return d.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    fun slotText(i: Int): String = (day.optJSONObject("slots") ?: JSONObject()).optString(i.toString(), "")

    fun slots(): JSONObject = day.optJSONObject("slots") ?: JSONObject()

    fun setSlotText(i: Int, t: String) {
        val o = day.optJSONObject("slots") ?: JSONObject()
        o.put(i.toString(), t)
        day.put("slots", o)
        save()
    }

    fun plan(): JSONArray = day.optJSONArray("plan") ?: JSONArray()

    fun togglePlan(i: Int) {
        val a = plan()
        val o = a.optJSONObject(i) ?: return
        o.put("d", !o.optBoolean("d"))
        save()
    }

    fun addPlan(p: String, t: String) {
        val a = plan()
        a.put(JSONObject().put("p", p).put("t", t).put("d", false))
        day.put("plan", a)
        save()
    }

    fun setPlanText(i: Int, t: String) {
        val a = plan()
        val o = a.optJSONObject(i) ?: return
        o.put("t", t)
        save()
    }

    fun removePlan(i: Int) {
        val a = plan()
        val n = JSONArray()
        for (k in 0 until a.length()) {
            if (k != i) n.put(a.opt(k))
        }
        day.put("plan", n)
        save()
    }

    fun water(): Int = day.optInt("water", 0)
    fun setWater(v: Int) {
        day.put("water", v.coerceIn(0, 30))
        save()
    }

    /** 每天喝水目标，默认 8 杯，设置里可改。 */
    fun waterGoal(): Int = sp.getInt("water_goal", 8).coerceIn(1, 20)
    fun setWaterGoal(v: Int) = sp.edit().putInt("water_goal", v.coerceIn(1, 20)).apply()

    fun hyg(): Boolean = day.optBoolean("hyg", false)
    fun setHyg(v: Boolean) {
        day.put("hyg", v)
        save()
    }

    fun cloth(): Boolean = day.optBoolean("cloth", false)
    fun setCloth(v: Boolean) {
        day.put("cloth", v)
        save()
    }

    fun bf(): Boolean = day.optBoolean("bf", false)
    fun setBf(v: Boolean) {
        day.put("bf", v)
        save()
    }

    fun resetToday() {
        day = newDay(LocalDate.now().toString())
        key = LocalDate.now().toString()
        save()
    }

    fun history(): JSONArray = runCatching { JSONArray(sp.getString("hist", "[]") ?: "[]") }.getOrDefault(JSONArray())

    private fun archive(o: JSONObject) {
        val arr = history()
        val item = JSONObject()
            .put("date", o.optString("date"))
            .put("start", o.optLong("start", 0L))
            .put("end", o.optLong("end", 0L))
            .put("slots", o.optJSONObject("slots") ?: JSONObject())
        val out = JSONArray()
        out.put(item)
        for (i in 0 until minOf(arr.length(), 13)) out.put(arr.opt(i))
        sp.edit().putString("hist", out.toString()).apply()
    }
}
