package io.github.ctrlkk.yaoji

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate

class StripWidget : Widget()
class SquareWidget : Widget()
class WideWidget : Widget()
class ListWidget : Widget()

data class Preset(val title: Int, val provider: Class<out Widget>, val width: Int, val height: Int)

open class Widget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = context.refresh()

    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, options: Bundle) {
        val date = LocalDate.now()
        val preset = presets.first { it.provider == javaClass }
        update(c, m, id, options, preset, Plans(c).entries(date), date)
    }

    companion object {
        val presets = listOf(
            Preset(R.string.preset_strip, StripWidget::class.java, 110, 40),
            Preset(R.string.preset_square, SquareWidget::class.java, 110, 110),
            Preset(R.string.preset_today, Widget::class.java, 180, 110),
            Preset(R.string.preset_wide, WideWidget::class.java, 250, 110),
            Preset(R.string.preset_list, ListWidget::class.java, 250, 180)
        )

        fun render(c: Context, entries: List<Entry>, date: LocalDate) {
            val manager = AppWidgetManager.getInstance(c)
            for (preset in presets) {
                for (id in manager.getAppWidgetIds(ComponentName(c, preset.provider))) {
                    update(c, manager, id, manager.getAppWidgetOptions(id), preset, entries, date)
                }
            }
        }

        private fun update(c: Context, manager: AppWidgetManager, id: Int, options: Bundle,
                           preset: Preset, entries: List<Entry>, date: LocalDate) {
            fun view(w: Int, h: Int): RemoteViews {
                val width = w.takeIf { it > 0 } ?: preset.width
                val height = h.takeIf { it > 0 } ?: preset.height
                return if (entries.size > 1) doseList(c, id, entries, width, height)
                    else card(c, entries, date, width, height)
            }
            fun publish(views: RemoteViews) {
                manager.updateAppWidget(id, views)
                if (entries.size > 1 && useService(entries.size)) manager.notifyAppWidgetViewDataChanged(id, R.id.doses)
            }
            if (Build.VERSION.SDK_INT >= 31) {
                val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                if (!sizes.isNullOrEmpty() && sizes.size <= 16) {
                    publish(RemoteViews(sizes.associateWith { view(it.width.toInt(), it.height.toInt()) }))
                    return
                }
            }
            val portrait = view(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))
            val landscape = view(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT))
            publish(RemoteViews(landscape, portrait))
        }

        private fun card(c: Context, entries: List<Entry>, date: LocalDate, w: Int, h: Int): RemoteViews {
            val pending = entries.filter { it.taken == null }
            val first = pending.firstOrNull()
            val scale = c.resources.configuration.fontScale.coerceAtLeast(1f)
            val strip = h < 65 + 44 * scale
            val narrow = w < 178 * scale
            val views = RemoteViews(c.packageName, if (strip) R.layout.widget_strip else R.layout.widget)
            val label = when {
                first != null -> c.getString(R.string.widget_due, first.due, pending.size)
                entries.isEmpty() -> c.getString(R.string.empty_today)
                else -> c.getString(R.string.all_taken)
            }
            val day = c.displayDate(date, "MMMdEEE")
            views.setTextViewText(R.id.done, c.getString(R.string.taken))
            val recent = entries.maxByOrNull { it.taken.orEmpty() }
            val detail = first?.plan?.label ?: recent?.let { "${it.taken}  ${it.plan.name}" } ?: c.getString(R.string.view_plans)
            views.setTextViewText(R.id.state, if (w >= 242 * scale && !strip) "$day  ·  $label" else label)
            views.setTextViewText(R.id.medicine, detail)
            views.setOnClickPendingIntent(R.id.root, c.openApp())
            val showDone = first != null && (!strip || w >= 202 * scale)
            views.setViewVisibility(R.id.done, if (showDone) View.VISIBLE else View.GONE)
            if (showDone && first != null) {
                views.setOnClickPendingIntent(R.id.done, c.command("done", first.key))
                views.setContentDescription(R.id.done, c.getString(R.string.record_dose, first.plan.name, first.slot.time))
            }
            if (strip) return views
            views.setViewVisibility(R.id.actions, if (first == null) View.GONE else View.VISIBLE)
            if (first != null) {
                views.setTextViewText(R.id.later, if (narrow) c.getString(R.string.later) else c.getString(R.string.snooze))
                val intent = Intent(c, MainActivity::class.java)
                    .setData(Uri.parse("yaoji://snooze/${first.key}")).putExtra("snooze", first.key)
                views.setOnClickPendingIntent(R.id.later, PendingIntent.getActivity(c, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            return views
        }
    }
}
