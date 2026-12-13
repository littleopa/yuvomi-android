package io.github.littleopa.yuvomi

import io.github.littleopa.yuvomi.widget.YuvomiWidget
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/**
 * UnifiedPush receiver. The distributor (ntfy, NextPush, …) keeps the only
 * network connection, shared by all apps on the phone; this app never polls
 * and has no background service of its own. Messages arrive as standard
 * Web Push (RFC 8291) and are decrypted by the connector library.
 */
class PushServiceImpl : PushService() {
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        val keys = endpoint.pubKeySet
        if (keys == null) {
            Push.listener?.onFailed("no_keys")
            return
        }
        Prefs(this).saveSubscription(endpoint.url, keys.pubKey, keys.auth)
        Push.listener?.onEndpoint()
    }

    override fun onMessage(message: PushMessage, instance: String) {
        Notifier.fromPush(this, message)
        // something changed on the server: the widgets reload (no extra polling)
        YuvomiWidget.refreshAll(this)
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        Push.listener?.onFailed(reason.name)
    }

    override fun onUnregistered(instance: String) {
        Prefs(this).clearSubscription()
    }
}
