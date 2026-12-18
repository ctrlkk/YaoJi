package io.github.ctrlkk.yaoji

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.Toast

class BackgroundActivity : AppScreen() {
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private val packageUri get() = Uri.parse("package:$packageName")
    private val details get() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
    private val warning get() = getColor(R.color.attention)

    override fun onResume() {
        super.onResume()
        refresh()
        val first = page.childCount == 0
        page.removeAllViews()
        page.line("‹  返回设置", 16, green, 0).apply {
            minHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
            pressFeedback()
            setOnClickListener { finish() }
        }
        page.line("后台运行保障", 26, ink, 0)
        page.line("从系统设置返回时会自动更新检测结果。", 14)
        val enabled = canNotify()
        val channel = nm.getNotificationChannel(CHANNEL)
        val quiet = enabled && channel != null && channel.importance < NotificationManager.IMPORTANCE_DEFAULT
        card().apply {
            heading("服药通知", when {
                !enabled -> "未开启"
                quiet -> "静默通知"
                else -> "已开启"
            }, enabled && !quiet)
            line(when {
                !nm.areNotificationsEnabled() -> "请允许药记发送通知。"
                !enabled -> "请打开「服药提醒」通知类别。"
                quiet -> "当前通知不会响铃，可在系统中修改提示方式。"
                else -> "测试会立即发送一条服药通知，不影响计划和记录。"
            }, 14)
            row().apply {
                button(if (enabled) "通知设置" else "开启通知", !enabled) { notifications() }
                if (enabled) button("发送测试提醒", true) { sendTest() }
            }
            liveTestButton()
        }
        val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val restricted = Build.VERSION.SDK_INT >= 28 && getSystemService(ActivityManager::class.java).isBackgroundRestricted
        card().apply {
            heading("电池优化", if (exempt) "已豁免" else "系统优化中", exempt)
            line(if (exempt) "药记已获准忽略系统电池优化。"
                else "如果熄屏后提醒经常延迟，可申请忽略电池优化。这可能增加耗电。", 14)
            if (restricted) line("系统限制了后台活动，请在应用信息的电池设置中取消限制。", 14, warning)
            if (!exempt) button("申请忽略电池优化") {
                open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri))
            }
            if (restricted || exempt) button("查看应用信息") { open(details) }
        }
        val guide = startupGuide()
        val shortcut = guide.shortcut?.takeIf { isSystemScreen(it) }
        card().apply {
            heading("后台自启动", "需手动确认", null)
            line(guide.instructions, 14)
            button(if (shortcut == null) "打开系统设置" else "打开自启动管理") {
                open(shortcut ?: Intent(Settings.ACTION_SETTINGS), Intent(Settings.ACTION_SETTINGS))
            }
        }
        card().apply {
            heading("最近任务锁定", "可选", null)
            line("打开最近任务，${guide.lock}。如果没有锁定选项，可跳过此项。", 14)
        }
        page.line("测试仅检查当前通知能否显示。系统省电、勿扰模式和厂商后台策略仍可能影响提醒。强行停止药记后请重新打开。", 13, muted, 14)
        if (first) page.enter(1)
    }

    private fun LinearLayout.heading(title: String, status: String, ok: Boolean?) {
        row().apply {
            line(title, 18, ink, 0)
            line(status, 14, when (ok) { true -> green; false -> warning; null -> muted }, 3)
                .gravity = Gravity.END
        }
    }

    private fun notifications() {
        val app = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        if (!nm.areNotificationsEnabled()) open(app)
        else open(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL), app)
    }

    private fun sendTest() {
        if (!canNotify()) {
            notifications()
            return
        }
        val test = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.pill)
            .setContentTitle("药记 · 测试提醒")
            .setContentText("这是一条测试通知，无需服药。")
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(openApp()).setAutoCancel(true).setTimeoutAfter(60_000L)
            .build()
        try {
            nm.notify("notification-test", 3, test)
            toast("已发送，请下拉通知栏查看")
        } catch (_: SecurityException) {
            toast("请检查药记的通知权限")
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun open(intent: Intent, fallback: Intent = details) {
        for (target in listOf(intent, fallback)) {
            try {
                startActivity(target)
                return
            } catch (_: ActivityNotFoundException) {
                // Some Android variants omit the standard settings activities.
            } catch (_: SecurityException) {
                // A vendor can limit its settings screen to system callers.
            }
        }
        toast("无法直接打开，请在手机设置中搜索「药记」")
    }

    private fun isSystemScreen(i: Intent): Boolean {
        val info = packageManager.resolveActivity(i, PackageManager.MATCH_SYSTEM_ONLY)?.activityInfo ?: return false
        return info.exported && info.enabled && (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
            (info.permission == null || checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
    }
}

private data class StartupGuide(
    val instructions: String,
    val shortcut: Intent? = null,
    val lock: String = "点药记图标或长按任务卡片，选择「锁定」"
)

private fun startupGuide(): StartupGuide {
    val vendor = "${Build.BRAND} ${Build.MANUFACTURER}".lowercase()
    fun matches(vararg names: String) = names.any { vendor.contains(it) }
    fun screen(pkg: String, name: String) = Intent().setClassName(pkg, name)
    return when {
        matches("xiaomi", "redmi", "poco") -> StartupGuide(
            "在手机设置中搜索「自启动」或「后台自启动」，找到药记并开启。",
            screen("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            "长按药记卡片，点小锁图标")
        matches("honor") -> StartupGuide(
            "搜索「应用启动管理」，找到药记，改为手动管理并允许自启动、后台活动。",
            screen("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            "下滑药记卡片，查看是否出现锁标记")
        matches("huawei") -> StartupGuide(
            "在「应用启动管理」中找到药记，改为手动管理并允许自启动、后台活动。",
            screen("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            "下滑药记卡片，查看是否出现锁标记")
        matches("oppo", "oneplus", "realme") -> StartupGuide(
            "在设置中搜索「自启动管理」，允许药记自启动。部分版本在「应用耗电管理」中设置。",
            screen("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            "点药记卡片右上角菜单，选择「锁定」")
        matches("vivo", "iqoo") -> StartupGuide(
            "在手机设置中搜索「自启动」，或在 i 管家 → 应用管理 → 权限管理中允许药记自启动。",
            screen("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"))
        matches("samsung") -> StartupGuide(
            "在设置中搜索「后台使用限制」，将药记加入「从不自动休眠的应用程序」。")
        else -> StartupGuide("在手机设置中搜索「自启动」或「启动管理」，允许药记自启动。没有此选项的系统可跳过。")
    }
}
