package io.github.littleopa.yuvomi

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import org.unifiedpush.android.connector.data.PushMessage
import java.util.concurrent.atomic.AtomicInteger

object Notifier {
    private const val CHANNEL = "yuvomi"
    const val ACTION_OPEN = "io.github.littleopa.yuvomi.OPEN"
    const val EXTRA_URL = "url"
    private val counter = AtomicInteger((System.currentTimeMillis() % 100000).toInt())

    /** Payload as sent by Yuvomi's push service: {title, body, tag, url}. */
    fun fromPush(context: Context, message: PushMessage) {
        if (!message.decrypted) {
            show(context, context.getString(R.string.app_name), context.getString(R.string.push_fallback_text), "", "/")
            return
        }
        val text = message.content.toString(Charsets.UTF_8)
        val json = try { JSONObject(text) } catch (_: Exception) { null }
        if (json == null) {
            show(context, context.getString(R.string.app_name), text, "", "/")
            return
        }
        show(
            context,
            json.optString("title").ifEmpty { context.getString(R.string.app_name) },
            json.optString("body"),
            json.optString("tag"),
            json.optString("url").ifEmpty { "/" },
        )
    }

    fun show(context: Context, title: String, body: String, tag: String, url: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_desc) },
            )
        }
        val id = counter.incrementAndGet()
        val open = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN)
            .putExtra(EXTRA_URL, url)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(
            context, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL)
        else Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
        val n = builder
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        // Same tag replaces the previous notification, like the web version.
        if (tag.isNotEmpty()) nm.notify(tag, 0, n) else nm.notify(id, n)
    }
}
