package io.github.littleopa.yuvomi.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.Calendar

/**
 * Rolls the widgets over to the new day ("Heute", today's date, the week).
 * A single non-waking alarm: it fires when the phone is next in use after
 * midnight, so it never wakes the device by itself.
 */
object Midnight {
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val next = Fmt.startOfToday().apply { add(Calendar.DAY_OF_MONTH, 1); add(Calendar.MINUTE, 1) }
        am.set(AlarmManager.RTC, next.timeInMillis, PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, Receiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ))
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) = YuvomiWidget.refreshAll(ctx)
    }
}
