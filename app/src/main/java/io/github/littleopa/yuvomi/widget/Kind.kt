package io.github.littleopa.yuvomi.widget

import android.content.Context
import io.github.littleopa.yuvomi.R
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Date

/** One line in a widget list. */
data class Row(
    val id: Long,
    val title: String,
    val sub: String = "",
    val color: Int? = null,
    val url: String,
    val checkable: Boolean = false,
    val alert: Boolean = false,
    val lead: String = "",       // time column (calendar) / day number (week)
    val type: Int = ITEM,
    val muted: Boolean = false,  // placeholder line like "no events today"
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("sub", sub)
        .put("color", color ?: JSONObject.NULL).put("url", url)
        .put("check", checkable).put("alert", alert)
        .put("lead", lead).put("type", type).put("muted", muted)

    companion object {
        fun fromJson(o: JSONObject) = Row(
            id = o.optLong("id"),
            title = o.optString("title"),
            sub = o.optString("sub"),
            color = if (o.isNull("color")) null else o.optInt("color"),
            url = o.optString("url", "/"),
            checkable = o.optBoolean("check"),
            alert = o.optBoolean("alert"),
            lead = o.optString("lead"),
            type = o.optInt("type"),
            muted = o.optBoolean("muted"),
        )

        const val ITEM = 0
        const val HEADER = 1
    }
}

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).ifBlank { null }

/** The widget types: what they load, where a tap leads and how a line is ticked off. */
enum class Kind(val title: Int, val empty: Int, val path: String) {
    EVENTS(R.string.w_events, R.string.w_events_empty, "/calendar"),
    TASKS(R.string.w_tasks, R.string.w_tasks_empty, "/tasks"),
    SHOPPING(R.string.w_shopping, R.string.w_shopping_empty, "/shopping"),
    MEALS(R.string.w_meals, R.string.w_meals_empty, "/meals"),
    BIRTHDAYS(R.string.w_birthdays, R.string.w_birthdays_empty, "/birthdays"),
    REMINDERS(R.string.w_reminders, R.string.w_reminders_empty, "/"),
    AGENDA(R.string.w_agenda, R.string.w_agenda_empty, "/calendar"),
    TODAY(R.string.w_today_widget, R.string.w_no_events_today, "/calendar"),
    WEEK(R.string.w_week, R.string.w_no_events_day, "/calendar"),
    MONTH(R.string.w_month, R.string.w_no_events_day, "/calendar");

    /** Calendar views: they cache the raw events of their range (see [Cal]). */
    val isCalendar get() = this == AGENDA || this == TODAY || this == WEEK || this == MONTH

    /** Views with back/forward arrows. */
    val isPaged get() = this == WEEK || this == MONTH

    /** Loads the current lines. [listId] is only used by SHOPPING. */
    fun load(ctx: Context, api: Api, listId: Long): List<Row> = when (this) {
        EVENTS -> events(ctx, api)
        TASKS -> tasks(ctx, api)
        SHOPPING -> shopping(api, listId)
        MEALS -> meals(ctx, api)
        BIRTHDAYS -> birthdays(ctx, api)
        REMINDERS -> reminders(ctx, api)
        AGENDA, TODAY, WEEK, MONTH -> error("calendar views load through Cal")
    }

    /** Ticks a line off on the server. */
    fun check(api: Api, id: Long) {
        when (this) {
            TASKS -> api.patch("/tasks/$id/status", JSONObject().put("status", "done"))
            SHOPPING -> api.patch("/shopping/items/$id", JSONObject().put("is_checked", 1))
            REMINDERS -> api.patch("/reminders/$id/dismiss", null)
            else -> Unit
        }
    }

    private fun events(ctx: Context, api: Api): List<Row> =
        api.data("/calendar/upcoming?limit=20").objects().map { e ->
            val startRaw = e.str("start_datetime")
            val start = Fmt.parse(startRaw)
            val end = Fmt.parse(e.str("end_datetime"))
            val allDay = e.optInt("all_day") == 1 || !Fmt.hasTime(startRaw)
            val sub = buildList {
                if (start != null) {
                    val running = Fmt.daysFromToday(start) < 0
                    when {
                        running && end != null -> add(ctx.getString(R.string.w_until, Fmt.day(ctx, end)))
                        allDay -> {
                            add(Fmt.day(ctx, start))
                            if (end != null && Fmt.daysFromToday(end) > Fmt.daysFromToday(start)) {
                                add(ctx.getString(R.string.w_until, Fmt.shortDate(end)))
                            }
                        }
                        else -> add(Fmt.day(ctx, start) + ", " + Fmt.time(ctx, start))
                    }
                }
                e.str("location")?.let { add(it) }
            }.joinToString(" · ")
            val color = Fmt.color(e.str("color") ?: e.str("cal_color")
                ?: e.str("local_calendar_color") ?: e.str("source_calendar_color")) ?: ctx.getColor(R.color.brand)
            Row(e.optLong("id"), e.optString("title"), sub, color,
                "/calendar?open=${e.optLong("id")}.${start?.let { Fmt.isoDay(it) } ?: startRaw?.take(10)}")
        }

    private fun tasks(ctx: Context, api: Api): List<Row> {
        val all = api.data("/tasks?status=open").objects() + api.data("/tasks?status=in_progress").objects()
        return all.filter { it.isNull("parent_task_id") }
            .sortedWith(compareBy<JSONObject> { it.str("due_date") ?: "9999" }
                .thenBy { -prio(it.optString("priority")) }
                .thenBy { it.optString("title").lowercase() })
            .map { t ->
                val due = Fmt.parse(t.str("due_date"))
                val overdue = due != null && Fmt.daysFromToday(due) < 0
                val sub = buildList {
                    if (due != null) {
                        var s = Fmt.day(ctx, due)
                        t.str("due_time")?.let { s += ", " + it.take(5) }
                        add(if (overdue) ctx.getString(R.string.w_overdue, s) else s)
                    }
                    t.str("assigned_name")?.let { add(it) }
                }.joinToString(" · ")
                Row(t.optLong("id"), t.optString("title"), sub, Fmt.color(t.str("assigned_color")),
                    path, checkable = true, alert = overdue)
            }
    }

    private fun prio(p: String) = when (p) { "urgent" -> 4; "high" -> 3; "medium" -> 2; "low" -> 1; else -> 0 }

    private fun shopping(api: Api, listId: Long): List<Row> {
        val id = if (listId > 0) listId else firstList(api)?.optLong("id") ?: return emptyList()
        return api.data("/shopping/$id/items").objects()
            .filter { it.optInt("is_checked") == 0 }
            .map { i ->
                val sub = listOfNotNull(i.str("quantity"), i.str("notes")).joinToString(" · ")
                Row(i.optLong("id"), i.optString("name"), sub, null, path, checkable = true)
            }
    }

    private fun meals(ctx: Context, api: Api): List<Row> {
        val today = Fmt.startOfToday()
        val todayKey = Fmt.isoDay(today.time)
        val lastKey = Fmt.isoDay((today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 6) }.time)
        val nextWeek = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 7) }.time
        val all = api.data("/meals?week=$todayKey").objects() +
            api.data("/meals?week=${Fmt.isoDay(nextWeek)}").objects()
        val order = listOf("breakfast", "lunch", "dinner", "snack")
        return all.distinctBy { it.optLong("id") }
            .filter { val d = it.optString("date"); d >= todayKey && d <= lastKey }
            .sortedWith(compareBy<JSONObject> { it.optString("date") }.thenBy { order.indexOf(it.optString("meal_type")) })
            .map { m ->
                val type = when (m.optString("meal_type")) {
                    "breakfast" -> ctx.getString(R.string.w_breakfast)
                    "lunch" -> ctx.getString(R.string.w_lunch)
                    "dinner" -> ctx.getString(R.string.w_dinner)
                    else -> ctx.getString(R.string.w_snack)
                }
                val day = Fmt.parse(m.optString("date"))?.let { Fmt.day(ctx, it) } ?: m.optString("date")
                val sub = listOfNotNull(day, type, m.str("cook_name")).joinToString(" · ")
                Row(m.optLong("id"), m.optString("title"), sub, Fmt.color(m.str("cook_color")), path)
            }
    }

    private fun birthdays(ctx: Context, api: Api): List<Row> =
        api.data("/birthdays/upcoming?limit=20").objects().map { b ->
            val days = b.optInt("days_until", -1)
            val next = Fmt.parse(b.str("next_birthday"))
            val whenText = when {
                days == 0 -> ctx.getString(R.string.w_today)
                days == 1 -> ctx.getString(R.string.w_tomorrow)
                next != null -> ctx.resources.getQuantityString(R.plurals.w_in_days, days, days) +
                    " · " + Fmt.shortDate(next)
                else -> ""
            }
            val age = if (b.optInt("year_unknown") == 1 || b.isNull("next_age")) null
                else ctx.getString(R.string.w_turns, b.optInt("next_age"))
            val name = b.str("family_display_name") ?: b.optString("name")
            Row(b.optLong("id"), name, listOfNotNull(whenText.ifBlank { null }, age).joinToString(" · "),
                Fmt.color(b.str("family_avatar_color")), path, alert = days == 0)
        }

    private fun reminders(ctx: Context, api: Api): List<Row> {
        val now = Date()
        val to = Date(now.time + 14L * 86_400_000L - 60_000L)
        val pending = api.data("/reminders/pending").objects()
        val upcoming = api.data("/reminders/upcoming?from=${Fmt.isoUtc(now)}&to=${Fmt.isoUtc(to)}").objects()
        return (pending + upcoming).distinctBy { it.optLong("id") }.map { r ->
            // the server compares remind_at as UTC, also when it carries no zone
            val raw = r.str("fires_at") ?: r.str("remind_at")?.let { if (Regex("(Z|[+-]\\d\\d:?\\d\\d)$").containsMatchIn(it)) it else it + "Z" }
            val at = Fmt.parse(raw)
            val due = at != null && at.time <= now.time
            val sub = when {
                at == null -> ""
                due -> ctx.getString(R.string.w_due)
                else -> Fmt.day(ctx, at) + ", " + Fmt.time(ctx, at)
            }
            val url = when (r.optString("entity_type")) {
                "task" -> "/tasks"
                "event" -> "/calendar"
                "birthday" -> "/birthdays"
                "meal" -> "/meals"
                else -> "/"
            }
            Row(r.optLong("id"), r.str("entity_title") ?: ctx.getString(R.string.w_reminders), sub,
                null, url, checkable = true, alert = due)
        }
    }

    companion object {
        /** The first shopping list (used until one is picked). */
        fun firstList(api: Api): JSONObject? = api.data("/shopping").objects().firstOrNull()
        fun lists(api: Api): List<JSONObject> = api.data("/shopping").objects()
    }
}
