package io.github.littleopa.yuvomi.widget

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import io.github.littleopa.yuvomi.R

/** Week widget settings: work week (Mon–Fri) or the whole week. */
class WeekConfigActivity : Activity() {
    private var id = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED, result())
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        val store = Store(this)
        val options = intArrayOf(5, 7)
        AlertDialog.Builder(this)
            .setTitle(R.string.w_week_days)
            .setSingleChoiceItems(arrayOf(getString(R.string.w_week_5), getString(R.string.w_week_7)),
                options.indexOf(store.weekDays(id))) { d, which ->
                store.setWeekDays(id, options[which])
                d.dismiss()
                done()
            }
            .setOnCancelListener { done() }
            .show()
    }

    private fun done() {
        setResult(RESULT_OK, result())
        sendBroadcast(Intent(this, WeekWidget::class.java)
            .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(id)))
        finish()
    }

    private fun result() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
}
