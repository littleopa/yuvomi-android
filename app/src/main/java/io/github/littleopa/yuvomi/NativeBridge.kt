package io.github.littleopa.yuvomi

import android.webkit.JavascriptInterface

/**
 * window.YuvomiNative – used only by assets/bridge.js. Every call is ignored
 * unless the current page belongs to the configured server.
 */
class NativeBridge(private val activity: MainActivity) {
    private fun allowed() = activity.pageIsServer

    @JavascriptInterface
    fun permission(): String = if (allowed()) activity.notificationPermission() else "denied"

    @JavascriptInterface
    fun requestPermission(id: Int) {
        if (!allowed()) return activity.resolve(id, true, "denied")
        activity.runOnUiThread { activity.requestNotificationPermission(id) }
    }

    @JavascriptInterface
    fun notify(title: String, body: String, tag: String, url: String) {
        if (allowed()) Notifier.show(activity, title, body, tag, url)
    }

    @JavascriptInterface
    fun getSubscription(): String? = if (allowed()) Prefs(activity).subscriptionJson() else null

    @JavascriptInterface
    fun subscribe(id: Int, vapid: String) {
        if (!allowed()) return activity.resolve(id, false, "not allowed")
        activity.runOnUiThread { activity.subscribePush(id, vapid) }
    }

    @JavascriptInterface
    fun unsubscribe(id: Int) {
        if (!allowed()) return activity.resolve(id, false, "not allowed")
        activity.runOnUiThread { activity.unsubscribePush(id) }
    }

    @JavascriptInterface
    fun shouldOfferPush(): Boolean =
        allowed() && !Prefs(activity).pushOffered && Prefs(activity).subscriptionJson() == null

    @JavascriptInterface
    fun offerPush(id: Int) {
        if (!allowed()) return activity.resolve(id, true, "no")
        activity.runOnUiThread { activity.offerPush(id) }
    }

    @JavascriptInterface
    fun pushOfferDone(ok: Boolean) {
        if (allowed()) activity.runOnUiThread { activity.pushOfferDone(ok) }
    }

    @JavascriptInterface
    fun changeServer() {
        if (allowed()) activity.runOnUiThread { activity.confirmChangeServer() }
    }

    @JavascriptInterface
    fun saveBase64(dataUrl: String, name: String, mime: String) {
        if (allowed()) activity.saveBase64(dataUrl, name, mime)
    }
}
