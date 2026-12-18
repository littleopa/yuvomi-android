package io.github.littleopa.yuvomi.widget

import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Signed out (401/403 without a session): the widget asks to sign in in the app. */
class NotSignedIn : IOException("not signed in")

/**
 * Minimal Yuvomi API client for the widgets. It reuses the WebView session
 * (cookies), so there is no separate login and no token to store. Read the
 * cookies on the main thread ([fromCookies]) and call the API off it.
 */
class Api(private val base: String, private val cookie: String) {

    fun get(path: String): JSONObject = request("GET", path, null)

    fun post(path: String, body: JSONObject?): JSONObject = request("POST", path, body)

    fun patch(path: String, body: JSONObject?): JSONObject = request("PATCH", path, body)

    fun data(path: String): JSONArray = get(path).optJSONArray("data") ?: JSONArray()

    private fun request(method: String, path: String, body: JSONObject?): JSONObject {
        val c = URL(base + "/api/v1" + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10000
            c.readTimeout = 20000 // a month of events can take a while on a small server
            c.instanceFollowRedirects = false
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Cookie", cookie)
            csrf()?.let { c.setRequestProperty("X-CSRF-Token", it) }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            if (code == 401) throw NotSignedIn()
            if (code !in 200..299) {
                val msg = try {
                    c.errorStream?.bufferedReader()?.use { JSONObject(it.readText()).optString("error") }
                } catch (_: Exception) { null }
                throw IOException(if (msg.isNullOrBlank()) "HTTP $code" else msg)
            }
            val text = c.inputStream.bufferedReader().use { it.readText() }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            c.disconnect()
        }
    }

    private fun csrf(): String? = cookie.split(';')
        .map { it.trim() }
        .firstOrNull { it.startsWith("csrf-token=") }
        ?.substringAfter('=')

    companion object {
        /** Must run on the main thread (CookieManager). Null when there is no session cookie. */
        fun fromCookies(base: String?): Api? {
            if (base.isNullOrBlank()) return null
            val cookie = try { CookieManager.getInstance().getCookie(base) } catch (_: Throwable) { null }
            if (cookie.isNullOrBlank()) return null
            return Api(base, cookie)
        }
    }
}
