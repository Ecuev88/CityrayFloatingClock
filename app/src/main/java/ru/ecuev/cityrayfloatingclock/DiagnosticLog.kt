package ru.ecuev.cityrayfloatingclock

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal object DiagnosticLog {
    const val ENABLED_KEY = "diagnosticLogging"
    private const val FILE_SIZE = 4L * 1024 * 1024
    private const val GENERATIONS = 4
    private val lock = Any()
    private val utcFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }

    private fun file(context: Context, generation: Int) = File(context.filesDir, when (generation) {
        0 -> "diagnostic-current.txt"
        1 -> "diagnostic-previous.txt"
        else -> "diagnostic-$generation.txt"
    })

    private fun rotate(context: Context): Boolean {
        val oldest = file(context, GENERATIONS - 1)
        if (oldest.exists() && !oldest.delete()) return false
        for (index in GENERATIONS - 2 downTo 0) {
            val previous = file(context, index)
            if (previous.exists() && !previous.renameTo(file(context, index + 1))) return false
        }
        return true
    }

    fun enabled(context: Context) = Prefs.boolean(context, ENABLED_KEY, false)

    fun installCrashHandler(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            try { error(app, "crash", "uncaught", failure, "thread="+thread.name) }
            catch (_: Throwable) { }
            finally {
                if (previous != null) previous.uncaughtException(thread, failure)
                else { android.os.Process.killProcess(android.os.Process.myPid()); kotlin.system.exitProcess(10) }
            }
        }
    }

    fun environment(context: Context): String {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val dm = context.resources.displayMetrics
        return "build="+Build.DISPLAY+" · sdk="+Build.VERSION.SDK_INT+
            " · display="+dm.widthPixels+"x"+dm.heightPixels+" density="+dm.densityDpi+
            " · overlay="+android.provider.Settings.canDrawOverlays(context)+
            " · memoryAvailMB="+info.availMem/(1024*1024)+" · lowMemory="+info.lowMemory+
            " · heapUsedMB="+(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())/(1024*1024)
    }

    private fun safe(detail: String): String = detail
        .replace(Regex("(?i)https?://[^\\s]+"), "[url]")
        .replace(Regex("(?i)(password|token|secret|authorization|cookie|ssid|bssid)\\s*[:=]\\s*[^\\s,;]+"), "$1=[redacted]")
        .replace('\r', ' ').replace('\n', '↵')

    fun error(context: Context, source: String, event: String, failure: Throwable, detail: String = "") {
        if (!enabled(context)) return
        val writer = java.io.StringWriter()
        failure.printStackTrace(java.io.PrintWriter(writer))
        append(context, source, event, detail+" · "+writer.toString(), 24_000)
    }

    fun record(context: Context, source: String, event: String, detail: String = "") =
        append(context, source, event, detail, 1600)

    private fun append(context: Context, source: String, event: String, detail: String, limit: Int) {
        if (!enabled(context)) return
        synchronized(lock) {
            if (!enabled(context)) return
            val current = file(context, 0)
            val timestamp = utcFormat.format(Date())
            val suffix = if (detail.isBlank()) "" else " · " + safe(detail).take(limit)
            val elapsed = android.os.SystemClock.elapsedRealtime()
            val line = "$timestamp  elapsed_ms=$elapsed  thread="+Thread.currentThread().name+"  $source  $event$suffix\n"
            val bytes = line.toByteArray(Charsets.UTF_8)
            try {
                if (current.length() + bytes.size > FILE_SIZE && !rotate(context)) return
                current.appendBytes(bytes)
            } catch (_: java.io.IOException) {
                android.util.Log.w("CityrayClock", "Could not write diagnostic log")
            }
        }
    }

    fun hasData(context: Context): Boolean = synchronized(lock) {
        (0 until GENERATIONS).any { file(context, it).length() > 0 }

    }

    fun saveToDownloads(context: Context, name: String): String {
        if (Build.VERSION.SDK_INT < 29) throw java.io.IOException("Downloads collection unavailable")
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw java.io.IOException("Unable to create download")
        try {
            val output = resolver.openOutputStream(uri) ?: throw java.io.IOException("Unable to open download")
            output.use { export(context, it) }
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        return "Лог сохранён в Загрузки"
    }

    fun export(context: Context, destination: OutputStream) {
        // Copy under the same lock as rotation, then release the lock before writing to the document provider.
        val snapshot = synchronized(lock) {
            (GENERATIONS - 1 downTo 0).mapNotNull { index ->
                val file = file(context, index)
                if (file.isFile) file.readBytes() else null
            }
        }
        @Suppress("DEPRECATION")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        val header = "Cityray Floating Clock $version · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "${Build.MANUFACTURER} ${Build.MODEL} · Events in UTC · elapsed_ms since Android boot · mode: -1 unknown, 0 stopped, 1 running\n\n"
        destination.write((header + "Состояние при экспорте: " + environment(context) + "\n\n").toByteArray(Charsets.UTF_8))
        snapshot.forEach { destination.write(it) }
    }
}
