package io.github.littleopa.yuvomi.widget

import android.content.Context
import org.json.JSONArray

/** What a widget shows besides its lines. */
enum class State { OK, NO_SERVER, SIGNED_OUT, OFFLINE }

/**
 * Per-widget cache. The list factory only reads from here, so a widget
 * shows its last lines instantly and offline; the network runs in the provider.
 */
class Store(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    fun rows(id: Int): List<Row> = try {
        val a = JSONArray(sp.getString("rows_$id", "[]"))
        (0 until a.length()).map { Row.fromJson(a.getJSONObject(it)) }
    } catch (_: Exception) { emptyList() }

    fun saveRows(id: Int, rows: List<Row>) {
        val a = JSONArray().apply { rows.forEach { put(it.toJson()) } }
        sp.edit().putString("rows_$id", a.toString()).putLong("time_$id", System.currentTimeMillis()).commit()
    }

    /** Optimistic tick: the line disappears at once, the server call follows. */
    fun removeRow(id: Int, rowId: Long) {
        saveRows(id, rows(id).filter { it.id != rowId })
    }

    fun state(id: Int): State = try { State.valueOf(sp.getString("state_$id", "OK")!!) } catch (_: Exception) { State.OK }
    fun setState(id: Int, s: State) { sp.edit().putString("state_$id", s.name).commit() }

    fun time(id: Int): Long = sp.getLong("time_$id", 0)

    /** Why the last load failed (shown in the widget header), and whether one is running. */
    fun error(id: Int): String? = sp.getString("error_$id", null)
    fun setError(id: Int, e: String?) { sp.edit().putString("error_$id", e).commit() }
    /** When the running load started (0 = none). A load the system cut off leaves it behind. */
    fun loadingSince(id: Int): Long = try { sp.getLong("loadsince_$id", 0) } catch (_: Exception) { 0 }
    fun setLoading(id: Int, on: Boolean) {
        sp.edit().putLong("loadsince_$id", if (on) System.currentTimeMillis() else 0).remove("loading_$id").commit()
    }

    /** Shopping widget: the chosen list (0 = first list). */
    fun listId(id: Int): Long = sp.getLong("list_$id", 0)
    fun listName(id: Int): String? = sp.getString("listname_$id", null)
    fun setList(id: Int, listId: Long, name: String?) {
        sp.edit().putLong("list_$id", listId).putString("listname_$id", name).commit()
    }

    /** Calendar views: raw events of the loaded range, page offset (weeks/months) and picked day. */
    fun events(id: Int): JSONArray = try { JSONArray(sp.getString("events_$id", "[]")) } catch (_: Exception) { JSONArray() }
    fun saveEvents(id: Int, a: JSONArray) { sp.edit().putString("events_$id", a.toString()).commit() }
    fun offset(id: Int): Int = sp.getInt("offset_$id", 0)
    fun setOffset(id: Int, o: Int) { sp.edit().putInt("offset_$id", o).remove("sel_$id").remove("events_$id").commit() }
    fun selected(id: Int): String? = sp.getString("sel_$id", null)
    fun select(id: Int, day: String?) { sp.edit().putString("sel_$id", day).commit() }

    /** Week widget: 5 (Mon–Fri) or 7 days. */
    fun weekDays(id: Int): Int = sp.getInt("days_$id", 7)
    fun setWeekDays(id: Int, n: Int) { sp.edit().putInt("days_$id", n).commit() }

    /** Calendar widgets: hidden calendars (source keys local:N, cal:N, sub:N, or [NO_SOURCE]). */
    fun hidden(id: Int): Set<String> = try {
        val a = JSONArray(sp.getString("hide_$id", "[]"))
        (0 until a.length()).map { a.getString(it) }.toSet()
    } catch (_: Exception) { emptySet() }
    fun setHidden(id: Int, keys: Set<String>) { sp.edit().putString("hide_$id", JSONArray(keys.toList()).toString()).commit() }

    /** Look: 0 = like the system, 1 = light, 2 = dark; background opacity in percent. */
    fun theme(id: Int): Int = sp.getInt("theme_$id", 0)
    fun setTheme(id: Int, t: Int) { sp.edit().putInt("theme_$id", t).commit() }
    fun opacity(id: Int): Int = sp.getInt("alpha_$id", 100)
    fun setOpacity(id: Int, p: Int) { sp.edit().putInt("alpha_$id", p).commit() }

    /** List under the grid: 0 = hidden, else number of days from the picked day. */
    fun listDays(id: Int): Int = sp.getInt("ldays_$id", 1)
    fun setListDays(id: Int, n: Int) { sp.edit().putInt("ldays_$id", n).commit() }

    /** Week grid hours: from/to, or -1 = automatic (8–18, widened to fit). */
    fun hourFrom(id: Int): Int = sp.getInt("hfrom_$id", -1)
    fun hourTo(id: Int): Int = sp.getInt("hto_$id", -1)
    fun setHours(id: Int, from: Int, to: Int) { sp.edit().putInt("hfrom_$id", from).putInt("hto_$id", to).commit() }

    fun forget(id: Int) {
        sp.edit().apply {
            listOf("rows_", "time_", "state_", "list_", "listname_", "events_", "offset_", "sel_", "days_", "error_", "loading_", "loadsince_",
                "hide_", "theme_", "alpha_", "ldays_", "hfrom_", "hto_").forEach { remove(it + id) }
        }.commit()
    }

    companion object {
        /** Events that belong to no calendar (birthdays, housekeeping visits). */
        const val NO_SOURCE = "none"
    }

    /** Server changed: drop all cached lines and list choices. */
    fun clear() { sp.edit().clear().commit() }
}
