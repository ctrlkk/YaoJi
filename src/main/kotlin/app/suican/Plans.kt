package app.suican

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

val hm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
val weekdays = "一二三四五六日"
fun id() = UUID.randomUUID().toString()

// A slot keeps its identity when its time changes, including today's taken record.
data class Slot(val time: String, val key: String = id())
data class Plan(
    val name: String, val dose: String, val note: String, val slots: List<Slot>,
    val days: Set<Int> = (1..7).toSet(), val enabled: Boolean = true, val key: String = id()
) {
    val label get() = listOf(name, dose, note).filter(String::isNotBlank).joinToString(" · ")
    val repeatText get() = when (days) {
        (1..7).toSet() -> "每天"
        (1..5).toSet() -> "周一至周五"
        setOf(6,7) -> "周末"
        else -> days.sorted().joinToString("、") { "周${weekdays[it-1]}" }
    }
    fun json() = JSONObject().put("id", key).put("name", name).put("dose", dose).put("note", note)
        .put("days", JSONArray(days)).put("enabled", enabled)
        .put("slots", JSONArray(slots.map { JSONObject().put("time", it.time).put("key", it.key) }))
}

private fun <T> JSONArray.read(f: (JSONObject) -> T) = List(length()) { f(getJSONObject(it)) }

data class Entry(val date: LocalDate, val plan: Plan, val slot: Slot, val taken: String?, val later: String?) {
    val key = "$date/${slot.key}"
    val due = later ?: slot.time
    val caption get() = when {
        taken != null -> "${slot.time}  ·  $taken 已服"
        later != null -> "${slot.time}  →  $later 再提醒"
        else -> "${slot.time}  ·  待服"
    }
}

class Plans(context: Context) {
    val prefs = context.getSharedPreferences("daily", Context.MODE_PRIVATE)
    init {
        if (!prefs.contains("plans")) migrate()
    }
    private fun migrate() {
        val edit = prefs.edit()
        val plans = JSONArray()
        if (prefs.contains("name")) {
            val slot = Slot(prefs.getString("time", null) ?: "12:00")
            val plan = Plan(prefs.getString("name", null).orEmpty(), prefs.getString("dose", null).orEmpty(),
                "", listOf(slot), enabled = prefs.getBoolean("enabled", false))
            plans.put(plan.json())
            val datePattern = Regex("""\d{4}-\d{2}-\d{2}""")
            for ((key, value) in prefs.all) {
                if (datePattern.matches(key) && value is String) {
                    edit.putString("taken/$key/${slot.key}", value)
                    edit.putString("label/$key/${slot.key}", "${slot.time}  ${plan.label}")
                }
            }
            val today = LocalDate.now().toString()
            if (prefs.getString("laterDay", null) == today)
                edit.putString("later/$today/${slot.key}", prefs.getString("later", null))
            if (prefs.getString("sent", null) == "${today}T${slot.time}")
                edit.putString("sent/$today/${slot.key}", slot.time)
        }
        edit.putString("plans", plans.toString()).apply()
    }
    fun all() = JSONArray(prefs.getString("plans", "[]")).read { p ->
        val days = p.getJSONArray("days")
        Plan(p.getString("name"), p.getString("dose"), p.getString("note"),
            p.getJSONArray("slots").read { Slot(it.getString("time"), it.getString("key")) },
            List(days.length()) { days.getInt(it) }.toSet(), p.getBoolean("enabled"), p.getString("id"))
    }
    fun save(plans: List<Plan>) {
        val edit = prefs.edit()
        val before = all().flatMap { it.slots }.associateBy { it.key }
        for (slot in plans.flatMap { it.slots }) {
            if (before[slot.key]?.time != slot.time) edit.remove("later/${LocalDate.now()}/${slot.key}")
        }
        edit.putString("plans", JSONArray(plans.map { it.json() }).toString()).apply()
    }
    fun entries(date: LocalDate = LocalDate.now()) = all()
        .filter { it.enabled && date.dayOfWeek.value in it.days }
        .flatMap { p -> p.slots.map { s ->
            val key = "$date/${s.key}"
            Entry(date, p, s, prefs.getString("taken/$key", null), prefs.getString("later/$key", null))
        } }.sortedWith(compareBy({ it.taken != null }, { it.due }))

    fun change(key: String, action: String, target: LocalTime? = null): String? {
        val item = entries().find { it.key == key } ?: return "计划已更新，请重新选择"
        val now = LocalTime.now().withSecond(0).withNano(0)
        val edit = prefs.edit()
        when {
            action == "undo" -> edit.remove("taken/$key").remove("label/$key")
            item.taken != null -> return "本次已记录"
            action == "done" -> edit.putString("taken/$key", now.format(hm))
                .putString("label/$key", "${item.slot.time}  ${item.plan.label}").remove("later/$key")
            action == "later" || action == "timer" -> {
                val base = maxOf(now, LocalTime.parse(item.due))
                val time = target ?: base.plusHours(1)
                if (time <= base) return "请选择今天 ${base.format(hm)} 之后的时间"
                edit.putString("later/$key", time.format(hm))
                if (action == "timer") edit.putString("timer/$key", time.format(hm))
            }
            else -> return null
        }
        if (action != "timer") edit.remove("timer/$key")
        edit.remove("sent/$key").apply()
        return null
    }
}
