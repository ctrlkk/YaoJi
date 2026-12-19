package io.github.ctrlkk.yaoji

import android.animation.AnimatorInflater
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.app.*
import android.appwidget.AppWidgetManager
import android.content.*
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputFilter
import android.view.*
import android.widget.*
import java.time.*
import java.time.format.TextStyle
import kotlin.math.roundToInt

abstract class AppScreen : Activity() {
    protected val green get() = getColor(R.color.accent)
    protected val ink get() = getColor(R.color.ink)
    protected val muted get() = getColor(R.color.muted)
    protected val pale get() = getColor(R.color.soft)
    protected val onAccent get() = getColor(R.color.on_accent)
    protected lateinit var page: LinearLayout
    protected lateinit var scroll: ScrollView

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val night = base.getSharedPreferences("daily", MODE_PRIVATE).getInt("appearance", 0)
        if (night != 0) applyOverrideConfiguration(Configuration().apply { uiMode = night })
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 29) window.decorView.isForceDarkAllowed = false
        page = column(18)
        scroll = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.canvas))
            setOnApplyWindowInsetsListener { v, i ->
                v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
                i
            }
            addView(page)
        }
        setContentView(scroll)
    }

    protected fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
    protected fun column(pad: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }
    protected fun View.rounded(color: Int) {
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(17).toFloat() }
    }
    protected fun View.pressFeedback() {
        stateListAnimator = AnimatorInflater.loadStateListAnimator(context, R.animator.press)
    }

    protected fun View.enter(direction: Int) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        alpha = .45f
        translationX = dp(18) * direction.toFloat()
        translationY = if (direction == 0) dp(8).toFloat() else 0f
        animate().alpha(1f).translationX(0f).translationY(0f).setDuration(210)
            .setInterpolator(DecelerateInterpolator()).start()
    }
    protected fun LinearLayout.put(v: View, top: Int = 0) {
        val row = orientation == LinearLayout.HORIZONTAL
        addView(v, LinearLayout.LayoutParams(if (row) 0 else -1, -2, if (row) 1f else 0f).apply {
            topMargin = dp(top)
            if (row && childCount > 0) marginStart = dp(6)
        })
    }
    protected fun LinearLayout.line(value: String, size: Int = 15, color: Int = muted, top: Int = 6): TextView {
        val t = TextView(this@AppScreen).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (size >= 18) typeface = Typeface.DEFAULT_BOLD
        }
        put(t, top)
        return t
    }
    protected fun LinearLayout.button(value: String, primary: Boolean = false, click: () -> Unit) =
        line(value, 15, if (primary) onAccent else green, 9).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            rounded(if (primary) green else pale)
            pressFeedback()
            setOnClickListener { click() }
        }
    protected fun LinearLayout.row() = LinearLayout(this@AppScreen).also { put(it) }
    protected fun card() = column(16).also { it.rounded(getColor(R.color.surface)); page.put(it, 12) }

    protected fun LinearLayout.liveTestButton() {
        button(getString(R.string.live_test)) { testLiveUpdate() }
    }

    private fun testLiveUpdate() {
        val nm = getSystemService(NotificationManager::class.java)
        val blocked = !canNotify()
        val builder = AlertDialog.Builder(this).setTitle(getString(R.string.live_test))
        if (blocked) {
            builder.setMessage(getString(R.string.test_permission))
                .setNegativeButton(getString(R.string.cancel), null).setPositiveButton(getString(R.string.notification_settings)) { _, _ ->
                    val intent = if (nm.areNotificationsEnabled())
                        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
                    else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    try {
                        startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                    } catch (_: ActivityNotFoundException) {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    }
                }.show()
            return
        }
        fun active() = nm.activeNotifications.firstOrNull { it.id == LIVE_TEST_ID }?.notification
        val running = active() != null
        if (!running) {
            try {
                startLiveTest()
            } catch (_: SecurityException) {
                Toast.makeText(this, getString(R.string.test_failed), Toast.LENGTH_LONG).show()
                return
            }
        }
        val dialog = builder.setMessage(getString(R.string.checking))
            .setNegativeButton(getString(R.string.close), null)
            .setPositiveButton(getString(R.string.stop_test)) { _, _ -> nm.cancel(LIVE_TEST_ID) }.show()
        val handler = Handler(Looper.getMainLooper())
        var seen = running
        var attempts = 0
        val check = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                val test = active()
                if (test == null) {
                    if (!seen && ++attempts < 4) {
                        handler.postDelayed(this, 400)
                        return
                    }
                    dialog.setMessage(if (seen) getString(R.string.test_ended) else getString(R.string.test_missing))
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).visibility = View.GONE
                    return
                }
                seen = true
                val seconds = ((test.`when` + 60_000L - System.currentTimeMillis() + 999) / 1000).coerceIn(0L, 60L)
                val status = when {
                    Build.VERSION.SDK_INT < 36 -> getString(R.string.live_legacy)
                    test.flags and Notification.FLAG_PROMOTED_ONGOING != 0 ->
                        getString(R.string.live_promoted)
                    !nm.canPostPromotedNotifications() ->
                        getString(R.string.live_denied)
                    else -> getString(R.string.live_requested)
                }
                dialog.setMessage(getString(R.string.test_remaining, status, seconds))
                if (seconds == 0L) nm.cancel(LIVE_TEST_ID)
                handler.postDelayed(this, 1000)
            }
        }
        dialog.setOnDismissListener { handler.removeCallbacks(check) }
        handler.postDelayed(check, 300)
    }
}

class MainActivity : AppScreen() {
    private val store by lazy { Plans(this) }
    private var tab = 0
    private val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith("sent/") != true) {
            page.removeCallbacks(redraw)
            page.post(redraw)
        }
    }
    private val redraw = Runnable { draw(changed = true) }
    private val clock = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) = draw()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        tab = state?.getInt("tab") ?: 0
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", tab)
        super.onSaveInstanceState(outState)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        tab = 0
        scroll.scrollTo(0, 0)
    }
    override fun onResume() {
        super.onResume()
        refresh()
        store.prefs.registerOnSharedPreferenceChangeListener(changeListener)
        registerReceiver(clock, IntentFilter(Intent.ACTION_TIME_TICK))
        draw()
        intent.getStringExtra("focusEntry")?.let { key ->
            intent.removeExtra("focusEntry")
            page.post {
                page.findViewWithTag<View>(key)?.let {
                    scroll.scrollTo(0, (it.top - dp(12)).coerceAtLeast(0))
                    it.enter(0)
                }
            }
        }
        intent.getStringExtra("snooze")?.let { key ->
            intent.removeExtra("snooze")
            store.entries().find { it.key == key && it.taken == null }?.let { snooze(it) }
        }
    }
    override fun onPause() {
        page.removeCallbacks(redraw)
        store.prefs.unregisterOnSharedPreferenceChangeListener(changeListener)
        unregisterReceiver(clock)
        super.onPause()
    }

    private fun draw(direction: Int = 0, changed: Boolean = false) {
        val previous = mutableMapOf<Any, Int>()
        if (changed && ValueAnimator.areAnimatorsEnabled()) {
            for (i in 3 until page.childCount) {
                val child = page.getChildAt(i)
                child.tag?.let { previous[it] = child.y.toInt() }
            }
        }
        page.removeAllViews()
        val today = LocalDate.now()
        page.line(getString(R.string.app_name), 29, ink)
        page.line(displayDate(today, "MMMMdEEEE"))
        val tabs = page.row()
        listOf(getString(R.string.today), getString(R.string.plans), getString(R.string.history), getString(R.string.settings)).forEachIndexed { i, title ->
            tabs.button(title, tab == i) {
                val move = i.compareTo(tab)
                if (move == 0) {
                    scroll.smoothScrollTo(0, 0)
                    return@button
                }
                tab = i
                draw(direction = move)
                scroll.scrollTo(0, 0)
            }
        }
        val plans = store.all()
        if (tab == 0 && plans.any { it.enabled } && !canNotify())
            page.button(getString(R.string.notifications_off), true) { notificationSettings() }
        when (tab) {
            0 -> {
                val entries = store.entries(today)
                val count = entries.count { it.taken != null }
                if (entries.isEmpty()) {
                    card().apply {
                        line(if (plans.isEmpty()) getString(R.string.first_plan) else getString(R.string.no_doses), 21, ink)
                        line(getString(R.string.plan_hint))
                    }
                } else {
                    page.line(getString(R.string.progress_today, count, entries.size), 18, ink, 18)
                    entries.forEach { doseCard(it) }
                }
                page.button(getString(R.string.add_button), plans.isEmpty()) { edit(null) }
            }
            1 -> {
                page.button(getString(R.string.add_button), true) { edit(null) }
                plans.forEach { p ->
                    card().apply {
                        tag = p.key
                        line(p.name, 21, ink)
                        line((if (p.enabled) "" else getString(R.string.paused)) + p.repeatText(context), 15, green)
                        line(p.slots.joinToString("   ") { it.time }, 18, ink)
                        val details = listOf(p.dose, p.note).filter { it.isNotBlank() }
                        if (details.isNotEmpty()) line(details.joinToString("  ·  "))
                        row().apply {
                            button(getString(R.string.edit)) { edit(p) }
                            button(if (p.enabled) getString(R.string.pause) else getString(R.string.resume)) { save(p.copy(enabled = !p.enabled)) }
                            button(getString(R.string.delete)) {
                                confirm(getString(R.string.delete_message, p.name), getString(R.string.delete)) {
                                    store.save(store.all().filterNot { it.key == p.key })
                                    refresh()
                                }
                            }
                        }
                    }
                }
            }
            2 -> {
                page.line(getString(R.string.history_title), 18, ink, 16)
                val data = store.prefs.all
                for (n in 0..6) {
                    val date = today.minusDays(n.toLong())
                    val records = data.filterKeys { it.startsWith("taken/$date/") }.toList().sortedBy { it.second.toString() }
                    card().apply {
                        val day = when (n) {
                            0 -> getString(R.string.today_label)
                            1 -> getString(R.string.yesterday)
                            else -> weekday(date.dayOfWeek.value)
                        }
                        line("${displayDate(date, "MMMd")}  $day", 16, green, 0)
                        if (records.isEmpty()) line(getString(R.string.empty_history))
                        for ((k, at) in records) {
                            val label = data["label/${k.removePrefix("taken/")}"]
                            line(getString(R.string.history_entry, at, label), 15, ink)
                        }
                    }
                }
            }
            3 -> settingsPage()
        }
        if ((direction != 0 || changed) && ValueAnimator.areAnimatorsEnabled()) {
            for (i in 3 until page.childCount) {
                val child = page.getChildAt(i)
                val oldY = previous[child.tag]
                if (oldY == null) child.enter(direction)
                else child.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                                                ol: Int, ot: Int, or: Int, ob: Int) {
                        v.removeOnLayoutChangeListener(this)
                        val delta = oldY - t
                        if (delta == 0 || kotlin.math.abs(delta) > dp(280)) v.enter(0)
                        else {
                            v.translationY = delta.toFloat()
                            v.animate().translationY(0f).setDuration(230).setInterpolator(DecelerateInterpolator()).start()
                        }
                    }
                })
            }
        }
    }

    private fun doseCard(item: Entry) {
        card().apply {
            tag = item.key
            line(item.caption(context), 16, green, 0)
            line(item.plan.name, 22, ink)
            val details = listOf(item.plan.dose, item.plan.note).filter { it.isNotBlank() }
            if (details.isNotEmpty()) line(details.joinToString("  ·  "))
            if (store.prefs.contains("timer/${item.key}")) {
                button(getString(R.string.keep_reminder, item.due)) {
                    store.prefs.edit().remove("timer/${item.key}").apply()
                    refresh()
                }
            }
            if (item.taken != null) button(getString(R.string.undo_record)) {
                confirm(getString(R.string.undo_message, item.plan.name, item.taken), getString(R.string.undo)) { record(item.key, "undo") }
            } else row().apply {
                button(getString(R.string.snooze)) { snooze(item) }
                button(getString(R.string.mark_taken), true) { record(item.key, "done") }
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    private fun confirm(message: String, action: String, callback: () -> Unit) {
        AlertDialog.Builder(this).setMessage(message).setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(action) { _, _ -> callback() }.show()
    }
    private fun snooze(item: Entry) {
        val now = LocalTime.now().withSecond(0).withNano(0)
        val base = maxOf(LocalTime.parse(item.due), now)
        if (base == LocalTime.of(23,59)) return toast(getString(R.string.no_time))
        val choices = listOf(getString(R.string.ten_minutes) to base.plusMinutes(10), getString(R.string.thirty_minutes) to base.plusMinutes(30),
            getString(R.string.one_hour) to base.plusHours(1), getString(R.string.lunch) to LocalTime.NOON, getString(R.string.dinner) to LocalTime.of(18,30))
            .filter { it.second > base }.sortedBy { it.second }
        val content = column(14)
        val timer = CheckBox(this).apply {
            text = getString(R.string.show_timer)
            isEnabled = timerNotificationsEnabled()
            isChecked = isEnabled && store.prefs.contains("timer/${item.key}")
        }
        content.put(timer)
        if (!timer.isEnabled) content.line(getString(R.string.timer_permission), 13)
        val dialog = AlertDialog.Builder(this).setTitle(getString(R.string.snooze_title, item.plan.name))
            .setView(ScrollView(this).apply { addView(content) }).setNegativeButton(getString(R.string.cancel), null).create()
        fun select(time: LocalTime) {
            record(item.key, if (timer.isChecked) "timer" else "later", time)
            dialog.dismiss()
        }
        for ((title, time) in choices) content.button("$title　${time.format(hm)}") { select(time) }
        content.button(getString(R.string.custom_time)) {
            pick(choices.firstOrNull()?.second ?: LocalTime.of(23,59), ::select)
        }
        dialog.show()
    }
    private fun pick(time: LocalTime, result: (LocalTime) -> Unit) {
        val content = column(16)
        val wheels = content.row().apply { gravity = Gravity.CENTER_VERTICAL }
        fun wheel(max: Int, initial: Int) = NumberPicker(this).apply {
            minValue = 0
            maxValue = max
            setFormatter { it.toString().padStart(2, '0') }
            value = initial
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            wheels.put(this)
        }
        val hour = wheel(23, time.hour)
        wheels.line(getString(R.string.hour), 16)
        val minute = wheel(59, time.minute)
        wheels.line(getString(R.string.minute), 16)
        content.row().apply {
            for ((label, t) in listOf(getString(R.string.morning) to "08:00", getString(R.string.noon) to "12:00", getString(R.string.evening) to "18:30")) {
                button("$label\n$t") {
                    hour.value = LocalTime.parse(t).hour
                    minute.value = LocalTime.parse(t).minute
                }
            }
        }
        AlertDialog.Builder(this).setTitle(getString(R.string.pick_time)).setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.ok)) { _, _ -> result(LocalTime.of(hour.value, minute.value)) }.show()
    }
    private fun save(p: Plan) {
        val list = store.all().toMutableList()
        val i = list.indexOfFirst { it.key == p.key }
        if (i < 0) list.add(p) else list[i] = p
        store.save(list)
        refresh()
        if (p.enabled && Build.VERSION.SDK_INT >= 33 && !canNotify())
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun edit(old: Plan?) {
        val box = column(18)
        fun input(label: String, value: String?) = EditText(this).apply {
            hint = label
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(60))
            setText(value)
            box.put(this)
        }
        val name = input(getString(R.string.medicine_name), old?.name)
        val dose = input(getString(R.string.dose), old?.dose)
        val note = input(getString(R.string.note), old?.note)
        val days = (old?.days ?: (1..7).toSet()).toMutableSet()
        box.line(getString(R.string.repeat_hint), 14, muted, 12)
        val presets = box.row()
        val week = box.row()
        val updateDays = mutableListOf<() -> Unit>()
        for (day in 1..7) {
            val chip = week.line(weekday(day, TextStyle.NARROW), 15, green)
            fun style() {
                chip.isSelected = day in days
                chip.rounded(if (chip.isSelected) green else pale)
                chip.setTextColor(if (chip.isSelected) onAccent else green)
            }
            chip.gravity = Gravity.CENTER
            chip.minHeight = dp(44)
            chip.pressFeedback()
            chip.contentDescription = weekday(day, TextStyle.FULL)
            chip.setOnClickListener {
                if (!days.add(day)) days.remove(day)
                style()
            }
            updateDays.add(::style)
            style()
        }
        for ((title, range) in listOf(getString(R.string.daily) to 1..7, getString(R.string.workdays) to 1..5, getString(R.string.weekends) to 6..7)) {
            presets.button(title) {
                days.clear()
                days.addAll(range)
                updateDays.forEach { it() }
            }
        }
        val slots = (old?.slots ?: listOf(Slot("08:00"))).toMutableList()
        box.line(getString(R.string.time_hint), 14, muted, 12)
        val times = column(0)
        box.put(times)
        fun showTimes() {
            times.removeAllViews()
            slots.sortBy { it.time }
            for (slot in slots) {
                times.row().apply {
                    if (times.isLaidOut) enter(0)
                    button(slot.time) {
                        pick(LocalTime.parse(slot.time)) { t ->
                            val value = t.format(hm)
                            if (slots.any { it != slot && it.time == value }) toast(getString(R.string.duplicate_time))
                            else {
                                slots[slots.indexOf(slot)] = slot.copy(time = value)
                                showTimes()
                            }
                        }
                    }
                    if (slots.size > 1) button(getString(R.string.remove)) { slots.remove(slot); showTimes() }
                }
            }
        }
        showTimes()
        box.button(getString(R.string.add_time)) {
            pick(LocalTime.parse(slots.last().time).plusHours(4)) { t ->
                if (slots.any { it.time == t.format(hm) }) toast(getString(R.string.duplicate_time))
                else { slots.add(Slot(t.format(hm))); showTimes() }
            }
        }
        box.line(getString(R.string.effective_today), 13)
        val form = ScrollView(this).apply { addView(box) }
        val dialog = AlertDialog.Builder(this).setTitle(if (old == null) getString(R.string.add_plan) else getString(R.string.edit_plan))
            .setView(form).setPositiveButton(getString(R.string.save), null).setNegativeButton(getString(R.string.cancel), null).create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = name.text.toString().trim()
            when {
                title.isEmpty() -> name.error = getString(R.string.name_required)
                days.isEmpty() -> toast(getString(R.string.day_required))
                else -> {
                    dialog.dismiss()
                    save(Plan(title, dose.text.toString().trim(), note.text.toString().trim(),
                        slots, days, old?.enabled ?: true, old?.key ?: id()))
                }
            }
        }
    }

    private fun launchSettings(intent: Intent) {
        try { startActivity(intent) }
        catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }
    private fun notificationSettings() = launchSettings(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

    private fun settingsPage() {
        card().apply {
            line(getString(R.string.appearance), 19, ink)
            val current = store.prefs.getInt("appearance", 0)
            row().apply {
                val modes = listOf(getString(R.string.system) to 0, getString(R.string.light) to Configuration.UI_MODE_NIGHT_NO,
                    getString(R.string.dark) to Configuration.UI_MODE_NIGHT_YES)
                for ((title, mode) in modes) {
                    button(title, mode == current) {
                        if (mode != current) {
                            store.prefs.edit().putInt("appearance", mode).apply()
                            recreate()
                        }
                    }.isSelected = mode == current
                }
            }
            line(getString(R.string.theme_hint), 13)
            if (Build.VERSION.SDK_INT >= 33) button(getString(R.string.language)) {
                launchSettings(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
        card().apply {
            line(getString(R.string.widgets), 19, ink)
            line(getString(R.string.widget_hint))
            button(getString(R.string.add_widget)) {
                AlertDialog.Builder(this@MainActivity).setTitle(getString(R.string.widget_size))
                    .setItems(Widget.presets.map { getString(it.title) }.toTypedArray()) { _, index ->
                        val manager = getSystemService(AppWidgetManager::class.java)
                        val component = ComponentName(this@MainActivity, Widget.presets[index].provider)
                        if (!manager.isRequestPinAppWidgetSupported ||
                            !manager.requestPinAppWidget(component, null, null))
                            toast(getString(R.string.widget_fallback))
                    }.setNegativeButton(getString(R.string.cancel), null).show()
            }
        }
        card().apply {
            line(getString(R.string.background_title), 19, ink)
            line(getString(R.string.background_hint))
            button(if (canNotify()) getString(R.string.sounds) else getString(R.string.enable_notifications)) { notificationSettings() }
            button(getString(R.string.background)) { startActivity(Intent(this@MainActivity, BackgroundActivity::class.java)) }
        }
        card().apply {
            line(getString(R.string.live_title), 19, ink)
            line(getString(R.string.live_hint))
            if (Build.VERSION.SDK_INT >= 36) {
                put(Switch(this@MainActivity).apply {
                    text = getString(R.string.live_switch)
                    minHeight = dp(48)
                    isChecked = store.prefs.getBoolean(LIVE_DOSES, true)
                    setOnCheckedChangeListener { _, enabled ->
                        store.prefs.edit().putBoolean(LIVE_DOSES, enabled).apply()
                        refresh()
                    }
                })
                val allowed = getSystemService(NotificationManager::class.java).canPostPromotedNotifications()
                val settings = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                val exists = settings.resolveActivity(packageManager) != null
                line(when {
                    allowed -> getString(R.string.live_enabled)
                    exists -> getString(R.string.live_disabled)
                    else -> getString(R.string.live_unavailable)
                }, 13)
                if (exists) button(if (allowed) getString(R.string.manage_live) else getString(R.string.allow_live)) {
                    launchSettings(settings)
                }
            } else line(getString(R.string.live_unsupported), 13)
            liveTestButton()
        }
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        page.line(getString(R.string.version_info, version), 13, muted, 12)
    }
}
