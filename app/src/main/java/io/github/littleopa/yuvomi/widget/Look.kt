package io.github.littleopa.yuvomi.widget

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.widget.RemoteViews
import io.github.littleopa.yuvomi.R

/**
 * A widget's look from its settings: light/dark regardless of the system, and
 * the background opacity. Colours set in layout XML follow the system, so the
 * widgets set them in code from [ctx].
 */
object Look {

    /** A context whose resources use the widget's light/dark choice. */
    fun ctx(ctx: Context, store: Store, id: Int): Context {
        val t = store.theme(id)
        if (t == 0) return ctx
        val conf = Configuration(ctx.resources.configuration)
        val night = if (t == 2) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        conf.uiMode = (conf.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        return ctx.createConfigurationContext(conf)
    }

    /** Background colour and opacity, and the colours of the shared header views. */
    fun apply(tc: Context, v: RemoteViews, store: Store, id: Int, text: IntArray, sub: IntArray, icons: IntArray) {
        val base = tc.getColor(R.color.w_bg)
        val pct = store.opacity(id) / 100f
        if (Build.VERSION.SDK_INT >= 31) {
            // tints the rounded shape (its own alpha stays), so the corners stay
            val a = (255 * pct).toInt().coerceIn(0, 255)
            v.setColorStateList(android.R.id.background, "setBackgroundTintList",
                ColorStateList.valueOf((base and 0x00FFFFFF) or (a shl 24)))
        } else if (store.theme(id) != 0 || store.opacity(id) != 100) {
            val a = (Color.alpha(base) * pct).toInt().coerceIn(0, 255)
            v.setInt(android.R.id.background, "setBackgroundColor", (base and 0x00FFFFFF) or (a shl 24))
        }
        text.forEach { v.setTextColor(it, tc.getColor(R.color.w_text)) }
        sub.forEach { v.setTextColor(it, tc.getColor(R.color.w_sub)) }
        icons.forEach { v.setInt(it, "setColorFilter", tc.getColor(R.color.w_sub)) }
    }
}
