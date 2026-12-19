package io.github.ctrlkk.yaoji

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import java.time.*

internal const val CHANNEL = "daily"
internal const val LIVE_DOSES = "liveDoses"
private const val REQUEST_PROMOTION = "android.requestPromotedOngoing"
private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
internal fun Context.openApp(): PendingIntent =
    PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), FLAGS)

internal fun Context.command(type: String, key: String = ""): PendingIntent {
    val intent = Intent(this, Reminder::class.java).setAction(type)
        .setData(Uri.parse("yaoji://entry/$key")).putExtra("key", key)
    return PendingIntent.getBroadcast(this, 0, intent, FLAGS)
}

fun Context.canNotify(): Boolean = getSystemService(NotificationManager::class.java).run {
    areNotificationsEnabled() && getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

private fun Context.doseNotification(title: String, text: String, live: Boolean, count: Int,
                                     expires: Long): Notification.Builder {
    val builder = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.pill).setContentTitle(title).setContentText(text)
        .setCategory(Notification.CATEGORY_REMINDER).setVisibility(Notification.VISIBILITY_PRIVATE)
        .setOnlyAlertOnce(true).setTimeoutAfter(maxOf(1L, expires - System.currentTimeMillis()))
        .setContentIntent(openApp())
    if (live && Build.VERSION.SDK_INT >= 36) {
        // The system owns the chip. Keep the medicine name out of its compact text.
        builder.setOngoing(true).setShowWhen(false)
            .setShortCriticalText(if (count == 1) getString(R.string.due) else getString(R.string.due_count, count))
            .addExtras(Bundle().apply { putBoolean(REQUEST_PROMOTION, true) })
    }
    return builder
}

private fun Context.doseAction(key: String, snooze: Boolean): PendingIntent {
    val i = Intent(this, MainActivity::class.java)
        .setData(Uri.parse("yaoji://${if (snooze) "snooze" else "view"}/$key"))
        .putExtra(if (snooze) "snooze" else "focusEntry", key)
    return PendingIntent.getActivity(this, 0, i, FLAGS)
}

fun Context.record(key: String, type: String, time: LocalTime? = null) {
    val error = Plans(this).change(key, type, time)
    if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show()
    refresh()
}

fun Context.refresh() {
    val store = Plans(this)
    val now = LocalDateTime.now()
    val date = now.toLocalDate()
    val entries = store.entries(date)
    val pending = entries.filter { it.taken == null }
    val due = pending.filter { it.due <= now.format(hm) }
    val midnight = date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_DEFAULT))
    nm.createNotificationChannel(NotificationChannel(TIMER_CHANNEL, getString(R.string.timer_channel), NotificationManager.IMPORTANCE_LOW))
    syncCountdowns(store, pending, now)
    val active = nm.activeNotifications.filter { it.id == 1 }.associateBy { it.tag }
    for (tag in active.keys) {
        if (tag == null) nm.cancel(1)
        else if (due.none { it.key == tag }) nm.cancel(tag, 1)
    }
    val edit = store.prefs.edit()
    // Only the earliest visible dose asks for the chip. Other doses keep their own actions.
    val visible = due.filter { it.key in active || store.prefs.getString("sent/${it.key}", null) != it.due }
    val live = Build.VERSION.SDK_INT >= 36 && store.prefs.getBoolean(LIVE_DOSES, true) &&
        nm.canPostPromotedNotifications()
    val tracked = if (live) visible.filter { store.prefs.getString("unpin/${it.key}", null) != it.due } else emptyList()
    if (canNotify()) for (entry in visible) {
        val key = entry.key
        val pin = entry == tracked.firstOrNull()
        val title = getString(R.string.due_title, entry.plan.name, entry.due)
        val text = listOf(entry.plan.dose, entry.plan.note,
            if (pin && tracked.size > 1) getString(R.string.other_due, tracked.size - 1) else "")
            .filter { it.isNotBlank() }.joinToString(" · ")
        val old = active[key]?.notification
        if (old != null && old.extras.getString(Notification.EXTRA_TITLE) == title &&
            old.extras.getString(Notification.EXTRA_TEXT) == text &&
            old.extras.getBoolean(REQUEST_PROMOTION) == pin) continue
        val builder = doseNotification(title, text, pin, tracked.size, midnight)
            .setContentIntent(doseAction(key, false))
            .addAction(Notification.Action.Builder(null, getString(R.string.taken), command("done", key)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.snooze), doseAction(key, true)).build())
        if (pin) builder.addAction(Notification.Action.Builder(null, getString(R.string.unpin), command("unpin", key)).build())
        else builder.addAction(Notification.Action.Builder(null, getString(R.string.snooze_hour), command("later", key)).build())
        nm.notify(key, 1, builder.build())
        edit.putString("sent/$key", entry.due)
    }
    edit.apply()
    val alarms = getSystemService(AlarmManager::class.java)
    val tick = command("tick")
    if (store.all().any { it.enabled }) {
        val next = pending.firstOrNull { it.due > now.format(hm) }
        val at = next?.let { date.atTime(LocalTime.parse(it.due)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at ?: midnight, tick)
    } else alarms.cancel(tick)
    Widget.render(this, entries, date)
}

internal const val TIMER_CHANNEL = "countdown"
private const val TIMER_ID = 2

fun Context.timerNotificationsEnabled() = canNotify() &&
    getSystemService(NotificationManager::class.java).getNotificationChannel(TIMER_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

// Use the system chronometer: no foreground service or per-second wakeups.
private fun Context.syncCountdowns(store: Plans, pending: List<Entry>, now: LocalDateTime) {
    val nm = getSystemService(NotificationManager::class.java)
    val running = nm.activeNotifications.filter { it.id == TIMER_ID }.associateBy { it.tag }
    val timers = pending.filter {
        it.later != null && it.due > now.format(hm) && store.prefs.getString("timer/${it.key}", null) == it.due
    }.associateBy { it.key }
    for (tag in running.keys) if (tag !in timers) nm.cancel(tag, TIMER_ID)
    val edit = store.prefs.edit()
    for (k in store.prefs.all.keys) {
        if (k.startsWith("timer/") && k.removePrefix("timer/") !in timers) edit.remove(k)
    }
    edit.apply()
    if (timers.isEmpty() || !timerNotificationsEnabled()) return
    for ((key, item) in timers) {
        val end = item.date.atTime(LocalTime.parse(item.due)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val remaining = end - System.currentTimeMillis()
        if (remaining <= 0) continue
        val title = getString(R.string.timer_title, item.plan.name, item.due)
        val old = running[key]?.notification
        if (old != null && old.`when` == end && old.extras.getString(Notification.EXTRA_TITLE) == title &&
            !old.extras.getBoolean(REQUEST_PROMOTION) && old.flags and Notification.FLAG_ONGOING_EVENT == 0) continue
        val stop = command("stop", key)
        val builder = countdownBuilder(end).setContentTitle(title)
            .setContentText(getString(R.string.timer_hint))
            .setDeleteIntent(stop)
            .addAction(Notification.Action.Builder(null, getString(R.string.taken), command("done", key)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.stop_timer), stop).build())
        nm.notify(key, TIMER_ID, builder.build())
    }
}

private fun Context.countdownBuilder(end: Long): Notification.Builder {
    return Notification.Builder(this, TIMER_CHANNEL)
        .setSmallIcon(R.drawable.pill).setContentIntent(openApp())
        .setCategory(Notification.CATEGORY_REMINDER).setVisibility(Notification.VISIBILITY_PRIVATE)
        .setWhen(end).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        .setTimeoutAfter(maxOf(1L, end - System.currentTimeMillis())).setOnlyAlertOnce(true)
}

internal const val LIVE_TEST_ID = 4
internal fun Context.startLiveTest() {
    val nm = getSystemService(NotificationManager::class.java)
    val promote = Build.VERSION.SDK_INT >= 36 && nm.canPostPromotedNotifications()
    val test = doseNotification(getString(R.string.live_test_title), getString(R.string.live_test_hint),
        promote, 1, System.currentTimeMillis() + 60_000L)
        .addAction(Notification.Action.Builder(null, getString(R.string.stop_test), command("stop-test")).build())
        .build()
    nm.notify(LIVE_TEST_ID, test)
}

class Reminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val action = intent.action) {
            "stop-test" -> context.getSystemService(NotificationManager::class.java).cancel(LIVE_TEST_ID)
            "unpin" -> {
                val store = Plans(context)
                val key = intent.getStringExtra("key")
                store.entries().find { it.key == key }?.let {
                    store.prefs.edit().putString("unpin/$key", it.due).apply()
                }
                context.refresh()
            }
            "done", "later" -> context.record(intent.getStringExtra("key").orEmpty(), action)
            "timer" -> if (context.timerNotificationsEnabled()) {
                context.record(intent.getStringExtra("key").orEmpty(), action, LocalTime.now().plusMinutes(10))
            } else Toast.makeText(context, context.getString(R.string.enable_timer), Toast.LENGTH_LONG).show()
            "stop" -> {
                Plans(context).prefs.edit().remove("timer/${intent.getStringExtra("key")}").apply()
                context.refresh()
            }
            else -> {
                val store = Plans(context)
                if (action == Intent.ACTION_BOOT_COMPLETED) {
                    val edit = store.prefs.edit()
                    store.entries().forEach { edit.remove("sent/${it.key}") }
                    edit.apply()
                }
                context.refresh()
            }
        }
    }
}
