package io.github.littleopa.yuvomi.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import io.github.littleopa.yuvomi.R
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the week widget as a time grid (day columns, hour rows, events as
 * blocks, overlapping events side by side). RemoteViews cannot position views
 * freely, so the grid is one bitmap; the taps go to transparent day columns
 * laid over it (see layout/widget_week.xml).
 */
object WeekGrid {

    /** Left hour column and day header heights, in dp (the tap columns use the same). */
    const val HOUR_COL_DP = 26f
    private const val DAY_HEADER_DP = 34f
    private const val ALL_DAY_ROW_DP = 17f

    fun draw(
        ctx: Context, events: List<CalEvent>, first: Calendar, days: Int,
        widthPx: Int, heightPx: Int, density: Float, selected: String? = null,
        hourFrom: Int = -1, hourTo: Int = -1,
    ): Bitmap {
        val w = max(widthPx, 50)
        val h = max(heightPx, 50)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val dp = density

        val text = ctx.getColor(R.color.w_text)
        val sub = ctx.getColor(R.color.w_sub)
        val faint = ctx.getColor(R.color.w_faint)
        val brand = ctx.getColor(R.color.brand)
        val alert = ctx.getColor(R.color.w_alert)

        val dayList = Cal.days(first, days)
        val keys = dayList.map { Cal.day(it) }
        val todayIdx = dayList.indexOfFirst { Fmt.daysFromToday(it.time) == 0 }

        val hourW = HOUR_COL_DP * dp
        val colW = (w - hourW) / days
        val headerH = DAY_HEADER_DP * dp
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        // --- day headers: weekday small, day number below; today in brand colour
        val wdPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * dp }
        val numPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15 * dp }
        dayList.forEachIndexed { i, d ->
            val isToday = i == todayIdx
            val cx = hourW + colW * i + colW / 2
            val box = RectF(cx - 15 * dp, 1 * dp, cx + 15 * dp, headerH - 2 * dp)
            if (isToday) {
                fill.color = brand
                c.drawRoundRect(box, 8 * dp, 8 * dp, fill)
            } else if (keys[i] == selected) {
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; color = brand }
                c.drawRoundRect(box, 8 * dp, 8 * dp, ring)
            }
            wdPaint.color = if (isToday) ctx.getColor(R.color.w_on_brand) else sub
            numPaint.color = if (isToday) ctx.getColor(R.color.w_on_brand) else text
            numPaint.typeface = Typeface.DEFAULT_BOLD
            val wd = Fmt.weekdayShort(d.time)
            val num = d.get(Calendar.DAY_OF_MONTH).toString()
            c.drawText(wd, cx - wdPaint.measureText(wd) / 2, 12 * dp, wdPaint)
            c.drawText(num, cx - numPaint.measureText(num) / 2, 28 * dp, numPaint)
        }

        // --- all-day band (multi-day events repeat per day)
        val allDay = keys.map { k -> Cal.onDay(events, k).filter { it.start == null || it.startDay != it.endDay } }
        val bandRows = min(allDay.maxOfOrNull { it.size } ?: 0, 2)
        val rowH = ALL_DAY_ROW_DP * dp
        val bandTop = headerH
        val bandH = if (bandRows == 0) 0f else bandRows * rowH + 2 * dp
        val blockText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * dp }
        allDay.forEachIndexed { i, list ->
            list.take(bandRows).forEachIndexed { r, e ->
                val more = r == bandRows - 1 && list.size > bandRows
                val rect = RectF(hourW + colW * i + 1 * dp, bandTop + r * rowH + 1 * dp,
                    hourW + colW * (i + 1) - 1 * dp, bandTop + (r + 1) * rowH)
                val col = e.color ?: brand
                fill.color = col
                c.drawRoundRect(rect, 3 * dp, 3 * dp, fill)
                blockText.color = onColor(col)
                val label = if (more) "+${list.size - bandRows + 1}" else e.title
                val t = TextUtils.ellipsize(label, blockText, rect.width() - 6 * dp, TextUtils.TruncateAt.END)
                c.drawText(t, 0, t.length, rect.left + 3 * dp, rect.centerY() + blockText.textSize * 0.35f, blockText)
            }
        }

        // --- hour range: fixed in the settings, or 8–18 widened to fit the week's events
        val timed = keys.mapIndexed { i, k -> i to Cal.onDay(events, k).filter { it.start != null && it.startDay == it.endDay } }
        val fixed = hourFrom >= 0 && hourTo > hourFrom
        var fromH = if (fixed) hourFrom else 8
        var toH = if (fixed) hourTo else 18
        if (!fixed) timed.forEach { (_, list) ->
            list.forEach { e ->
                val (s, en) = minutes(e)
                fromH = min(fromH, floor(s / 60f).toInt())
                toH = max(toH, ceil(en / 60f).toInt())
            }
        }
        fromH = fromH.coerceIn(0, 23)
        toH = toH.coerceIn(fromH + 1, 24)

        val gridTop = headerH + bandH
        val gridH = h - gridTop
        val hourH = gridH / (toH - fromH)
        fun y(min: Int) = gridTop + (min - fromH * 60) * hourH / 60f

        // today column shade
        if (todayIdx >= 0) {
            fill.color = (brand and 0x00FFFFFF) or 0x14000000
            c.drawRect(hourW + colW * todayIdx, gridTop, hourW + colW * (todayIdx + 1), h.toFloat(), fill)
        }

        // grid lines + hour labels
        val line = Paint().apply { color = faint; strokeWidth = max(1f, dp * 0.6f) }
        val half = Paint().apply { color = (faint and 0x00FFFFFF) or 0x22000000; strokeWidth = max(1f, dp * 0.5f) }
        val hourPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * dp; color = sub }
        for (hr in fromH until toH) {
            val yy = y(hr * 60)
            c.drawLine(hourW, yy, w.toFloat(), yy, line)
            if (hourH > 26 * dp) c.drawLine(hourW, yy + hourH / 2, w.toFloat(), yy + hourH / 2, half)
            val label = String.format("%02d", hr)
            c.drawText(label, 3 * dp, yy + hourPaint.textSize + 1 * dp, hourPaint)
        }
        for (i in 0..days) {
            val x = hourW + colW * i
            c.drawLine(x, gridTop, x, h.toFloat(), line)
        }

        // events: overlapping ones share the column side by side
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * dp }
        timed.forEach { (i, list) ->
            layout(list).forEach { (e, lane, lanes) ->
                val (s, en) = minutes(e)
                val laneW = colW / lanes
                var top = max(y(s), gridTop) + 1 * dp
                var bottom = min(y(max(en, s + 20)), h.toFloat()) - 1 * dp
                // outside fixed hours: a thin bar at the edge, so it is not lost
                val edge = 5 * dp
                if (bottom - top < edge) {
                    if (s >= toH * 60) { bottom = h.toFloat() - 1 * dp; top = bottom - edge }
                    else if (en <= fromH * 60) { top = gridTop + 1 * dp; bottom = top + edge }
                    else bottom = top + edge
                }
                val rect = RectF(
                    hourW + colW * i + laneW * lane + 1 * dp, top,
                    hourW + colW * i + laneW * (lane + 1) - 1 * dp, bottom,
                )
                val col = e.color ?: brand
                fill.color = col
                c.drawRoundRect(rect, 3 * dp, 3 * dp, fill)
                val fg = onColor(col)
                val body = SpannableStringBuilder(e.title)
                e.location?.let {
                    val st = body.length
                    body.append("\n").append(it)
                    body.setSpan(ForegroundColorSpan((fg and 0x00FFFFFF) or 0xB0000000.toInt()), st, body.length, 0)
                    body.setSpan(RelativeSizeSpan(0.9f), st, body.length, 0)
                }
                titlePaint.color = fg
                drawText(c, body, titlePaint, rect, dp)
            }
        }

        // now line
        if (todayIdx >= 0) {
            val now = Calendar.getInstance()
            val m = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            if (m in fromH * 60..toH * 60) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alert; strokeWidth = 2 * dp }
                val x0 = hourW + colW * todayIdx
                c.drawLine(x0, y(m), x0 + colW, y(m), p)
                c.drawCircle(x0, y(m), 3.5f * dp, p)
            }
        }
        return bmp
    }

    /** Start/end in minutes of the day; an event without end lasts an hour. */
    private fun minutes(e: CalEvent): Pair<Int, Int> {
        val s = Calendar.getInstance().apply { time = e.start!! }
        val sm = s.get(Calendar.HOUR_OF_DAY) * 60 + s.get(Calendar.MINUTE)
        val em = e.end?.let { end ->
            val c = Calendar.getInstance().apply { time = end }
            if (Fmt.isoDay(end) > e.startDay) 24 * 60 else c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        } ?: (sm + 60)
        return sm to max(em, sm + 15)
    }

    /** Greedy lanes for overlapping events: (event, lane, lanes in its cluster). */
    private fun layout(list: List<CalEvent>): List<Triple<CalEvent, Int, Int>> {
        val sorted = list.sortedBy { minutes(it).first }
        val out = mutableListOf<Triple<CalEvent, Int, Int>>()
        var cluster = mutableListOf<Pair<CalEvent, Int>>()
        var laneEnds = mutableListOf<Int>()
        var clusterEnd = -1
        fun flush() {
            val n = laneEnds.size
            cluster.forEach { (e, l) -> out += Triple(e, l, n) }
            cluster = mutableListOf(); laneEnds = mutableListOf()
        }
        sorted.forEach { e ->
            val (s, en) = minutes(e)
            if (s >= clusterEnd && cluster.isNotEmpty()) flush()
            var lane = laneEnds.indexOfFirst { it <= s }
            if (lane < 0) { laneEnds.add(en); lane = laneEnds.size - 1 } else laneEnds[lane] = en
            cluster += e to lane
            clusterEnd = max(clusterEnd, en)
        }
        if (cluster.isNotEmpty()) flush()
        return out
    }

    private fun drawText(c: Canvas, text: CharSequence, paint: TextPaint, r: RectF, dp: Float) {
        val pad = 3 * dp
        val width = (r.width() - 2 * pad).toInt()
        if (width < 8 * dp) return
        val maxLines = max(1, ((r.height() - 2 * pad) / (paint.textSize * 1.15f)).toInt())
        val sl = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .build()
        c.save()
        c.clipRect(r)
        c.translate(r.left + pad, r.top + pad)
        sl.draw(c)
        c.restore()
    }

    /** Black or white text, whichever reads better on [bg]. */
    private fun onColor(bg: Int): Int {
        val l = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255
        return if (l > 0.6) Color.BLACK else Color.WHITE
    }
}
