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
        page.line(getString(R.string.back_settings), 16, green, 0).apply {
            minHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
            pressFeedback()
            setOnClickListener { finish() }
        }
        page.line(getString(R.string.background), 26, ink, 0)
        page.line(getString(R.string.refresh_hint), 14)
        val enabled = canNotify()
        val channel = nm.getNotificationChannel(CHANNEL)
        val quiet = enabled && channel != null && channel.importance < NotificationManager.IMPORTANCE_DEFAULT
        card().apply {
            heading(getString(R.string.notifications), when {
                !enabled -> getString(R.string.disabled)
                quiet -> getString(R.string.silent)
                else -> getString(R.string.enabled)
            }, enabled && !quiet)
            line(when {
                !nm.areNotificationsEnabled() -> getString(R.string.allow_notifications)
                !enabled -> getString(R.string.allow_channel)
                quiet -> getString(R.string.silent_hint)
                else -> getString(R.string.test_hint)
            }, 14)
            row().apply {
                button(if (enabled) getString(R.string.notification_settings) else getString(R.string.enable_notifications), !enabled) { notifications() }
                if (enabled) button(getString(R.string.send_test), true) { sendTest() }
            }
            liveTestButton()
        }
        val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val restricted = Build.VERSION.SDK_INT >= 28 && getSystemService(ActivityManager::class.java).isBackgroundRestricted
        card().apply {
            heading(getString(R.string.battery), if (exempt) getString(R.string.exempt) else getString(R.string.optimized), exempt)
            line(if (exempt) getString(R.string.exempt_hint)
                else getString(R.string.battery_hint), 14)
            if (restricted) line(getString(R.string.restricted), 14, warning)
            if (!exempt) button(getString(R.string.request_exemption)) {
                open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri))
            }
            if (restricted || exempt) button(getString(R.string.app_info)) { open(details) }
        }
        val guide = startupGuide()
        val shortcut = guide.shortcut?.takeIf { isSystemScreen(it) }
        card().apply {
            heading(getString(R.string.auto_start), getString(R.string.check_manually), null)
            line(getString(guide.instructions), 14)
            button(if (shortcut == null) getString(R.string.system_settings) else getString(R.string.startup_settings)) {
                open(shortcut ?: Intent(Settings.ACTION_SETTINGS), Intent(Settings.ACTION_SETTINGS))
            }
        }
        card().apply {
            heading(getString(R.string.lock_recents), getString(R.string.optional), null)
            line(getString(R.string.lock_hint, getString(guide.lock)), 14)
        }
        page.line(getString(R.string.background_note), 13, muted, 14)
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
            .setContentTitle(getString(R.string.test_title))
            .setContentText(getString(R.string.test_message))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(openApp()).setAutoCancel(true).setTimeoutAfter(60_000L)
            .build()
        try {
            nm.notify("notification-test", 3, test)
            toast(getString(R.string.test_sent))
        } catch (_: SecurityException) {
            toast(getString(R.string.permission_error))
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
        toast(getString(R.string.settings_error))
    }

    private fun isSystemScreen(i: Intent): Boolean {
        val info = packageManager.resolveActivity(i, PackageManager.MATCH_SYSTEM_ONLY)?.activityInfo ?: return false
        return info.exported && info.enabled && (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
            (info.permission == null || checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
    }
}

private data class StartupGuide(
    val instructions: Int,
    val shortcut: Intent? = null,
    val lock: Int = R.string.lock_default
)

private fun startupGuide(): StartupGuide {
    val vendor = "${Build.BRAND} ${Build.MANUFACTURER}".lowercase()
    fun matches(vararg names: String) = names.any { vendor.contains(it) }
    fun screen(pkg: String, name: String) = Intent().setClassName(pkg, name)
    return when {
        matches("xiaomi", "redmi", "poco") -> StartupGuide(
            R.string.startup_xiaomi,
            screen("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            R.string.lock_xiaomi)
        matches("honor") -> StartupGuide(
            R.string.startup_honor,
            screen("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            R.string.lock_swipe)
        matches("huawei") -> StartupGuide(
            R.string.startup_huawei,
            screen("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            R.string.lock_swipe)
        matches("oppo", "oneplus", "realme") -> StartupGuide(
            R.string.startup_oppo,
            screen("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            R.string.lock_oppo)
        matches("vivo", "iqoo") -> StartupGuide(
            R.string.startup_vivo,
            screen("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"))
        matches("samsung") -> StartupGuide(
            R.string.startup_samsung)
        else -> StartupGuide(R.string.startup_default)
    }
}
