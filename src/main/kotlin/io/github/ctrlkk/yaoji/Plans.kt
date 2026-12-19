package io.github.ctrlkk.yaoji

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

val hm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
fun id() = UUID.randomUUID().toString()

// A slot keeps its identity when its time changes, including today's taken record.
data class Slot(val time: String, val key: String = id())
data class Plan(
    val name: String, val dose: String, val note: String, val slots: List<Slot>,
    val days: Set<Int> = (1..7).toSet(), val enabled: Boolean = true, val key: String = id()
) {
    val label get() = listOf(name, dose, note).filter(String::isNotBlank).joinToString(" · ")
    fun repeatText(context: Context) = when (days) {
        (1..7).toSet() -> context.getString(R.string.daily)
        (1..5).toSet() -> context.getString(R.string.weekdays)
        setOf(6,7) -> context.getString(R.string.weekends)
        else -> days.sorted().joinToString(context.getString(R.string.day_separator)) { context.weekday(it) }
    }
    fun json() = JSONObject().put("id", key).put("name", name).put("dose", dose).put("note", note)
        .put("days", JSONArray(days)).put("enabled", enabled)
        .put("slots", JSONArray(slots.map { JSONObject().put("time", it.time).put("key", it.key) }))
}

private fun <T> JSONArray.read(f: (JSONObject) -> T) = List(length()) { f(getJSONObject(it)) }

data class Entry(val date: LocalDate, val plan: Plan, val slot: Slot, val taken: String?, val later: String?) {
    val key = "$date/${slot.key}"
    val due = later ?: slot.time
    fun caption(context: Context) = when {
        taken != null -> context.getString(R.string.caption_taken, slot.time, taken)
        later != null -> context.getString(R.string.caption_later, slot.time, later)
        else -> context.getString(R.string.caption_due, slot.time)
    }
}

class Plans(private val context: Context) {
    val prefs = context.getSharedPreferences("daily", Context.MODE_PRIVATE)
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
        val item = entries().find { it.key == key } ?: return context.getString(R.string.plan_changed)
        val now = LocalTime.now().withSecond(0).withNano(0)
        val edit = prefs.edit()
        when {
            action == "undo" -> edit.remove("taken/$key").remove("label/$key")
            item.taken != null -> return context.getString(R.string.already_taken)
            action == "done" -> edit.putString("taken/$key", now.format(hm))
                .putString("label/$key", "${item.slot.time}  ${item.plan.label}").remove("later/$key")
            action == "later" || action == "timer" -> {
                val base = maxOf(now, LocalTime.parse(item.due))
                val time = target ?: base.plusHours(1)
                if (time <= base) return context.getString(R.string.later_required, base.format(hm))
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
