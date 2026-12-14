package io.github.littleopa.yuvomi.widget

import android.content.Context
import android.text.format.DateFormat
import io.github.littleopa.yuvomi.R
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** One calendar event, reduced to what the calendar widgets draw. */
data class CalEvent(
    val id: Long,
    val title: String,
    val startDay: String,   // yyyy-MM-dd, local
    val endDay: String,     // yyyy-MM-dd, inclusive (Yuvomi stores all-day ends inclusive)
    val start: Date?,       // null for all-day
    val color: Int?,
    val end: Date? = null,  // timed events only
    val location: String?,
)

/** Ranges, day buckets and lines for the calendar widgets (agenda, today, week, month). */
object Cal {

    fun parse(a: JSONArray): List<CalEvent> = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { e ->
        val sRaw = e.optString("start_datetime").ifBlank { return@mapNotNull null }
        val eRaw = if (e.isNull("end_datetime")) null else e.optString("end_datetime").ifBlank { null }
        val allDay = e.optInt("all_day") == 1 || !Fmt.hasTime(sRaw)
        val start = if (allDay) null else Fmt.parse(sRaw)
        val startDay = if (allDay) sRaw.take(10) else start?.let { Fmt.isoDay(it) } ?: sRaw.take(10)
        var endDay = when {
            eRaw == null -> startDay
            allDay -> eRaw.take(10)
            else -> Fmt.parse(eRaw)?.let { end ->
                // a timed event ending exactly at midnight does not touch the next day
                val c = Calendar.getInstance().apply { time = end }
                if (c.get(Calendar.HOUR_OF_DAY) == 0 && c.get(Calendar.MINUTE) == 0) c.add(Calendar.MINUTE, -1)
                Fmt.isoDay(c.time)
            } ?: startDay
        }
        if (endDay < startDay) endDay = startDay
        fun str(k: String) = if (e.isNull(k)) null else e.optString(k).ifBlank { null }
        CalEvent(
            id = e.optLong("id"),
            title = e.optString("title"),
            startDay = startDay,
            endDay = endDay,
            start = start,
            color = Fmt.color(str("color") ?: str("cal_color") ?: str("local_calendar_color") ?: str("source_calendar_color")),
            location = str("location"),
            end = if (allDay) null else Fmt.parse(eRaw),
        )
    }

    /** Events touching [day], all-day first, then by start time. */
    fun onDay(events: List<CalEvent>, day: String): List<CalEvent> =
        events.filter { it.startDay <= day && day <= it.endDay }
            .sortedWith(compareBy<CalEvent> { it.start != null && it.startDay == day }
                // always Long: "?: 0" would be a Long and "else 0" an Int, and
                // comparing the two crashes (all-day event next to a multi-day one)
                .thenBy { e -> val t: Long = if (e.startDay == day) e.start?.time ?: 0L else 0L; t }
                .thenBy { it.title.lowercase() })

    fun day(c: Calendar): String = Fmt.isoDay(c.time)

    fun parseDay(s: String): Calendar? = Fmt.parse(s)?.let { d -> Calendar.getInstance().apply { time = d } }

    fun weekStart(c: Calendar): Calendar = (c.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 12)
        while (get(Calendar.DAY_OF_WEEK) != firstDayOfWeek) add(Calendar.DAY_OF_MONTH, -1)
    }

    fun monthFirst(offset: Int): Calendar = Fmt.startOfToday().apply {
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.DAY_OF_MONTH, 1)
        add(Calendar.MONTH, offset)
    }

    /** First day and number of days a widget loads. */
    fun range(kind: Kind, offset: Int): Pair<Calendar, Int> {
        val today = Fmt.startOfToday().apply { set(Calendar.HOUR_OF_DAY, 12) }
        return when (kind) {
            Kind.TODAY -> today to 1
            Kind.WEEK -> weekStart(today).apply { add(Calendar.DAY_OF_MONTH, 7 * offset) } to 7
            Kind.MONTH -> weekStart(monthFirst(offset)) to 42
            else -> today to 30 // AGENDA
        }
    }

    fun days(first: Calendar, n: Int): List<Calendar> =
        (0 until n).map { i -> (first.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) } }

    fun fetch(api: Api, kind: Kind, offset: Int): JSONArray {
        val (first, n) = range(kind, offset)
        val last = (first.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, n - 1) }
        val full = api.data("/calendar?from=${day(first)}&to=${day(last)}")
        // keep only what the widgets draw (the cache stays small)
        val keys = listOf("id", "title", "start_datetime", "end_datetime", "all_day", "location",
            "color", "cal_color", "local_calendar_color", "source_calendar_color")
        return JSONArray().apply {
            for (i in 0 until full.length()) {
                val e = full.optJSONObject(i) ?: continue
                put(org.json.JSONObject().apply { keys.forEach { k -> if (e.has(k)) put(k, e.get(k)) } })
            }
        }
    }

    /** "10:00", "ganztägig" or "…" for a multi-day event that began earlier. */
    private fun lead(ctx: Context, e: CalEvent, day: String): String = when {
        e.startDay < day -> "…"
        e.start == null -> ctx.getString(R.string.w_all_day)
        else -> Fmt.time(ctx, e.start)
    }

    fun eventRow(ctx: Context, e: CalEvent, day: String, rowId: Long) = Row(
        id = rowId, title = e.title, sub = e.location ?: "", color = e.color ?: ctx.getColor(R.color.brand),
        url = "/calendar?open=${e.id}.$day", lead = lead(ctx, e, day),
    )

    /** "Heute · So., 13.12." / "Di., 15.12." */
    fun dayHeader(ctx: Context, c: Calendar): String {
        val full = Fmt.shortDate(c.time)
        return when (Fmt.daysFromToday(c.time)) {
            0 -> ctx.getString(R.string.w_today) + " · " + full
            1 -> ctx.getString(R.string.w_tomorrow) + " · " + full
            else -> full
        }
    }

    fun weekTitle(ctx: Context, offset: Int): String {
        val (first, _) = range(Kind.WEEK, offset)
        val mid = (first.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 3) }
        val wk = (mid.clone() as Calendar).apply { firstDayOfWeek = Calendar.MONDAY; minimalDaysInFirstWeek = 4 }
            .get(Calendar.WEEK_OF_YEAR)
        return ctx.getString(R.string.w_week_title, wk)
    }

    /** First shown day: locale week start, or Monday for the work week. */
    fun weekFirst(offset: Int, days: Int): Calendar {
        val (first, _) = range(Kind.WEEK, offset)
        if (days == 5) while (first.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) first.add(Calendar.DAY_OF_MONTH, 1)
        return first
    }

    /** "Dezember 2026" for the month most of the week lies in. */
    fun weekMonth(offset: Int): String {
        val (first, _) = range(Kind.WEEK, offset)
        val mid = (first.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 3) }
        val loc = Locale.getDefault()
        return SimpleDateFormat(DateFormat.getBestDateTimePattern(loc, "LLLLyyyy"), loc).format(mid.time)
    }

    fun monthTitle(offset: Int): String {
        val loc = Locale.getDefault()
        return SimpleDateFormat(DateFormat.getBestDateTimePattern(loc, "LLLLyyyy"), loc).format(monthFirst(offset).time)
    }

    /** Selected day of a month widget: the stored one, else today (if shown), else the 1st. */
    fun selectedDay(store: Store, id: Int, kind: Kind): String {
        val offset = store.offset(id)
        store.selected(id)?.let { return it }
        val today = day(Fmt.startOfToday())
        if (kind == Kind.WEEK) {
            // today if it is shown, else the first shown day
            val shown = days(weekFirst(offset, store.weekDays(id)), store.weekDays(id)).map { day(it) }
            return if (today in shown) today else shown.first()
        }
        return if (offset == 0) today else day(monthFirst(offset))
    }

    /** The list lines of a calendar widget, from the cached events. */
    fun rows(ctx: Context, kind: Kind, store: Store, id: Int): List<Row> {
        // nothing loaded because signed out / offline: keep the list empty so its
        // empty text ("Bitte in der App anmelden" …) stays visible
        if (store.state(id) != State.OK && store.events(id).length() == 0) return emptyList()
        val events = parse(store.events(id))
        val offset = store.offset(id)
        val (first, n) = range(kind, offset)
        val out = mutableListOf<Row>()
        var rid = 0L
        when (kind) {
            Kind.TODAY -> {
                // narrow widget: the time goes under the title instead of into a column
                val d = day(first)
                onDay(events, d).forEach { e ->
                    val r = eventRow(ctx, e, d, rid++)
                    out += r.copy(lead = "", color = null,
                        sub = listOf(r.lead, r.sub).filter { it.isNotBlank() }.joinToString(" · "))
                }
            }
            Kind.WEEK, Kind.MONTH -> { // the picked day under the grid
                val d = selectedDay(store, id, kind)
                val c = parseDay(d) ?: first
                out += Row(id = rid++, title = dayHeader(ctx, c), url = "/calendar?date=$d", type = Row.HEADER)
                val list = onDay(events, d)
                if (list.isEmpty()) out += Row(id = rid++, title = ctx.getString(R.string.w_no_events_day), url = "/calendar?date=$d", muted = true)
                list.forEach { out += eventRow(ctx, it, d, rid++) }
            }
            else -> { // AGENDA: day headings, today always shown
                days(first, n).forEach { c ->
                    val d = day(c)
                    val list = onDay(events, d)
                    val isToday = Fmt.daysFromToday(c.time) == 0
                    if (list.isEmpty() && !isToday) return@forEach
                    out += Row(id = rid++, title = dayHeader(ctx, c), url = "/calendar?date=$d", type = Row.HEADER)
                    if (list.isEmpty()) out += Row(id = rid++, title = ctx.getString(R.string.w_no_events_today), url = "/calendar?date=$d", muted = true)
                    list.forEach { out += eventRow(ctx, it, d, rid++) }
                }
                // nothing at all in 30 days: let the empty text speak
                if (out.size == 2 && out[1].muted) out.clear()
            }
        }
        return out
    }
}
