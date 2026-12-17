package app.suican

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import java.time.*

internal const val CHANNEL = "daily"
private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
internal fun Context.openApp(): PendingIntent =
    PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), FLAGS)

internal fun Context.command(type: String, key: String = ""): PendingIntent {
    val intent = Intent(this, Reminder::class.java).setAction(type)
        .setData(Uri.parse("suican://entry/$key")).putExtra("key", key)
    return PendingIntent.getBroadcast(this, 0, intent, FLAGS)
}

fun Context.canNotify(): Boolean = getSystemService(NotificationManager::class.java).run {
    areNotificationsEnabled() && getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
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
    nm.createNotificationChannel(NotificationChannel(CHANNEL, "服药提醒", NotificationManager.IMPORTANCE_DEFAULT))
    syncCountdowns(store, pending, now)
    val active = nm.activeNotifications.filter { it.id == 1 }.map { it.tag }.toSet()
    for (tag in active) {
        if (tag == null) nm.cancel(1)
        else if (due.none { it.key == tag }) nm.cancel(tag, 1)
    }
    val edit = store.prefs.edit()
    if (canNotify()) for (entry in due) {
        val key = entry.key
        val last = store.prefs.getString("sent/$key", null)
        if (last == entry.due && key !in active) continue // Dismissal keeps the widget pending.
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.pill).setContentTitle("${entry.plan.name} · ${entry.slot.time} 待服")
            .setContentText(listOf(entry.plan.dose, entry.plan.note).filter { it.isNotBlank() }.joinToString(" · "))
            .setCategory(Notification.CATEGORY_REMINDER).setContentIntent(openApp())
            .setOnlyAlertOnce(true).setTimeoutAfter(maxOf(1L, midnight - System.currentTimeMillis()))
            .addAction(Notification.Action.Builder(null, "已服", command("done", key)).build())
            .addAction(Notification.Action.Builder(null, "倒计时10分钟", command("timer", key)).build())
            .addAction(Notification.Action.Builder(null, "推迟 1 小时", command("later", key)).build())
            .build()
        nm.notify(key, 1, notification)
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
// Notification.EXTRA_REQUEST_PROMOTED_ONGOING is a public constant starting in SDK 37.
private const val REQUEST_PROMOTION = "android.requestPromotedOngoing"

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
    val promote = Build.VERSION.SDK_INT >= 36 && nm.canPostPromotedNotifications()
    for ((key, item) in timers) {
        val end = item.date.atTime(LocalTime.parse(item.due)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val remaining = end - System.currentTimeMillis()
        if (remaining <= 0) continue
        val title = "${item.plan.name} · ${item.due} 再提醒"
        val old = running[key]?.notification
        if (old != null && old.`when` == end && old.extras.getString(Notification.EXTRA_TITLE) == title &&
            old.extras.getBoolean(REQUEST_PROMOTION) == promote) continue
        val stop = command("stop", key)
        val builder = countdownBuilder(end).setContentTitle(title)
            .setContentText("结束倒计时不会取消本次提醒")
            .setDeleteIntent(stop)
            .addAction(Notification.Action.Builder(null, "已服", command("done", key)).build())
            .addAction(Notification.Action.Builder(null, "结束倒计时", stop).build())
        nm.notify(key, TIMER_ID, builder.build())
    }
}

private fun Context.countdownBuilder(end: Long): Notification.Builder {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(TIMER_CHANNEL, "服药倒计时", NotificationManager.IMPORTANCE_LOW))
    return Notification.Builder(this, TIMER_CHANNEL)
        .setSmallIcon(R.drawable.pill).setContentIntent(openApp())
        .setCategory(Notification.CATEGORY_REMINDER).setVisibility(Notification.VISIBILITY_PRIVATE)
        .setWhen(end).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        .setTimeoutAfter(maxOf(1L, end - System.currentTimeMillis())).setOngoing(true).setOnlyAlertOnce(true)
        .apply {
            if (Build.VERSION.SDK_INT >= 36 && nm.canPostPromotedNotifications()) {
                addExtras(Bundle().apply { putBoolean(REQUEST_PROMOTION, true) })
            }
        }
}

internal const val LIVE_TEST_ID = 4
internal fun Context.startLiveTest() {
    val test = countdownBuilder(System.currentTimeMillis() + 60_000L)
        .setContentTitle("药记 · 灵动岛测试")
        .setContentText("仅测试实时通知，无需服药。")
        .addAction(Notification.Action.Builder(null, "结束测试", command("stop-test")).build())
        .build()
    getSystemService(NotificationManager::class.java).notify(LIVE_TEST_ID, test)
}

class Reminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val action = intent.action) {
            "stop-test" -> context.getSystemService(NotificationManager::class.java).cancel(LIVE_TEST_ID)
            "done", "later" -> context.record(intent.getStringExtra("key").orEmpty(), action)
            "timer" -> if (context.timerNotificationsEnabled()) {
                context.record(intent.getStringExtra("key").orEmpty(), action, LocalTime.now().plusMinutes(10))
            } else Toast.makeText(context, "请在通知设置中开启服药倒计时", Toast.LENGTH_LONG).show()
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
