package io.github.littleopa.yuvomi.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import io.github.littleopa.yuvomi.R

/** Feeds a widget's list from the cache ([Store]); never touches the network. */
class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(
        applicationContext,
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID),
    )

    private class Factory(private val ctx: Context, private val id: Int) : RemoteViewsFactory {
        private var rows: List<Row> = emptyList()
        private var anyColor = false
        private var tc: Context = ctx // light/dark as set for this widget

        override fun onCreate() {}
        override fun onDataSetChanged() {
            val store = Store(ctx)
            rows = store.rows(id)
            tc = Look.ctx(ctx, store, id)
            anyColor = rows.any { it.color != null }
        }
        override fun onDestroy() {}
        override fun getCount() = rows.size
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 2
        override fun getItemId(position: Int) = rows.getOrNull(position)?.id ?: position.toLong()
        override fun hasStableIds() = true

        override fun getViewAt(position: Int): RemoteViews = try {
            view(position)
        } catch (e: Throwable) {
            io.github.littleopa.yuvomi.CrashLog.save(ctx, e, "widget list row")
            RemoteViews(ctx.packageName, R.layout.widget_item)
        }

        private fun view(position: Int): RemoteViews {
            val r = rows.getOrNull(position) ?: return RemoteViews(ctx.packageName, R.layout.widget_item)
            val open = Intent().putExtra(YuvomiWidget.EXTRA_OP, "open")
                .putExtra(io.github.littleopa.yuvomi.Notifier.EXTRA_URL, r.url)
            if (r.type == Row.HEADER) {
                return RemoteViews(ctx.packageName, R.layout.widget_header_row).apply {
                    setTextViewText(R.id.hdr_title, r.title)
                    setOnClickFillInIntent(R.id.hdr_title, open)
                }
            }
            val v = RemoteViews(ctx.packageName, R.layout.widget_item)
            v.setTextColor(R.id.item_title, tc.getColor(if (r.muted) R.color.w_sub else R.color.w_text))
            v.setTextColor(R.id.item_lead, tc.getColor(R.color.w_sub))
            v.setTextViewText(R.id.item_lead, r.lead)
            v.setViewVisibility(R.id.item_lead, if (r.lead.isBlank()) View.GONE else View.VISIBLE)
            v.setTextViewText(R.id.item_title, r.title)
            v.setTextViewText(R.id.item_sub, r.sub)
            v.setViewVisibility(R.id.item_sub, if (r.sub.isBlank()) View.GONE else View.VISIBLE)
            v.setTextColor(R.id.item_sub, tc.getColor(if (r.alert) R.color.w_alert else R.color.w_sub))
            if (r.color != null) {
                v.setViewVisibility(R.id.item_dot, View.VISIBLE)
                v.setInt(R.id.item_dot, "setColorFilter", r.color)
            } else {
                // keep lines aligned when some of them have a dot
                v.setViewVisibility(R.id.item_dot, if (anyColor) View.INVISIBLE else View.GONE)
            }
            v.setOnClickFillInIntent(R.id.item_row, open)
            if (r.checkable) {
                v.setViewVisibility(R.id.item_check, View.VISIBLE)
                v.setOnClickFillInIntent(R.id.item_check, Intent()
                    .putExtra(YuvomiWidget.EXTRA_OP, "check").putExtra(YuvomiWidget.EXTRA_ROW, r.id))
            } else {
                v.setViewVisibility(R.id.item_check, View.GONE)
            }
            return v
        }
    }
}
