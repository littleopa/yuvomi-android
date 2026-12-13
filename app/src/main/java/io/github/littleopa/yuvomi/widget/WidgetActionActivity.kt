package io.github.littleopa.yuvomi.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import io.github.littleopa.yuvomi.MainActivity
import io.github.littleopa.yuvomi.Notifier

/**
 * Invisible hop for taps on list lines (a widget list has one click template):
 * "open" shows the page in the app, "check" hands the tick to the provider.
 */
class WidgetActionActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val i = intent
        when (i.getStringExtra(YuvomiWidget.EXTRA_OP)) {
            "check" -> i.getStringExtra(YuvomiWidget.EXTRA_PROVIDER)
                ?.takeIf { it.startsWith("$packageName.") }
                ?.let { provider ->
                    sendBroadcast(Intent(YuvomiWidget.ACTION_CHECK).setClassName(this, provider)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,
                            i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID))
                        .putExtra(YuvomiWidget.EXTRA_ROW, i.getLongExtra(YuvomiWidget.EXTRA_ROW, -1)))
                }
            else -> startActivity(Intent(this, MainActivity::class.java)
                .setAction(Notifier.ACTION_OPEN)
                .putExtra(Notifier.EXTRA_URL, i.getStringExtra(Notifier.EXTRA_URL) ?: "/")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
