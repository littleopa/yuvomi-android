package io.github.littleopa.yuvomi.widget

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.widget.Toast
import io.github.littleopa.yuvomi.Prefs
import io.github.littleopa.yuvomi.R

/**
 * Settings of the week and month widgets: days (week), calendars, look,
 * the list below and the hours of the week grid. One list of entries, each
 * opens its own small choice dialog and comes back here.
 */
class CalConfigActivity : Activity() {
    private var id = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var store: Store
    private var isWeek = false
    private var provider: Class<*> = MonthWidget::class.java
    /** key to name of the calendars to pick from (null until loaded). */
    private var sources: List<Pair<String, String>>? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED, result())
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        store = Store(this)
        val cls = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className
        isWeek = cls == WeekWidget::class.java.name
        provider = if (isWeek) WeekWidget::class.java else MonthWidget::class.java
        loadSources(null)
        menu()
    }

    private enum class Item { DAYS, CALENDARS, THEME, OPACITY, LIST, HOURS }

    private fun items() = if (isWeek) Item.entries.toList() else Item.entries.filter { it != Item.DAYS && it != Item.HOURS }

    private fun menu() {
        val items = items()
        val labels = items.map { line(label(it), summary(it)) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.w_cfg_title)
            .setItems(labels) { d, which -> d.dismiss(); open(items[which]) }
            .setPositiveButton(R.string.w_cfg_done) { _, _ -> done() }
            .setOnCancelListener { done() }
            .show()
    }

    private fun line(title: String, sub: String): CharSequence = SpannableStringBuilder(title).apply {
        append("\n")
        val st = length
        append(sub)
        setSpan(RelativeSizeSpan(0.85f), st, length, 0)
        setSpan(ForegroundColorSpan(0xFF8A867E.toInt()), st, length, 0)
    }

    private fun label(i: Item) = getString(when (i) {
        Item.DAYS -> R.string.w_week_days
        Item.CALENDARS -> R.string.w_cfg_calendars
        Item.THEME -> R.string.w_cfg_theme
        Item.OPACITY -> R.string.w_cfg_opacity
        Item.LIST -> R.string.w_cfg_list
        Item.HOURS -> R.string.w_cfg_hours
    })

    private fun summary(i: Item): String = when (i) {
        Item.DAYS -> getString(if (store.weekDays(id) == 5) R.string.w_week_5 else R.string.w_week_7)
        Item.CALENDARS -> {
            val hidden = store.hidden(id)
            val all = sources
            when {
                hidden.isEmpty() -> getString(R.string.w_cfg_cal_all)
                all == null -> "…"
                else -> getString(R.string.w_cfg_cal_some, all.count { it.first !in hidden }, all.size)
            }
        }
        Item.THEME -> THEMES[store.theme(id).coerceIn(0, 2)].let(::getString)
        Item.OPACITY -> getString(R.string.w_cfg_opacity_val, store.opacity(id))
        Item.LIST -> listLabel(store.listDays(id))
        Item.HOURS -> hoursLabel(store.hourFrom(id), store.hourTo(id))
    }

    private fun listLabel(n: Int) = when (n) {
        0 -> getString(R.string.w_cfg_list_off)
        1 -> getString(R.string.w_cfg_list_1)
        else -> getString(R.string.w_cfg_list_n, n)
    }

    private fun hoursLabel(from: Int, to: Int) =
        if (from < 0) getString(R.string.w_cfg_hours_auto) else String.format("%02d–%02d", from, to)

    private fun open(i: Item) {
        when (i) {
            Item.DAYS -> single(i, arrayOf(getString(R.string.w_week_5), getString(R.string.w_week_7)),
                listOf(5, 7).indexOf(store.weekDays(id))) { store.setWeekDays(id, listOf(5, 7)[it]) }
            Item.THEME -> single(i, THEMES.map(::getString).toTypedArray(), store.theme(id)) { store.setTheme(id, it) }
            Item.OPACITY -> single(i, OPACITIES.map { getString(R.string.w_cfg_opacity_val, it) }.toTypedArray(),
                OPACITIES.indexOf(store.opacity(id))) { store.setOpacity(id, OPACITIES[it]) }
            Item.LIST -> single(i, LIST_DAYS.map(::listLabel).toTypedArray(),
                LIST_DAYS.indexOf(store.listDays(id))) { store.setListDays(id, LIST_DAYS[it]) }
            Item.HOURS -> single(i, HOURS.map { hoursLabel(it.first, it.second) }.toTypedArray(),
                HOURS.indexOf(store.hourFrom(id) to store.hourTo(id)).let { if (it < 0) 0 else it }) {
                store.setHours(id, HOURS[it].first, HOURS[it].second)
            }
            Item.CALENDARS -> calendars()
        }
    }

    private fun single(i: Item, labels: Array<String>, checked: Int, pick: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(label(i))
            .setSingleChoiceItems(labels, checked) { d, which ->
                pick(which)
                apply()
                d.dismiss()
                menu()
            }
            .setOnCancelListener { menu() }
            .show()
    }

    private fun calendars() {
        val all = sources ?: return loadSources { calendars() }
        val hidden = store.hidden(id).toMutableSet()
        val checked = all.map { it.first !in hidden }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.w_cfg_calendars)
            .setMultiChoiceItems(all.map { it.second }.toTypedArray(), checked) { _, which, on ->
                if (on) hidden.remove(all[which].first) else hidden.add(all[which].first)
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                // keys of calendars that no longer exist fall away here
                store.setHidden(id, hidden.filter { k -> all.any { it.first == k } }.toSet())
                apply()
                menu()
            }
            .setOnCancelListener { menu() }
            .show()
    }

    /** Calendars from the server (the same list as Yuvomi's own calendar filter). */
    private fun loadSources(then: (() -> Unit)?) {
        val api = Api.fromCookies(Prefs(this).server)
        if (api == null) {
            if (then != null) { Toast.makeText(this, R.string.w_signed_out, Toast.LENGTH_SHORT).show(); menu() }
            return
        }
        if (then != null) Toast.makeText(this, R.string.w_loading, Toast.LENGTH_SHORT).show()
        val main = Handler(Looper.getMainLooper())
        Thread {
            val list = try {
                val a = api.get("/calendar/calendars").optJSONArray("sources")
                val out = mutableListOf<Pair<String, String>>()
                if (a != null) for (k in 0 until a.length()) {
                    val o = a.optJSONObject(k) ?: continue
                    out += o.optString("key") to o.optString("name")
                }
                out += Store.NO_SOURCE to getString(R.string.w_cfg_cal_none_source)
                out
            } catch (e: Exception) {
                android.util.Log.w("CalConfig", "calendars", e)
                null
            }
            main.post {
                if (isFinishing) return@post
                if (list != null) sources = list
                if (then == null) return@post
                if (list == null) {
                    Toast.makeText(this, R.string.w_cfg_cal_failed, Toast.LENGTH_LONG).show()
                    menu()
                } else then()
            }
        }.start()
    }

    /** Redraws from the cache at once, then reloads (the list may need more days). */
    private fun apply() {
        try { store.saveRows(id, Cal.rows(this, if (isWeek) Kind.WEEK else Kind.MONTH, store, id)) } catch (_: Exception) {}
        sendBroadcast(Intent(this, provider)
            .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(id)))
    }

    private fun done() {
        setResult(RESULT_OK, result())
        apply()
        finish()
    }

    private fun result() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    companion object {
        private val THEMES = listOf(R.string.w_cfg_theme_system, R.string.w_cfg_theme_light, R.string.w_cfg_theme_dark)
        private val OPACITIES = listOf(100, 85, 70, 50, 30, 0)
        private val LIST_DAYS = listOf(0, 1, 3, 7)
        private val HOURS = listOf(-1 to -1, 6 to 22, 7 to 20, 8 to 18, 0 to 24)
    }
}
