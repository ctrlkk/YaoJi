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
import java.time.format.DateTimeFormatter
import java.util.Locale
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
        button("灵动岛测试") { testLiveUpdate() }
    }

    private fun testLiveUpdate() {
        val nm = getSystemService(NotificationManager::class.java)
        val blocked = !canNotify()
        val builder = AlertDialog.Builder(this).setTitle("灵动岛测试")
        if (blocked) {
            builder.setMessage("请先允许药记发送通知，并开启「服药提醒」，再返回测试。")
                .setNegativeButton("取消", null).setPositiveButton("通知设置") { _, _ ->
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
                Toast.makeText(this, "无法发送测试，请检查通知权限", Toast.LENGTH_LONG).show()
                return
            }
        }
        val dialog = builder.setMessage("正在检查系统通知状态…")
            .setNegativeButton("关闭窗口", null)
            .setPositiveButton("结束测试") { _, _ -> nm.cancel(LIVE_TEST_ID) }.show()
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
                    dialog.setMessage(if (seen) "测试已结束，服药计划和记录未改变。" else "未检测到测试通知，请检查系统通知设置。")
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).visibility = View.GONE
                    return
                }
                seen = true
                val seconds = ((test.`when` + 60_000L - System.currentTimeMillis() + 999) / 1000).coerceIn(0L, 60L)
                val status = when {
                    Build.VERSION.SDK_INT < 36 -> "当前系统低于 Android 16，仅显示普通待服通知。"
                    test.flags and Notification.FLAG_PROMOTED_ONGOING != 0 ->
                        "系统已提升为实时通知。请回到桌面查看状态栏，具体样式由手机系统决定。"
                    !nm.canPostPromotedNotifications() ->
                        "系统未开放或未允许实时更新，当前为普通待服通知。"
                    else -> "已请求实时更新，系统暂未提升。可回到桌面查看实际效果。"
                }
                dialog.setMessage("$status\n\n模拟待服通知将在 $seconds 秒后移除，不会记录服药。")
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
        page.line("药记", 29, ink)
        page.line(today.format(DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.CHINA)))
        val tabs = page.row()
        listOf("今日", "计划", "记录", "设置").forEachIndexed { i, title ->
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
            page.button("通知未开启  ·  前往设置", true) { notificationSettings() }
        when (tab) {
            0 -> {
                val entries = store.entries(today)
                val count = entries.count { it.taken != null }
                if (entries.isEmpty()) {
                    card().apply {
                        line(if (plans.isEmpty()) "添加第一种药" else "今天没有服药安排", 21, ink)
                        line("可以设置多个提醒时间，也可以只选每周的某几天。")
                    }
                } else {
                    page.line("今日已服 $count / ${entries.size} 次", 18, ink, 18)
                    entries.forEach { doseCard(it) }
                }
                page.button("＋  添加药品", plans.isEmpty()) { edit(null) }
            }
            1 -> {
                page.button("＋  添加药品", true) { edit(null) }
                plans.forEach { p ->
                    card().apply {
                        tag = p.key
                        line(p.name, 21, ink)
                        line((if (p.enabled) "" else "已暂停  ·  ") + p.repeatText, 15, green)
                        line(p.slots.joinToString("   ") { it.time }, 18, ink)
                        val details = listOf(p.dose, p.note).filter { it.isNotBlank() }
                        if (details.isNotEmpty()) line(details.joinToString("  ·  "))
                        row().apply {
                            button("编辑") { edit(p) }
                            button(if (p.enabled) "暂停" else "恢复") { save(p.copy(enabled = !p.enabled)) }
                            button("删除") {
                                confirm("删除「${p.name}」的提醒？已服记录会保留。", "删除") {
                                    store.save(store.all().filterNot { it.key == p.key })
                                    refresh()
                                }
                            }
                        }
                    }
                }
            }
            2 -> {
                page.line("近七天已服记录", 18, ink, 16)
                val data = store.prefs.all
                for (n in 0..6) {
                    val date = today.minusDays(n.toLong())
                    val records = data.filterKeys { it.startsWith("taken/$date/") }.toList().sortedBy { it.second.toString() }
                    card().apply {
                        val day = when (n) {
                            0 -> "今天"
                            1 -> "昨天"
                            else -> "周${weekdays[date.dayOfWeek.value-1]}"
                        }
                        line("${date.monthValue}月${date.dayOfMonth}日  $day", 16, green, 0)
                        if (records.isEmpty()) line("暂无记录")
                        for ((k, at) in records) {
                            val label = data["label/${k.removePrefix("taken/")}"]
                            line("$at 已服  ·  计划 $label", 15, ink)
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
            line(item.caption, 16, green, 0)
            line(item.plan.name, 22, ink)
            val details = listOf(item.plan.dose, item.plan.note).filter { it.isNotBlank() }
            if (details.isNotEmpty()) line(details.joinToString("  ·  "))
            if (store.prefs.contains("timer/${item.key}")) {
                button("结束倒计时，保留 ${item.due} 提醒") {
                    store.prefs.edit().remove("timer/${item.key}").apply()
                    refresh()
                }
            }
            if (item.taken != null) button("撤销记录") {
                confirm("撤销「${item.plan.name}」${item.taken} 的记录？", "撤销") { record(item.key, "undo") }
            } else row().apply {
                button("稍后提醒") { snooze(item) }
                button("✓  已服", true) { record(item.key, "done") }
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    private fun confirm(message: String, action: String, callback: () -> Unit) {
        AlertDialog.Builder(this).setMessage(message).setNegativeButton("取消", null)
            .setPositiveButton(action) { _, _ -> callback() }.show()
    }
    private fun snooze(item: Entry) {
        val now = LocalTime.now().withSecond(0).withNano(0)
        val base = maxOf(LocalTime.parse(item.due), now)
        if (base == LocalTime.of(23,59)) return toast("今天没有更晚的时间了")
        val choices = listOf("推迟10分钟" to base.plusMinutes(10), "推迟30分钟" to base.plusMinutes(30),
            "推迟1小时" to base.plusHours(1), "午餐时" to LocalTime.NOON, "晚餐时" to LocalTime.of(18,30))
            .filter { it.second > base }.sortedBy { it.second }
        val content = column(14)
        val timer = CheckBox(this).apply {
            text = "在通知栏显示普通倒计时"
            isEnabled = timerNotificationsEnabled()
            isChecked = isEnabled && store.prefs.contains("timer/${item.key}")
        }
        content.put(timer)
        if (!timer.isEnabled) content.line("请先在通知设置中开启服药提醒和倒计时", 13)
        val dialog = AlertDialog.Builder(this).setTitle("仅推迟本次 · ${item.plan.name}")
            .setView(ScrollView(this).apply { addView(content) }).setNegativeButton("取消", null).create()
        fun select(time: LocalTime) {
            record(item.key, if (timer.isChecked) "timer" else "later", time)
            dialog.dismiss()
        }
        for ((title, time) in choices) content.button("$title　${time.format(hm)}") { select(time) }
        content.button("自定义时间") {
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
        wheels.line("时", 16)
        val minute = wheel(59, time.minute)
        wheels.line("分", 16)
        content.row().apply {
            for ((label, t) in listOf("早上" to "08:00", "中午" to "12:00", "晚上" to "18:30")) {
                button("$label\n$t") {
                    hour.value = LocalTime.parse(t).hour
                    minute.value = LocalTime.parse(t).minute
                }
            }
        }
        AlertDialog.Builder(this).setTitle("选择时间").setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ -> result(LocalTime.of(hour.value, minute.value)) }.show()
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
        val name = input("药品名称", old?.name)
        val dose = input("每次用量（选填）", old?.dose)
        val note = input("备注（选填）", old?.note)
        val days = (old?.days ?: (1..7).toSet()).toMutableSet()
        box.line("重复  ·  绿色为选中", 14, muted, 12)
        val presets = box.row()
        val week = box.row()
        val updateDays = mutableListOf<() -> Unit>()
        for (day in 1..7) {
            val chip = week.line(weekdays[day-1].toString(), 15, green)
            fun style() {
                chip.isSelected = day in days
                chip.rounded(if (chip.isSelected) green else pale)
                chip.setTextColor(if (chip.isSelected) onAccent else green)
            }
            chip.gravity = Gravity.CENTER
            chip.minHeight = dp(44)
            chip.pressFeedback()
            chip.contentDescription = "周${weekdays[day-1]}"
            chip.setOnClickListener {
                if (!days.add(day)) days.remove(day)
                style()
            }
            updateDays.add(::style)
            style()
        }
        for ((title, range) in listOf("每天" to 1..7, "周一至五" to 1..5, "周末" to 6..7)) {
            presets.button(title) {
                days.clear()
                days.addAll(range)
                updateDays.forEach { it() }
            }
        }
        val slots = (old?.slots ?: listOf(Slot("08:00"))).toMutableList()
        box.line("提醒时间  ·  点击时间修改", 14, muted, 12)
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
                            if (slots.any { it != slot && it.time == value }) toast("时间已存在")
                            else {
                                slots[slots.indexOf(slot)] = slot.copy(time = value)
                                showTimes()
                            }
                        }
                    }
                    if (slots.size > 1) button("移除") { slots.remove(slot); showTimes() }
                }
            }
        }
        showTimes()
        box.button("＋  添加时间") {
            pick(LocalTime.parse(slots.last().time).plusHours(4)) { t ->
                if (slots.any { it.time == t.format(hm) }) toast("时间已存在")
                else { slots.add(Slot(t.format(hm))); showTimes() }
            }
        }
        box.line("从今天开始生效，已过的时间也会列为待服。", 13)
        val form = ScrollView(this).apply { addView(box) }
        val dialog = AlertDialog.Builder(this).setTitle(if (old == null) "添加药品" else "编辑药品")
            .setView(form).setPositiveButton("保存", null).setNegativeButton("取消", null).create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = name.text.toString().trim()
            when {
                title.isEmpty() -> name.error = "请输入药品名称"
                days.isEmpty() -> toast("请至少选择一天")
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
            line("应用外观", 19, ink)
            val current = store.prefs.getInt("appearance", 0)
            row().apply {
                val modes = listOf("跟随系统" to 0, "浅色" to Configuration.UI_MODE_NIGHT_NO,
                    "深色" to Configuration.UI_MODE_NIGHT_YES)
                for ((title, mode) in modes) {
                    button(title, mode == current) {
                        if (mode != current) {
                            store.prefs.edit().putInt("appearance", mode).apply()
                            recreate()
                        }
                    }.isSelected = mode == current
                }
            }
            line("桌面小组件和通知跟随系统外观。", 13)
        }
        card().apply {
            line("桌面小组件", 19, ink)
            line("上下滑动查看今天的用药，点药名查看详情。每行的「稍后」和「已服」只对该次生效。卡片太小时可长按放大。")
            button("添加桌面小组件") {
                AlertDialog.Builder(this@MainActivity).setTitle("选择卡片尺寸")
                    .setItems(Widget.presets.map { it.title }.toTypedArray()) { _, index ->
                        val manager = getSystemService(AppWidgetManager::class.java)
                        val component = ComponentName(this@MainActivity, Widget.presets[index].provider)
                        if (!manager.isRequestPinAppWidgetSupported ||
                            !manager.requestPinAppWidget(component, null, null))
                            toast("长按桌面空白处 → 小组件 → 药记")
                    }.setNegativeButton("取消", null).show()
            }
        }
        card().apply {
            line("通知与后台运行", 19, ink)
            line("检查通知和省电限制，了解如何允许自启动，也可以发送测试提醒。")
            button(if (canNotify()) "通知与声音" else "开启通知") { notificationSettings() }
            button("后台运行保障") { startActivity(Intent(this@MainActivity, BackgroundActivity::class.java)) }
        }
        card().apply {
            line("灵动岛 · 待服提醒", 19, ink)
            line("到点后显示「待服」，展开可点「已服」或「稍后提醒」。多次到点时优先显示最早的一次。推迟期间的倒计时只在通知栏显示。")
            if (Build.VERSION.SDK_INT >= 36) {
                put(Switch(this@MainActivity).apply {
                    text = "到点请求实时提醒"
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
                    allowed -> "系统已允许实时更新。是否显示状态栏胶囊由系统决定。"
                    exists -> "尚未允许实时更新，当前使用普通待服通知。"
                    else -> "当前系统未提供实时更新入口，使用普通待服通知。"
                }, 13)
                if (exists) button(if (allowed) "管理实时更新" else "允许实时更新") {
                    launchSettings(settings)
                }
            } else line("Android 16 以下使用普通待服通知。", 13)
            liveTestButton()
        }
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        page.line("药记 $version  ·  记录仅保存在这台设备上。", 13, muted, 12)
    }
}
