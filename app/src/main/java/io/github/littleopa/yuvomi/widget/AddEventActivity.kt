package io.github.littleopa.yuvomi.widget

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.Toast
import io.github.littleopa.yuvomi.Prefs
import io.github.littleopa.yuvomi.R
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Quick "new event" from a calendar widget: title, all day or times, place
 * and calendar. Saves straight to Yuvomi (same request as its own form) and
 * reloads the widgets; everything else (repeat, people, reminders) stays in the app.
 */
class AddEventActivity : Activity() {

    /** A calendar a new event can go to, with the request fields that pick it. */
    private data class Target(val key: String, val name: String, val fields: JSONObject) {
        override fun toString() = name
    }

    private val main = Handler(Looper.getMainLooper())
    private var api: Api? = null
    private lateinit var start: Calendar
    private lateinit var end: Calendar
    private var targets: List<Target> = emptyList()
    private lateinit var dialog: AlertDialog
    private lateinit var allDay: Switch
    private lateinit var spinner: Spinner
    private var saving = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        api = Api.fromCookies(Prefs(this).server)
        if (api == null) {
            Toast.makeText(this, R.string.w_signed_out, Toast.LENGTH_LONG).show()
            return finish()
        }

        // preset: the picked day; today at the next full hour, another day at 9:00
        val day = intent.getStringExtra(YuvomiWidget.EXTRA_DAY)?.let { Cal.parseDay(it) }
        val now = Calendar.getInstance()
        start = (day ?: now).clone() as Calendar
        if (day == null || Fmt.daysFromToday(day.time) == 0) {
            start.timeInMillis = now.timeInMillis
            start.add(Calendar.HOUR_OF_DAY, 1)
            start.set(Calendar.MINUTE, 0)
        } else {
            start.set(Calendar.HOUR_OF_DAY, 9)
            start.set(Calendar.MINUTE, 0)
        }
        start.set(Calendar.SECOND, 0)
        start.set(Calendar.MILLISECOND, 0)
        end = (start.clone() as Calendar).apply { add(Calendar.HOUR_OF_DAY, 1) }

        val v = layoutInflater.inflate(R.layout.add_event, null)
        allDay = v.findViewById(R.id.ev_all_day)
        spinner = v.findViewById(R.id.ev_calendar)
        val title = v.findViewById<EditText>(R.id.ev_title)
        val location = v.findViewById<EditText>(R.id.ev_location)
        val sd = v.findViewById<Button>(R.id.ev_start_date)
        val st = v.findViewById<Button>(R.id.ev_start_time)
        val ed = v.findViewById<Button>(R.id.ev_end_date)
        val et = v.findViewById<Button>(R.id.ev_end_time)

        fun show() {
            sd.text = Fmt.shortDate(start.time)
            ed.text = Fmt.shortDate(end.time)
            st.text = Fmt.time(this, start.time)
            et.text = Fmt.time(this, end.time)
            val timed = if (allDay.isChecked) View.GONE else View.VISIBLE
            st.visibility = timed
            et.visibility = timed
        }
        // the pickers work on a copy; [set] decides what the new value changes
        fun pickDate(c: Calendar, set: (Calendar) -> Unit) {
            DatePickerDialog(this, { _, y, m, d -> set((c.clone() as Calendar).apply { set(y, m, d) }); show() },
                c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
        }
        fun pickTime(c: Calendar, set: (Calendar) -> Unit) {
            TimePickerDialog(this, { _, h, m ->
                set((c.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }); show()
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(this)).show()
        }
        // a new start keeps the length; a new end before the start is put right
        val setStart: (Calendar) -> Unit = { n ->
            val length = end.timeInMillis - start.timeInMillis
            start.timeInMillis = n.timeInMillis
            end.timeInMillis = start.timeInMillis + maxOf(length, 0)
        }
        val setEnd: (Calendar) -> Unit = { n -> end.timeInMillis = n.timeInMillis; fixEnd() }
        sd.setOnClickListener { pickDate(start, setStart) }
        st.setOnClickListener { pickTime(start, setStart) }
        ed.setOnClickListener { pickDate(end, setEnd) }
        et.setOnClickListener { pickTime(end, setEnd) }
        allDay.setOnCheckedChangeListener { _, _ -> fixEnd(); show() }
        show()

        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf(getString(R.string.w_ev_loading)))
        loadTargets()

        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.w_add_event)
            .setView(v)
            .setPositiveButton(R.string.w_ev_save, null) // set below: stays open on errors
            .setNegativeButton(R.string.w_ev_cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        title.requestFocus()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val t = title.text.toString().trim()
            if (t.isEmpty()) { title.error = getString(R.string.w_ev_need_title); return@setOnClickListener }
            save(t, location.text.toString().trim())
        }
    }

    /** The end never lies before the start (all day: not before its day). */
    private fun fixEnd() {
        if (allDay.isChecked) {
            if (Fmt.isoDay(end.time) < Fmt.isoDay(start.time)) end.timeInMillis = start.timeInMillis
        } else if (end.timeInMillis <= start.timeInMillis) {
            end.timeInMillis = start.timeInMillis + 60 * 60 * 1000
        }
    }

    /** Own calendars first (default one preset), then the writable synced ones. */
    private fun loadTargets() {
        val api = api ?: return
        Thread {
            val out = mutableListOf<Target>()
            var preset = 0
            try {
                val a = api.data("/calendar/calendars")
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    if (o.optBoolean("is_default")) preset = out.size
                    out += Target("local:${o.optLong("id")}", o.optString("name"),
                        JSONObject().put("local_calendar_id", o.optLong("id")))
                }
            } catch (e: Exception) { android.util.Log.w("AddEvent", "calendars", e) }
            try {
                val d = api.get("/calendar/sync-targets").optJSONObject("data")
                d?.optJSONArray("caldav")?.let { a ->
                    for (i in 0 until a.length()) {
                        val o = a.optJSONObject(i) ?: continue
                        out += Target("caldav:${o.optLong("accountId")}|${o.optString("calendarUrl")}",
                            "${o.optString("calendarName")} · ${o.optString("accountName")}",
                            JSONObject().put("target_caldav_account_id", o.optLong("accountId"))
                                .put("target_caldav_calendar_url", o.optString("calendarUrl")))
                    }
                }
                d?.optJSONArray("google")?.let { a ->
                    for (i in 0 until a.length()) {
                        val o = a.optJSONObject(i) ?: continue
                        out += Target("google:${o.optString("id")}", "${o.optString("summary")} · Google",
                            JSONObject().put("target_google_calendar_id", o.optString("id")))
                    }
                }
                d?.optJSONArray("outlook")?.let { a ->
                    for (i in 0 until a.length()) {
                        val o = a.optJSONObject(i) ?: continue
                        out += Target("outlook:${o.optLong("accountId")}|${o.optString("calendarId")}",
                            "${o.optString("calendarName")} · ${o.optString("accountName")}",
                            JSONObject().put("target_outlook_account_id", o.optLong("accountId"))
                                .put("target_outlook_calendar_id", o.optString("calendarId")))
                    }
                }
            } catch (e: Exception) { android.util.Log.w("AddEvent", "sync targets", e) }
            // the calendar used last time, if it is still there
            val last = prefs().getString("target", null)
            out.indexOfFirst { it.key == last }.takeIf { it >= 0 }?.let { preset = it }
            main.post {
                if (isFinishing) return@post
                targets = out
                if (out.isEmpty()) {
                    // no list: the server puts it into the default calendar
                    spinner.visibility = View.GONE
                    return@post
                }
                spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, out)
                spinner.setSelection(preset)
            }
        }.start()
    }

    private fun save(title: String, location: String) {
        if (saving) return
        val api = api ?: return
        saving = true
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
        val target = targets.getOrNull(spinner.selectedItemPosition)
        val body = JSONObject().put("title", title).put("all_day", allDay.isChecked)
        if (allDay.isChecked) {
            body.put("start_datetime", Fmt.isoDay(start.time))
            body.put("end_datetime", Fmt.isoDay(end.time)) // inclusive, as Yuvomi keeps all-day ends
        } else {
            // with the phone's offset: the server turns it into household time
            val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
            body.put("start_datetime", f.format(start.time))
            body.put("end_datetime", f.format(end.time))
        }
        if (location.isNotEmpty()) body.put("location", location)
        target?.fields?.let { f -> f.keys().forEach { k -> body.put(k, f.get(k)) } }
        Thread {
            val error = try { api.post("/calendar", body); null } catch (e: Exception) {
                if (e is NotSignedIn) getString(R.string.w_signed_out) else e.message ?: e.javaClass.simpleName
            }
            main.post {
                saving = false
                if (error != null) {
                    if (!isFinishing) dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    Toast.makeText(this, getString(R.string.w_ev_failed, error), Toast.LENGTH_LONG).show()
                    return@post
                }
                target?.let { prefs().edit().putString("target", it.key).apply() }
                Toast.makeText(this, R.string.w_ev_saved, Toast.LENGTH_SHORT).show()
                YuvomiWidget.refreshAll(this)
                finish()
            }
        }.start()
    }

    private fun prefs() = getSharedPreferences("add_event", Context.MODE_PRIVATE)
}
