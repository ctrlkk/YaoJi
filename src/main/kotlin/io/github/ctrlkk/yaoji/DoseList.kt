package io.github.ctrlkk.yaoji

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.util.UUID

// Large schedules are loaded on demand to keep the widget binder payload small.
internal fun useService(count: Int) = Build.VERSION.SDK_INT < 31 || count > 40

internal fun doseList(c: Context, id: Int, entries: List<Entry>, w: Int, h: Int): RemoteViews {
    val scale = c.resources.configuration.fontScale.coerceAtLeast(1f)
    val mode = when {
        w >= 224 * scale -> "wide"
        h >= 124 * scale -> "stack"
        w >= 165 * scale -> "short"
        else -> "mini"
    }
    val header = h >= 131 * scale
    val remaining = entries.count { it.taken == null }
    val status = if (remaining == 0) c.getString(R.string.all_taken) else c.getString(R.string.remaining, remaining)
    val views = RemoteViews(c.packageName, R.layout.widget_list)
    views.setViewVisibility(R.id.state, if (header) View.VISIBLE else View.GONE)
    val title = if (remaining == 0) status else c.getString(R.string.today_remaining, status)
    views.setTextViewText(R.id.state, if (w >= 200 * scale) c.getString(R.string.scroll_hint, title) else "$status  ↕")
    views.setOnClickPendingIntent(R.id.state, c.openApp())
    val template = Intent(c, WidgetAction::class.java).setData(Uri.parse("yaoji://list/$id"))
    val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
    views.setPendingIntentTemplate(R.id.doses, PendingIntent.getActivity(c, id, template,
        PendingIntent.FLAG_UPDATE_CURRENT or mutable))
    if (Build.VERSION.SDK_INT >= 31 && !useService(entries.size)) {
        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        entries.forEachIndexed { index, entry ->
            items.addItem(entry.rowId(), doseRow(c, entries, index, mode))
        }
        views.setRemoteAdapter(R.id.doses, items.build())
    } else {
        val service = Intent(c, DoseService::class.java).setData(Uri.parse("yaoji://rows/$id/$mode"))
        views.setRemoteAdapter(R.id.doses, service)
    }
    return views
}

private fun Entry.rowId() = UUID.fromString(slot.key).mostSignificantBits

private fun doseRow(c: Context, entries: List<Entry>, index: Int, mode: String): RemoteViews {
    val item = entries[index]
    val pending = item.taken == null
    val compact = mode == "short" || mode == "mini"
    val views = RemoteViews(c.packageName, R.layout.dose_row)
    val details = listOf(item.plan.dose, item.plan.note).filter(String::isNotBlank).joinToString(" · ")
    val state = when {
        item.taken != null -> c.getString(R.string.row_taken, item.slot.time, item.taken)
        item.later != null -> "${item.slot.time} → ${item.due}"
        else -> c.getString(R.string.row_due, item.due)
    }
    val position = if (mode == "wide" || (item.taken == null && item.later == null))
        "  ${index + 1}/${entries.size}" else ""
    views.setTextViewText(R.id.time, state + position)
    views.setContentDescription(R.id.details, c.getString(R.string.view_details, item.plan.label, item.caption(c)))
    // The launcher may use a different language from the app.
    for (id in listOf(R.id.side_done, R.id.done)) views.setTextViewText(id, c.getString(R.string.taken))
    for (id in listOf(R.id.side_later, R.id.later)) views.setTextViewText(id, c.getString(R.string.later))
    views.setTextViewText(R.id.medicine, if (compact) item.plan.label else item.plan.name)
    views.setTextViewText(R.id.note, details)
    fun show(id: Int, visible: Boolean) = views.setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)
    show(R.id.note, details.isNotEmpty() && !compact)
    show(R.id.actions, pending && mode == "stack")
    show(R.id.side_later, pending && mode == "wide")
    show(R.id.side_done, pending && (mode == "wide" || mode == "short"))
    fun bind(id: Int, action: String) {
        val fill = Intent().putExtra("entry", item.key).putExtra("operation", action)
        views.setOnClickFillInIntent(id, fill)
    }
    bind(R.id.details, "open")
    bind(R.id.dose_row, "open")
    if (pending) {
        bind(R.id.done, "done")
        bind(R.id.side_done, "done")
        bind(R.id.later, "later")
        bind(R.id.side_later, "later")
    }
    return views
}

class DoseService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val mode = intent.data?.lastPathSegment ?: "mini"
        return object : RemoteViewsFactory {
            private var entries: List<Entry> = emptyList()
            override fun onCreate() = onDataSetChanged()
            override fun onDataSetChanged() { entries = Plans(applicationContext).entries() }
            override fun onDestroy() { entries = emptyList() }
            override fun getCount() = entries.size
            override fun getViewAt(position: Int) = if (position in entries.indices)
                doseRow(applicationContext, entries, position, mode) else null
            override fun getLoadingView(): RemoteViews? = null
            override fun getViewTypeCount() = 1
            override fun getItemId(position: Int) = entries.getOrNull(position)?.rowId() ?: -1L
            override fun hasStableIds() = true
        }
    }
}

// A single template serves every row. Route by date/slot, never by scroll position.
class WidgetAction : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val key = intent.getStringExtra("entry")
        val action = intent.getStringExtra("operation")
        if (key != null && state == null) {
            when (action) {
                "done" -> record(key, "done")
                "later", "open" -> startActivity(Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(if (action == "later") "snooze" else "focusEntry", key)
                })
            }
        }
        finish()
    }
}
