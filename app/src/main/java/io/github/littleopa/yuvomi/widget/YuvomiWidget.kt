package io.github.littleopa.yuvomi.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import io.github.littleopa.yuvomi.CrashLog
import io.github.littleopa.yuvomi.MainActivity
import io.github.littleopa.yuvomi.Notifier
import io.github.littleopa.yuvomi.Prefs
import io.github.littleopa.yuvomi.R
import java.text.DateFormat
import java.util.Date

class EventsWidget : YuvomiWidget(Kind.EVENTS)
class TasksWidget : YuvomiWidget(Kind.TASKS)
class ShoppingWidget : YuvomiWidget(Kind.SHOPPING)
class MealsWidget : YuvomiWidget(Kind.MEALS)
class BirthdaysWidget : YuvomiWidget(Kind.BIRTHDAYS)
class RemindersWidget : YuvomiWidget(Kind.REMINDERS)
class AgendaWidget : YuvomiWidget(Kind.AGENDA)
class TodayWidget : YuvomiWidget(Kind.TODAY)
class WeekWidget : YuvomiWidget(Kind.WEEK)
class MonthWidget : YuvomiWidget(Kind.MONTH)

/**
 * Base for all Yuvomi widgets. Updates are pull-only and rare (hourly,
 * when the app is left, after a push message, or on the refresh button),
 * so the widgets cost next to no battery or data.
 */
abstract class YuvomiWidget(val kind: Kind) : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { render(ctx, mgr, it) }
        refresh(ctx, ids)
        Midnight.schedule(ctx)
    }

    override fun onDeleted(ctx: Context, ids: IntArray) {
        val store = Store(ctx)
        ids.forEach { store.forget(it) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        when (intent.action) {
            ACTION_REFRESH -> if (id != AppWidgetManager.INVALID_APPWIDGET_ID) refresh(ctx, intArrayOf(id))
            ACTION_CHECK -> if (id != AppWidgetManager.INVALID_APPWIDGET_ID) check(ctx, id, intent.getLongExtra(EXTRA_ROW, -1))
            ACTION_NAV -> if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                val store = Store(ctx)
                val delta = intent.getIntExtra(EXTRA_DELTA, 0)
                store.setOffset(id, if (delta == 0) 0 else store.offset(id) + delta)
                store.saveRows(id, Cal.rows(ctx, kind, store, id))
                val mgr = AppWidgetManager.getInstance(ctx)
                render(ctx, mgr, id)
                mgr.notifyAppWidgetViewDataChanged(id, R.id.list)
                refresh(ctx, intArrayOf(id))
            }
            ACTION_SELECT -> if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                // month/week: show the tapped day's events (from cache, no network)
                val store = Store(ctx)
                store.select(id, intent.getStringExtra(EXTRA_DAY))
                store.saveRows(id, Cal.rows(ctx, kind, store, id))
                val mgr = AppWidgetManager.getInstance(ctx)
                render(ctx, mgr, id)
                mgr.notifyAppWidgetViewDataChanged(id, R.id.list)
            }
            else -> super.onReceive(ctx, intent)
        }
    }

    /** Loads fresh lines for [ids] in the background (cookies are read here, on the main thread). */
    private fun refresh(ctx: Context, ids: IntArray) {
        val app = ctx.applicationContext
        val server = Prefs(app).server
        val api = Api.fromCookies(server)
        val store = Store(app)
        val mgr = AppWidgetManager.getInstance(app)
        if (api == null) {
            ids.forEach {
                store.saveRows(it, emptyList())
                store.setState(it, if (server == null) State.NO_SERVER else State.SIGNED_OUT)
                render(app, mgr, it)
                mgr.notifyAppWidgetViewDataChanged(it, R.id.list)
            }
            return
        }
        ids.forEach { store.setLoading(it, true); render(app, mgr, it) }
        // a job may run for minutes; a broadcast is cut off after about 10 s,
        // too short for a month of events from a slow server
        if (WidgetJob.schedule(app, javaClass.name, ids)) return
        val done = goAsync()
        Thread {
            try { work(app, api, ids) } finally { done.finish() }
        }.start()
    }

    /** Loads and redraws [ids]. Runs off the main thread (in [WidgetJob] or a broadcast thread). */
    fun work(app: Context, api: Api?, ids: IntArray) {
        val store = Store(app)
        val mgr = AppWidgetManager.getInstance(app)
        ids.forEach { id ->
            try {
                if (api == null) throw NotSignedIn()
                val rows = try {
                    load(app, api, store, id)
                } catch (e: java.io.IOException) {
                    if (e is NotSignedIn) throw e
                    // a process just started from a broadcast may get the network a moment later
                    Thread.sleep(1500)
                    load(app, api, store, id)
                }
                store.saveRows(id, rows)
                store.setState(id, State.OK)
                store.setError(id, null)
            } catch (_: NotSignedIn) {
                store.saveRows(id, emptyList())
                store.setState(id, State.SIGNED_OUT)
            } catch (e: Throwable) {
                android.util.Log.w("YuvomiWidget", "${kind.name} refresh failed", e)
                // not a network problem: a bug, keep the report for the app to show
                if (e !is java.io.IOException) CrashLog.save(app, e, "${kind.name} widget load")
                store.setState(id, State.OFFLINE)
                store.setError(id, e.javaClass.simpleName)
            }
            store.setLoading(id, false)
            render(app, mgr, id)
            try { mgr.notifyAppWidgetViewDataChanged(id, R.id.list) } catch (_: Throwable) {}
        }
    }

    private fun load(ctx: Context, api: Api, store: Store, id: Int): List<Row> {
        if (kind.isCalendar) {
            val extra = if (kind == Kind.WEEK || kind == Kind.MONTH) store.listDays(id) - 1 else 0
            store.saveEvents(id, Cal.fetch(api, kind, store.offset(id), extra))
            return Cal.rows(ctx, kind, store, id)
        }
        if (kind != Kind.SHOPPING) return kind.load(ctx, api, 0)
        // keep the chosen list; fall back to the first one if it was deleted
        val lists = Kind.lists(api)
        val chosen = lists.firstOrNull { it.optLong("id") == store.listId(id) } ?: lists.firstOrNull()
            ?: return emptyList()
        store.setList(id, chosen.optLong("id"), chosen.optString("name"))
        return kind.load(ctx, api, chosen.optLong("id"))
    }

    /** Ticks a line off: it disappears at once, then the server is told and the list reloaded. */
    private fun check(ctx: Context, id: Int, rowId: Long) {
        if (rowId < 0) return
        val app = ctx.applicationContext
        val store = Store(app)
        val mgr = AppWidgetManager.getInstance(app)
        val api = Api.fromCookies(Prefs(app).server) ?: return refresh(ctx, intArrayOf(id))
        store.removeRow(id, rowId)
        mgr.notifyAppWidgetViewDataChanged(id, R.id.list)
        val done = goAsync()
        Thread {
            try {
                kind.check(api, rowId)
                store.saveRows(id, load(app, api, store, id))
                store.setState(id, State.OK)
            } catch (e: Exception) {
                if (e is NotSignedIn) store.setState(id, State.SIGNED_OUT)
                val msg = if (e is NotSignedIn) R.string.w_signed_out else R.string.w_check_failed
                Handler(Looper.getMainLooper()).post { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
                try { store.saveRows(id, load(app, api, store, id)) } catch (_: Exception) {}
            } finally {
                render(app, mgr, id)
                mgr.notifyAppWidgetViewDataChanged(id, R.id.list)
                done.finish()
            }
        }.start()
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: android.os.Bundle) {
        if (kind == Kind.WEEK) render(ctx, mgr, id) // the grid bitmap follows the size
    }

    /** Draws the widget; a bug here must not take the app down, it is reported instead. */
    private fun render(ctx: Context, mgr: AppWidgetManager, id: Int) {
        try {
            draw(ctx, mgr, id)
        } catch (e: Throwable) {
            android.util.Log.e("YuvomiWidget", "${kind.name} render failed", e)
            try { CrashLog.save(ctx, e, "${kind.name} widget render") } catch (_: Throwable) {}
            try {
                val v = RemoteViews(ctx.packageName, R.layout.widget)
                v.setTextViewText(R.id.title, ctx.getString(kind.title))
                v.setTextViewText(R.id.status, e.javaClass.simpleName)
                v.setOnClickPendingIntent(R.id.refresh, broadcast(ctx, id, ACTION_REFRESH, "refresh"))
                v.setOnClickPendingIntent(R.id.title, openApp(ctx, id, "/"))
                mgr.updateAppWidget(id, v)
            } catch (_: Throwable) {}
        }
    }

    private fun draw(ctx: Context, mgr: AppWidgetManager, id: Int) {
        val store = Store(ctx)
        val state = store.state(id)
        if (kind == Kind.WEEK) return renderWeek(ctx, mgr, id, store, state)
        val v = RemoteViews(ctx.packageName, when (kind) {
            Kind.TODAY -> R.layout.widget_today
            Kind.MONTH -> R.layout.widget_month
            else -> R.layout.widget
        })

        if (kind == Kind.TODAY) {
            val now = Date()
            val loc = java.util.Locale.getDefault()
            v.setTextViewText(R.id.t_weekday, java.text.SimpleDateFormat("EEEE", loc).format(now))
            v.setTextViewText(R.id.t_day, java.text.SimpleDateFormat("d", loc).format(now))
            v.setTextViewText(R.id.t_month, java.text.SimpleDateFormat("LLLL", loc).format(now))
            v.setOnClickPendingIntent(R.id.t_date, openApp(ctx, id, "/calendar"))
        } else {
            renderHeader(ctx, v, store, id, state)
        }
        if (kind == Kind.MONTH) renderMonth(ctx, v, store, id)

        bindList(ctx, v, id, state)

        mgr.updateAppWidget(id, v)
    }

    /** The scrolling list part: adapter, empty text and the click template. */
    private fun bindList(ctx: Context, v: RemoteViews, id: Int, state: State) {
        v.setTextViewText(R.id.empty, ctx.getString(when (state) {
            State.OK -> kind.empty
            State.NO_SERVER -> R.string.w_no_server
            State.SIGNED_OUT -> R.string.w_signed_out
            State.OFFLINE -> R.string.w_offline
        }))
        v.setOnClickPendingIntent(R.id.empty, openApp(ctx, id, kind.path))

        val svc = Intent(ctx, WidgetService::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(EXTRA_KIND, kind.name)
        svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME)) // one adapter per widget
        @Suppress("DEPRECATION")
        v.setRemoteAdapter(R.id.list, svc)
        v.setEmptyView(R.id.list, R.id.empty)

        val template = Intent(ctx, WidgetActionActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(EXTRA_PROVIDER, javaClass.name)
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(
            ctx, id, template, PendingIntent.FLAG_UPDATE_CURRENT or mutable))
    }

    /** Title, refresh, offline note and (week/month) paging arrows. */
    private fun renderHeader(ctx: Context, v: RemoteViews, store: Store, id: Int, state: State) {
        val offset = store.offset(id)
        val title = when (kind) {
            Kind.SHOPPING -> store.listName(id) ?: ctx.getString(kind.title)
            Kind.WEEK -> Cal.weekTitle(ctx, offset)
            Kind.MONTH -> Cal.monthTitle(offset)
            else -> ctx.getString(kind.title)
        }
        v.setTextViewText(R.id.title, title)
        // paged views: tapping the title jumps back to today, else it opens the app
        v.setOnClickPendingIntent(R.id.title,
            if (kind.isPaged && offset != 0) broadcast(ctx, id, ACTION_NAV, "nav0") { putExtra(EXTRA_DELTA, 0) }
            else openApp(ctx, id, kind.path))
        v.setOnClickPendingIntent(R.id.refresh, broadcast(ctx, id, ACTION_REFRESH, "refresh"))
        if (kind.isPaged) {
            v.setViewVisibility(R.id.prev, View.VISIBLE)
            v.setViewVisibility(R.id.next, View.VISIBLE)
            v.setOnClickPendingIntent(R.id.prev, broadcast(ctx, id, ACTION_NAV, "prev") { putExtra(EXTRA_DELTA, -1) })
            v.setOnClickPendingIntent(R.id.next, broadcast(ctx, id, ACTION_NAV, "next") { putExtra(EXTRA_DELTA, 1) })
        }

        val st = statusText(ctx, store, id, state)
        v.setTextViewText(R.id.status, st)
        v.setViewVisibility(R.id.status, if (st.isEmpty()) View.GONE else View.VISIBLE)
    }

    /** "Lädt …", "Nicht angemeldet", "Offline · 00:31 (SocketTimeoutException)" or nothing. */
    private fun statusText(ctx: Context, store: Store, id: Int, state: State): String {
        val since = store.loadingSince(id)
        if (since > 0) {
            return if (System.currentTimeMillis() - since < LOAD_LIMIT_MS) ctx.getString(R.string.w_loading)
            else ctx.getString(R.string.w_load_stuck)
        }
        val time = store.time(id)
        return when (state) {
            State.SIGNED_OUT -> ctx.getString(R.string.w_status_signed_out)
            State.OFFLINE -> (if (time > 0) ctx.getString(R.string.w_offline_since,
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time))) else ctx.getString(R.string.w_offline)) +
                (store.error(id)?.let { " ($it)" } ?: "")
            else -> ""
        }
    }

    /** Month grid: day numbers with up to three coloured dots; tap selects the day. */
    private fun renderMonth(appCtx: Context, v: RemoteViews, store: Store, id: Int) {
        val ctx = Look.ctx(appCtx, store, id)
        Look.apply(ctx, v, store, id, intArrayOf(), intArrayOf(R.id.status, R.id.empty, *WEEKDAY_IDS),
            intArrayOf(R.id.prev, R.id.next, R.id.refresh, R.id.settings, R.id.add))
        val offset = store.offset(id)
        val (first, n) = Cal.range(Kind.MONTH, offset)
        val month = Cal.monthFirst(offset).get(java.util.Calendar.MONTH)
        val events = Cal.visible(store, id)
        val selected = Cal.selectedDay(store, id, kind)
        val days = Cal.days(first, n)
        WEEKDAY_IDS.forEachIndexed { i, wid -> v.setTextViewText(wid, Fmt.weekdayShort(days[i].time)) }
        v.setOnClickPendingIntent(R.id.settings, settings(appCtx, id))
        v.setOnClickPendingIntent(R.id.add, addEvent(appCtx, id, selected))
        v.setViewVisibility(R.id.list_box, if (store.listDays(id) > 0) View.VISIBLE else View.GONE)
        val brand = ctx.getColor(R.color.brand)
        days.forEachIndexed { i, c ->
            val d = Cal.day(c)
            val inMonth = c.get(java.util.Calendar.MONTH) == month
            val isToday = Fmt.daysFromToday(c.time) == 0
            val num = c.get(java.util.Calendar.DAY_OF_MONTH).toString()
            val dots = Cal.onDay(events, d).take(3)
            val text = android.text.SpannableStringBuilder(num).append("\n")
            if (dots.isEmpty()) text.append(" ")
            dots.forEach { e ->
                val st = text.length
                text.append("•")
                val dot = if (isToday) ctx.getColor(R.color.w_on_brand) else e.color ?: brand
                text.setSpan(android.text.style.ForegroundColorSpan(dot), st, st + 1, 0)
            }
            text.setSpan(android.text.style.RelativeSizeSpan(1.4f), num.length, text.length, 0)
            val cell = CELL_IDS[i]
            v.setTextViewText(cell, text)
            v.setTextColor(cell, when {
                isToday -> ctx.getColor(R.color.w_on_brand)
                inMonth -> ctx.getColor(R.color.w_text)
                else -> ctx.getColor(R.color.w_faint)
            })
            v.setInt(cell, "setBackgroundResource", when {
                isToday -> R.drawable.w_cell_today
                d == selected -> R.drawable.w_cell_selected
                else -> 0
            })
            v.setOnClickPendingIntent(cell, broadcast(appCtx, id, ACTION_SELECT, "day$i") { putExtra(EXTRA_DAY, d) })
        }
        // a sixth week only when the month needs it
        val lastRowUsed = days.drop(35).any { it.get(java.util.Calendar.MONTH) == month }
        v.setViewVisibility(R.id.week5, if (lastRowUsed) View.VISIBLE else View.GONE)
    }

    /** Week as a time grid (bitmap) with a tap target per day. */
    private fun renderWeek(ctx: Context, mgr: AppWidgetManager, id: Int, store: Store, state: State) {
        val v = RemoteViews(ctx.packageName, R.layout.widget_week)
        val tc = Look.ctx(ctx, store, id)
        Look.apply(tc, v, store, id, intArrayOf(R.id.title), intArrayOf(R.id.status, R.id.empty),
            intArrayOf(R.id.prev, R.id.next, R.id.refresh, R.id.settings, R.id.add))
        val showList = store.listDays(id) > 0
        v.setViewVisibility(R.id.list_box, if (showList) View.VISIBLE else View.GONE)
        val offset = store.offset(id)
        val days = store.weekDays(id)

        v.setTextViewText(R.id.title, Cal.weekMonth(offset))
        val st = statusText(ctx, store, id, state)
        v.setTextViewText(R.id.status, Cal.weekTitle(ctx, offset) + if (st.isEmpty()) "" else " · $st")
        v.setOnClickPendingIntent(R.id.title_box,
            if (offset != 0) broadcast(ctx, id, ACTION_NAV, "nav0") { putExtra(EXTRA_DELTA, 0) }
            else openApp(ctx, id, "/calendar"))
        v.setOnClickPendingIntent(R.id.refresh, broadcast(ctx, id, ACTION_REFRESH, "refresh"))
        v.setOnClickPendingIntent(R.id.prev, broadcast(ctx, id, ACTION_NAV, "prev") { putExtra(EXTRA_DELTA, -1) })
        v.setOnClickPendingIntent(R.id.next, broadcast(ctx, id, ACTION_NAV, "next") { putExtra(EXTRA_DELTA, 1) })
        v.setOnClickPendingIntent(R.id.settings, settings(ctx, id))
        v.setOnClickPendingIntent(R.id.add, addEvent(ctx, id, Cal.selectedDay(store, id, kind)))

        bindList(ctx, v, id, state)

        // bitmap size from the widget's current size (portrait: min width × max height)
        val opts = mgr.getAppWidgetOptions(id)
        val land = ctx.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        var wDp = opts.getInt(if (land) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        var hDp = opts.getInt(if (land) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        if (wDp <= 0) wDp = 320
        if (hDp <= 0) hDp = 380
        val gridWDp = wDp - 16
        // grid and list share the middle 1.6 : 1 (layout weights); without the list the grid takes it all
        val middle = hDp - 16 - 44 - 30
        val gridHDp = if (showList) (middle * 1.6f / 2.6f).toInt() else middle
        // at most 2x: sharp enough, and the bitmap stays small for the widget host
        val scale = minOf(ctx.resources.displayMetrics.density, 2f)
        val first = Cal.weekFirst(offset, days)
        val bmp = WeekGrid.draw(tc, Cal.visible(store, id), first, days,
            (gridWDp * scale).toInt(), (gridHDp * scale).toInt(), scale, Cal.selectedDay(store, id, kind),
            store.hourFrom(id), store.hourTo(id))
        v.setImageViewBitmap(R.id.grid, bmp)

        Cal.days(first, 7).forEachIndexed { i, c ->
            val col = WEEK_COL_IDS[i]
            if (i < days) {
                v.setViewVisibility(col, View.VISIBLE)
                v.setOnClickPendingIntent(col, broadcast(ctx, id, ACTION_SELECT, "col$i") { putExtra(EXTRA_DAY, Cal.day(c)) })
            } else {
                v.setViewVisibility(col, View.GONE)
            }
        }
        mgr.updateAppWidget(id, v)
    }

    /** Settings of a calendar widget (calendars, look, list, hours). */
    private fun settings(ctx: Context, id: Int): PendingIntent = PendingIntent.getActivity(ctx, id,
        Intent(ctx, CalConfigActivity::class.java)
            .setData(Uri.parse("yuvomi-widget://$id/settings"))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** The quick "new event" dialog, preset to [day] (null = today). */
    private fun addEvent(ctx: Context, id: Int, day: String?): PendingIntent = PendingIntent.getActivity(ctx, id,
        Intent(ctx, AddEventActivity::class.java)
            .setData(Uri.parse("yuvomi-widget://$id/add"))
            .putExtra(EXTRA_DAY, day)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun broadcast(ctx: Context, id: Int, action: String, tag: String, extra: Intent.() -> Unit = {}): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, id,
            Intent(ctx, javaClass).setAction(action)
                .setData(Uri.parse("yuvomi-widget://$id/$tag")) // keeps the PendingIntents apart
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .apply(extra),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        /** After this long a load counts as cut off by the system. */
        const val LOAD_LIMIT_MS = 120_000L
        const val ACTION_REFRESH = "io.github.littleopa.yuvomi.widget.REFRESH"
        const val ACTION_CHECK = "io.github.littleopa.yuvomi.widget.CHECK"
        const val EXTRA_ROW = "row"
        const val EXTRA_KIND = "kind"
        const val EXTRA_PROVIDER = "provider"
        const val EXTRA_OP = "op"
        const val ACTION_NAV = "io.github.littleopa.yuvomi.widget.NAV"
        const val ACTION_SELECT = "io.github.littleopa.yuvomi.widget.SELECT"
        const val EXTRA_DELTA = "delta"
        const val EXTRA_DAY = "day"

        private val PROVIDERS = listOf(
            EventsWidget::class.java, TasksWidget::class.java, ShoppingWidget::class.java,
            MealsWidget::class.java, BirthdaysWidget::class.java, RemindersWidget::class.java,
            AgendaWidget::class.java, TodayWidget::class.java, WeekWidget::class.java, MonthWidget::class.java,
        )

        fun openApp(ctx: Context, id: Int, path: String, tag: String = "open"): PendingIntent = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java).setAction(Notifier.ACTION_OPEN)
                .setData(Uri.parse("yuvomi-widget://$id/$tag"))
                .putExtra(Notifier.EXTRA_URL, path)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Reloads every placed widget (cheap: a few small JSON requests). */
        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            PROVIDERS.forEach { cls ->
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, cls))
                if (ids.isNotEmpty()) {
                    ctx.sendBroadcast(Intent(ctx, cls).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids))
                }
            }
        }

        /** Server changed or reset: forget all cached lines, then reload. */
        fun reset(ctx: Context) {
            Store(ctx).clear()
            refreshAll(ctx)
        }
    }
}
