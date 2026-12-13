package io.github.littleopa.yuvomi.widget

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import io.github.littleopa.yuvomi.Prefs
import io.github.littleopa.yuvomi.R

/** Asks which shopping list a new (or reconfigured) shopping widget shows. */
class ShoppingConfigActivity : Activity() {
    private var id = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED, result())
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()

        val api = Api.fromCookies(Prefs(this).server)
        if (api == null) return done() // not signed in yet: first list once signed in
        Thread {
            val lists = try { Kind.lists(api) } catch (_: Exception) { null }
            runOnUiThread { if (!isFinishing) pick(lists) }
        }.start()
    }

    private fun pick(lists: List<org.json.JSONObject>?) {
        if (lists.isNullOrEmpty()) return done()
        if (lists.size == 1) {
            Store(this).setList(id, lists[0].optLong("id"), lists[0].optString("name"))
            return done()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.w_pick_list)
            .setItems(lists.map { it.optString("name") }.toTypedArray()) { _, which ->
                Store(this).setList(id, lists[which].optLong("id"), lists[which].optString("name"))
                done()
            }
            .setOnCancelListener { done() }
            .show()
    }

    private fun done() {
        setResult(RESULT_OK, result())
        // draw it right away (the system sends no update after a configure step)
        sendBroadcast(Intent(this, ShoppingWidget::class.java)
            .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(id)))
        finish()
    }

    private fun result() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
}
