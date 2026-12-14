package io.github.littleopa.yuvomi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import io.github.littleopa.yuvomi.widget.YuvomiWidget
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import org.unifiedpush.android.connector.UnifiedPush
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity(), Push.Listener {

    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private var web: WebView? = null
    private var scriptHandler: ScriptHandler? = null
    private var server: Uri? = null

    /** Hosts reached by a server redirect (e.g. the OIDC sign-in page) stay in the app. */
    private val trustedHosts = mutableSetOf<String>()

    @Volatile var pageIsServer = false
        private set

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var pendingPermissionId = -1
    private var pendingSubscribeId = -1
    private val main = Handler(Looper.getMainLooper())
    private val bridgeJs by lazy { assets.open("bridge.js").bufferedReader().use { it.readText() } }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        root = FrameLayout(this)
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                WindowInsets.CONSUMED
            } else v.onApplyWindowInsets(insets)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }

        val saved = prefs.server
        if (saved == null || intent?.action == ACTION_CHANGE_SERVER) showSetup()
        else openServer(Uri.parse(saved), state, intent)
        CrashLog.take(this)?.let { showCrash(it) }
    }

    /** A crash or widget error happened: show it so it can be sent to the developer. */
    private fun showCrash(report: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.crash_title)
            .setMessage(getString(R.string.crash_message) + "\n\n" + report.take(1500))
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.crash_share) { _, _ ->
                try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(Intent.EXTRA_TEXT, report), null))
                } catch (_: Exception) {}
            }
            .show()
    }

    // ---------------------------------------------------------------- setup

    private fun showSetup() {
        destroyWeb()
        root.removeAllViews()
        val view = layoutInflater.inflate(R.layout.setup, root, false)
        root.addView(view)
        val input = view.findViewById<EditText>(R.id.url)
        val error = view.findViewById<TextView>(R.id.error)
        val button = view.findViewById<Button>(R.id.connect)
        prefs.server?.let { input.setText(it) }

        fun submit() {
            val uri = normalize(input.text.toString())
            if (uri == null) {
                error.setText(R.string.setup_invalid); error.visibility = View.VISIBLE; return
            }
            error.visibility = View.GONE
            button.isEnabled = false
            button.setText(R.string.setup_checking)
            thread {
                val ok = looksLikeYuvomi(uri)
                runOnUiThread {
                    button.isEnabled = true
                    button.setText(R.string.setup_connect)
                    if (ok) {
                        prefs.server = uri.toString()
                        openServer(uri, null, null)
                    } else {
                        error.setText(R.string.setup_unreachable); error.visibility = View.VISIBLE
                    }
                }
            }
        }
        button.setOnClickListener { submit() }
        input.setOnEditorActionListener { _, action, ev ->
            if (action == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { submit(); true } else false
        }
    }

    /** Accepts "host", "host:port", "https://host/path" → origin only (Yuvomi runs at the root). */
    private fun normalize(raw: String): Uri? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.contains("://")) s = "https://$s"
        val u = Uri.parse(s)
        if (u.scheme != "https" && u.scheme != "http") return null
        val host = u.host?.takeIf { it.isNotEmpty() } ?: return null
        val port = if (u.port > 0) ":${u.port}" else ""
        return Uri.parse("${u.scheme}://$host$port")
    }

    /** Yuvomi answers GET /health with {"status":"ok",…}. */
    private fun looksLikeYuvomi(uri: Uri): Boolean = try {
        val c = URL("$uri/health").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/json")
        val body = if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else ""
        c.disconnect()
        JSONObject(body).has("status")
    } catch (_: Exception) {
        false
    }

    fun confirmChangeServer() {
        AlertDialog.Builder(this)
            .setTitle(R.string.change_server)
            .setMessage(R.string.change_server_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ -> resetAndSetup() }
            .show()
    }

    private fun resetAndSetup() {
        try { UnifiedPush.unregister(this, Push.INSTANCE) } catch (_: Exception) {}
        prefs.clearSubscription()
        prefs.vapid = null
        prefs.pushOffered = false
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        web?.clearCache(true)
        trustedHosts.clear()
        YuvomiWidget.reset(this)
        showSetup()
    }

    // ---------------------------------------------------------------- web

    @SuppressLint("SetJavaScriptEnabled")
    private fun openServer(uri: Uri, state: Bundle?, launch: Intent?) {
        server = uri
        root.removeAllViews()
        destroyWeb()
        val w = WebView(this)
        web = w
        root.addView(w, FrameLayout.LayoutParams(-1, -1))
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = true
            userAgentString = "$userAgentString YuvomiAndroid/${BuildConfig.VERSION_NAME}"
        }
        CookieManager.getInstance().setAcceptCookie(true)
        w.setBackgroundColor(Color.TRANSPARENT)
        w.addJavascriptInterface(NativeBridge(this), "YuvomiNative")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            scriptHandler = WebViewCompat.addDocumentStartJavaScript(w, bridgeJs, setOf(origin(uri)))
        }

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if (u.scheme == "http" || u.scheme == "https") {
                    if (isInternal(u)) return false
                    if (r.isRedirect && r.isForMainFrame) { u.host?.let { trustedHosts.add(it) }; return false }
                    if (redirectsBackToServer(u)) { u.host?.let { trustedHosts.add(it) }; return false }
                }
                openExternal(u)
                return true
            }

            override fun onPageStarted(v: WebView, url: String, favicon: android.graphics.Bitmap?) {
                pageIsServer = isServer(Uri.parse(url))
                if (scriptHandler == null && pageIsServer) v.evaluateJavascript(bridgeJs, null)
            }

            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame && isServer(r.url)) {
                    v.loadDataWithBaseURL("$server/", offlinePage(), "text/html", "utf-8", null)
                }
            }

            override fun onPageFinished(v: WebView, url: String) {
                CookieManager.getInstance().flush()
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = cb
                return try {
                    startActivityForResult(p.createIntent(), REQ_FILE); true
                } catch (_: ActivityNotFoundException) {
                    fileCallback = null; false
                }
            }

            override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                customView = view
                customViewCallback = cb
                root.addView(view, FrameLayout.LayoutParams(-1, -1))
                w.visibility = View.GONE
            }

            override fun onHideCustomView() {
                val cv = customView ?: return
                (cv.parent as? ViewGroup)?.removeView(cv)
                customView = null
                w.visibility = View.VISIBLE
                customViewCallback?.onCustomViewHidden()
            }
        }

        w.setDownloadListener { url, ua, disposition, mime, _ -> download(url, ua, disposition, mime) }

        if (state == null || w.restoreState(state) == null) w.loadUrl(targetUrl(launch))
    }

    private fun destroyWeb() {
        scriptHandler?.remove(); scriptHandler = null
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null
        pageIsServer = false
    }

    private fun origin(u: Uri) = "${u.scheme}://${u.authority}"
    private fun isServer(u: Uri) = server?.let { u.scheme == it.scheme && u.authority == it.authority } ?: false
    private fun isInternal(u: Uri) = isServer(u) || (u.host != null && u.host in trustedHosts)

    /** OAuth/OIDC authorize URL whose redirect_uri points back to our server. */
    private fun redirectsBackToServer(u: Uri): Boolean = try {
        u.getQueryParameter("redirect_uri")?.let { isServer(Uri.parse(it)) } ?: false
    } catch (_: Exception) { false }

    /** Path from a notification / intent, resolved against the server. */
    private fun targetUrl(i: Intent?): String {
        val base = server.toString()
        val raw = i?.takeIf { it.action == Notifier.ACTION_OPEN }?.getStringExtra(Notifier.EXTRA_URL) ?: return "$base/"
        val u = Uri.parse(raw)
        return when {
            raw.startsWith("/") && !raw.startsWith("//") -> base + raw
            isServer(u) -> raw
            else -> "$base/"
        }
    }

    private fun openExternal(u: Uri) {
        try {
            val i = if (u.scheme == "intent") Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                .apply { addCategory(Intent.CATEGORY_BROWSABLE); component = null; selector = null }
            else Intent(Intent.ACTION_VIEW, u)
            startActivity(i)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.link_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun offlinePage(): String {
        fun esc(id: Int) = getString(id).replace("&", "&amp;").replace("<", "&lt;")
        return """<!doctype html><html><head><meta name=viewport content="width=device-width,initial-scale=1">
<style>body{font-family:sans-serif;display:flex;flex-direction:column;align-items:center;justify-content:center;
height:90vh;margin:0 24px;text-align:center;color:#555}button{margin-top:12px;padding:12px 24px;border:0;
border-radius:12px;background:#7C4DF0;color:#fff;font-size:16px;min-width:200px}button.s{background:none;color:#7C4DF0}
@media(prefers-color-scheme:dark){body{color:#ccc}}</style></head><body>
<h2>${esc(R.string.offline_title)}</h2><p>${esc(R.string.offline_text)}</p>
<button onclick="location.href='$server/'">${esc(R.string.retry)}</button>
<button class=s onclick="YuvomiNative.changeServer()">${esc(R.string.change_server)}</button></body></html>"""
    }

    // --------------------------------------------------------- downloads

    private fun download(url: String, ua: String, disposition: String?, mime: String?) {
        val name = URLUtil.guessFileName(url, disposition, mime)
        when {
            url.startsWith("blob:") -> web?.evaluateJavascript(
                "(async()=>{const b=await (await fetch(${JSONObject.quote(url)})).blob();" +
                    "const r=new FileReader();r.onload=()=>YuvomiNative.saveBase64(r.result," +
                    "${JSONObject.quote(name)},b.type);r.readAsDataURL(b);})()", null,
            )
            url.startsWith("data:") -> saveBase64(url, name, mime ?: "")
            else -> {
                if (Build.VERSION.SDK_INT < 29 &&
                    checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
                    return
                }
                val req = DownloadManager.Request(Uri.parse(url))
                    .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                    .addRequestHeader("User-Agent", ua)
                    .setMimeType(mime)
                    .setTitle(name)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                getSystemService(DownloadManager::class.java).enqueue(req)
                Toast.makeText(this, getString(R.string.download_started, name), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun saveBase64(dataUrl: String, name: String, mime: String) {
        try {
            val bytes = Base64.decode(dataUrl.substringAfter(','), Base64.DEFAULT)
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
                }
                val out = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)!!
                contentResolver.openOutputStream(out)!!.use { it.write(bytes) }
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                FileOutputStream(File(dir, name)).use { it.write(bytes) }
            }
            runOnUiThread { Toast.makeText(this, getString(R.string.download_saved, name), Toast.LENGTH_SHORT).show() }
        } catch (_: Exception) {
            runOnUiThread { Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show() }
        }
    }

    // ------------------------------------------------------- notifications

    fun resolve(id: Int, ok: Boolean, value: String?) {
        val v = if (value == null) "null" else JSONObject.quote(value)
        main.post { web?.evaluateJavascript("window.__yuvomiResolve&&__yuvomiResolve($id,$ok,$v)", null) }
    }

    private fun notificationsGranted(): Boolean {
        val enabled = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        return enabled && (Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }

    /** Web Notification.permission semantics: granted | denied | default. */
    fun notificationPermission(): String = when {
        notificationsGranted() -> "granted"
        Build.VERSION.SDK_INT < 33 -> "denied"
        prefs.notificationsAsked && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) -> "denied"
        else -> "default"
    }

    fun requestNotificationPermission(id: Int) {
        when (notificationPermission()) {
            "granted" -> resolve(id, true, "granted")
            "default" -> {
                pendingPermissionId = id
                prefs.notificationsAsked = true
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
            }
            else -> {
                // Permanently denied: the system will not ask again – open the app's settings.
                try {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (_: Exception) {}
                resolve(id, true, "denied")
            }
        }
    }

    private var offerDialogOpen = false

    /** One-time question after the first sign-in. */
    fun offerPush(id: Int) {
        if (offerDialogOpen || prefs.pushOffered) return resolve(id, true, "no")
        offerDialogOpen = true
        var answered = false
        fun answer(yes: Boolean) {
            if (answered) return
            answered = true
            offerDialogOpen = false
            prefs.pushOffered = true
            resolve(id, true, if (yes) "yes" else "no")
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.offer_push_title)
            .setMessage(R.string.offer_push_text)
            .setPositiveButton(R.string.offer_push_yes) { _, _ -> answer(true) }
            .setNegativeButton(R.string.offer_push_no) { _, _ -> answer(false) }
            .setOnDismissListener { answer(false) }
            .show()
    }

    fun pushOfferDone(ok: Boolean) {
        Toast.makeText(this, if (ok) R.string.offer_push_done else R.string.offer_push_failed, Toast.LENGTH_LONG).show()
    }

    fun subscribePush(id: Int, vapid: String) {
        if (!notificationsGranted()) return resolve(id, false, "permission")
        val same = prefs.vapid == vapid
        prefs.vapid = vapid
        // Already registered with this key: answer at once, refresh in the background.
        if (same && prefs.subscriptionJson() != null && UnifiedPush.getAckDistributor(this) != null) {
            resolve(id, true, prefs.subscriptionJson())
            register(vapid)
            return
        }
        pendingSubscribeId = id
        Push.listener = this
        main.postDelayed({ if (pendingSubscribeId == id) failSubscribe("timeout") }, 30_000)

        UnifiedPush.tryUseCurrentOrDefaultDistributor(this) { ok ->
            runOnUiThread {
                if (ok) return@runOnUiThread register(vapid)
                // Installed distributor apps first (ntfy, NextPush, …). The own package
                // only shows up in the "full" build when Google Play services exist.
                val all = UnifiedPush.getDistributors(this)
                val external = all.filter { it != packageName }
                when {
                    external.size == 1 -> { UnifiedPush.saveDistributor(this, external[0]); register(vapid) }
                    external.size > 1 -> pickDistributor(external, vapid)
                    packageName in all -> { UnifiedPush.saveDistributor(this, packageName); register(vapid) }
                    else -> { failSubscribe("no_distributor"); showNoDistributor() }
                }
            }
        }
    }

    private fun register(vapid: String) {
        val label = getString(R.string.app_name) + " – " + (server?.host ?: "")
        try {
            UnifiedPush.register(this, Push.INSTANCE, label, vapid.ifEmpty { null })
        } catch (_: UnifiedPush.VapidNotValidException) {
            UnifiedPush.register(this, Push.INSTANCE, label, null)
        }
    }

    private fun pickDistributor(packages: List<String>, vapid: String) {
        val labels = packages.map { pkg ->
            try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.push_pick_distributor)
            .setItems(labels) { _, which -> UnifiedPush.saveDistributor(this, packages[which]); register(vapid) }
            .setOnCancelListener { failSubscribe("cancelled") }
            .show()
    }

    private fun showNoDistributor() {
        AlertDialog.Builder(this)
            .setTitle(R.string.push_need_distributor_title)
            .setMessage(R.string.push_need_distributor_text)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.push_learn_more) { _, _ ->
                openExternal(Uri.parse("https://unifiedpush.org/users/distributors/"))
            }
            .show()
    }

    private fun failSubscribe(reason: String) {
        val id = pendingSubscribeId
        if (id < 0) return
        pendingSubscribeId = -1
        resolve(id, false, reason)
    }

    override fun onEndpoint() {
        main.post {
            val id = pendingSubscribeId
            if (id < 0) return@post
            pendingSubscribeId = -1
            resolve(id, true, prefs.subscriptionJson())
        }
    }

    override fun onFailed(reason: String) {
        main.post { failSubscribe(reason) }
    }

    fun unsubscribePush(id: Int) {
        try { UnifiedPush.unregister(this, Push.INSTANCE) } catch (_: Exception) {}
        // Next subscribe picks the push service again (e.g. ntfy installed meanwhile).
        try { UnifiedPush.removeDistributor(this) } catch (_: Exception) {}
        prefs.clearSubscription()
        resolve(id, true, null)
    }

    // ------------------------------------------------------------ system

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        if (code == REQ_NOTIFICATIONS && pendingPermissionId >= 0) {
            resolve(pendingPermissionId, true, notificationPermission())
            pendingPermissionId = -1
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == REQ_FILE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data))
            fileCallback = null
            return
        }
        super.onActivityResult(req, res, data)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        when {
            i.action == ACTION_CHANGE_SERVER -> if (web != null) confirmChangeServer()
            i.action == Notifier.ACTION_OPEN && server != null -> web?.loadUrl(targetUrl(i))
        }
    }

    private fun handleBack() {
        val w = web
        when {
            customView != null -> w?.webChromeClient?.onHideCustomView()
            w != null && w.canGoBack() -> w.goBack()
            else -> moveTaskToBack(true)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = handleBack()

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        web?.saveState(out)
    }

    override fun onResume() { super.onResume(); web?.onResume(); Push.listener = this }
    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        web?.onPause()
        // the user may have changed something: bring the widgets up to date
        YuvomiWidget.refreshAll(this)
    }

    override fun onDestroy() {
        if (Push.listener === this) Push.listener = null
        destroyWeb()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CHANGE_SERVER = "io.github.littleopa.yuvomi.CHANGE_SERVER"
        private const val REQ_FILE = 1
        private const val REQ_NOTIFICATIONS = 2
        private const val REQ_STORAGE = 3
    }
}
