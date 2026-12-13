package io.github.littleopa.yuvomi.widget

import android.content.Context
import android.graphics.Color
import android.text.format.DateFormat
import io.github.littleopa.yuvomi.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Date helpers for the widgets (java.util only: minSdk 24 has no java.time). */
object Fmt {

    /**
     * Parses Yuvomi date strings. Without a zone they are local wall time
     * ("2026-12-15", "2026-12-15T10:00"); with "Z" or an offset they are instants.
     */
    fun parse(s: String?): Date? {
        if (s.isNullOrBlank()) return null
        // drop fractional seconds, "Z" -> "+00:00" so one zone pattern fits all
        var v = s.trim().replace(Regex("\\.\\d+"), "")
        if (v.endsWith("Z")) v = v.dropLast(1) + "+00:00"
        val zoned = Regex("T.*[+-]\\d\\d:?\\d\\d$").containsMatchIn(v)
        val local = if (zoned) v.replace(Regex("[+-]\\d\\d:?\\d\\d$"), "") else v
        val pattern = when (local.length) {
            19 -> "yyyy-MM-dd'T'HH:mm:ss"
            16 -> "yyyy-MM-dd'T'HH:mm"
            10 -> "yyyy-MM-dd"
            else -> return null
        } + if (zoned) "XXX" else ""
        if (zoned && !Regex(":\\d\\d$").containsMatchIn(v)) v = v.dropLast(2) + ":" + v.takeLast(2)
        return try {
            SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(v)
        } catch (_: Exception) { null }
    }

    fun hasTime(s: String?): Boolean = s != null && s.length > 10 && s[10] == 'T'

    fun isoDay(d: Date): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d)

    fun isoUtc(d: Date): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(d)

    fun startOfToday(): Calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    /** Whole days from today to [d] (negative = past). */
    fun daysFromToday(d: Date): Int {
        val day = Calendar.getInstance().apply {
            time = d
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val today = startOfToday().apply { set(Calendar.HOUR_OF_DAY, 12) }
        return Math.round((day.timeInMillis - today.timeInMillis) / 86_400_000.0).toInt()
    }

    /** "Heute", "Morgen", "Gestern" or e.g. "Mo., 15.12.". */
    fun day(ctx: Context, d: Date): String = when (daysFromToday(d)) {
        0 -> ctx.getString(R.string.w_today)
        1 -> ctx.getString(R.string.w_tomorrow)
        -1 -> ctx.getString(R.string.w_yesterday)
        else -> shortDate(d)
    }

    fun shortDate(d: Date): String {
        val loc = Locale.getDefault()
        return SimpleDateFormat(DateFormat.getBestDateTimePattern(loc, "EEEdMM"), loc).format(d)
    }

    /** "Mo", "Di" … (two letters, locale aware). */
    fun weekdayShort(d: Date): String =
        SimpleDateFormat("EEE", Locale.getDefault()).format(d).take(2)

    fun time(ctx: Context, d: Date): String = DateFormat.getTimeFormat(ctx).format(d)

    fun color(s: String?): Int? = try {
        if (s.isNullOrBlank()) null else Color.parseColor(s)
    } catch (_: Exception) { null }
}
