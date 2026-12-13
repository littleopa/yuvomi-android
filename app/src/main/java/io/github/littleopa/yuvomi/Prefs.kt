package io.github.littleopa.yuvomi

import android.content.Context
import org.json.JSONObject

/** Small persistent state: server address and the current push subscription. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("yuvomi", Context.MODE_PRIVATE)

    var server: String?
        get() = sp.getString("server", null)
        set(v) = sp.edit().putString("server", v).apply()

    var notificationsAsked: Boolean
        get() = sp.getBoolean("notif_asked", false)
        set(v) = sp.edit().putBoolean("notif_asked", v).apply()

    /** The one-time "turn on notifications?" question was answered (per server). */
    var pushOffered: Boolean
        get() = sp.getBoolean("push_offered", false)
        set(v) = sp.edit().putBoolean("push_offered", v).apply()

    /** VAPID key (base64url) the page asked for on its last subscribe(). */
    var vapid: String?
        get() = sp.getString("vapid", null)
        set(v) = sp.edit().putString("vapid", v).apply()

    fun saveSubscription(endpoint: String, p256dh: String, auth: String) {
        sp.edit().putString("endpoint", endpoint).putString("p256dh", p256dh).putString("auth", auth).commit()
    }

    fun clearSubscription() {
        sp.edit().remove("endpoint").remove("p256dh").remove("auth").commit()
    }

    /** PushSubscription as JSON for bridge.js, or null. */
    fun subscriptionJson(): String? {
        val endpoint = sp.getString("endpoint", null) ?: return null
        return JSONObject()
            .put("endpoint", endpoint)
            .put("vapid", vapid ?: "")
            .put("keys", JSONObject().put("p256dh", sp.getString("p256dh", "")).put("auth", sp.getString("auth", "")))
            .toString()
    }
}
