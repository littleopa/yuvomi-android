package io.github.littleopa.yuvomi

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** Records crashes (and caught widget errors) so the app can show them on the next start. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { CrashLog.save(this, e, "crash on ${t.name}") } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }
}

object CrashLog {
    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "crash.txt")

    /** Keeps the first report until the user has seen it (the first one is the cause). */
    fun save(ctx: Context, e: Throwable, where: String) {
        val f = file(ctx)
        if (f.exists()) return
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        f.writeText(("Yuvomi ${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR}) · Android ${Build.VERSION.RELEASE}" +
            " (API ${Build.VERSION.SDK_INT})\n$where\n\n$sw").take(12000))
    }

    /** The saved report, removed once read. */
    fun take(ctx: Context): String? {
        val f = file(ctx)
        if (!f.exists()) return null
        return try { f.readText() } catch (_: Exception) { null } finally { f.delete() }
    }
}
