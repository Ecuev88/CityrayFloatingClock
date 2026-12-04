package ru.ecuev.cityrayfloatingclock

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import android.provider.MediaStore
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ClockApplication : Application() {
    private val mediaComponentChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == MediaStripSettings.ENABLED || key == null)
            ClockMediaListener.syncComponent(this, MediaStripSettings.enabled(this))
    }
    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.installCrashHandler(this)
        if (DiagnosticLog.enabled(this)) DiagnosticLog.record(this, "app", "process_started", DiagnosticLog.environment(this))
        runCatching { ClockBackup.recover(this) }.onFailure {
            Log.e("CityrayClock", "Could not recover interrupted backup import", it)
            DiagnosticLog.error(this, "backup", "recovery_failed", it)
        }
        ElementShadow.migrateWidget(this)
        ElementShadow.migrateDate(this)
        ClockMediaListener.syncComponent(this, MediaStripSettings.enabled(this))
        Prefs.storage(this).registerOnSharedPreferenceChangeListener(mediaComponentChanges)
        ClockWidgets.setup(this)
    }
}

internal object ClockBackup {
    const val MIME = "application/json"
    const val FILE_PREFIX = "CityrayClock-backup-"
    private const val FORMAT = "cityray-floating-clock"
    private const val MAX_BYTES = 16 * 1024 * 1024

    @Volatile var generation = 0
        private set

    private enum class Kind { BOOLEAN, INT, LONG, TEXT, ARRAY }
    private val settings = buildMap {
        for (key in listOf("autoStart", "overlayEnabled", "showTime", "showDate", ClockWidgetSettings.SHOW_DATE, ClockTapArea.SHOW_BORDER, "movable", "snapTop", "autoContrast",
            "screenContrast", MediaStripSettings.ENABLED, MediaStripSettings.TWO_LINES, MediaStripSettings.SHOW_PLAYER, MediaStripSettings.SHOW_STATUS, MediaStripSettings.HIDE_IDLE, MediaStripSettings.SHOW_ICON, MediaStripSettings.MOVABLE, WhitelistMonitor.ENABLED, JournalStore.ENABLED_KEY, DiagnosticLog.ENABLED_KEY, JournalIndicators.SHOW_LABELS,
            JournalIndicators.BEFORE_CLOCK, JournalIndicators.STACKED) + Indicator.entries.map { it.visibilityKey } +
            JournalSymbol.entries.map { it.visibilityKey } + TemperatureKind.entries.flatMap { listOf(it.enabled, it.autoContrast, it.movable) }) {
            put(key, Kind.BOOLEAN)
        }
        for (key in listOf(ClockWidgetSettings.TIME_SIZE, ClockWidgetSettings.DATE_SIZE, ClockWidgetSettings.TEXT_COLOR,
            "x", "y", "snapDistance", ClockTapArea.HEIGHT, ClockTapArea.SIDE, "timeSize", "dateSize", "shadowRadius", SHADOW_WIDTH, "shadowX", "shadowY",
            "opacity", "timeColor", "dateColor", "shadowColor", "settingsMenuScale", Indicator.SIZE, IndicatorPosition.LEGACY_X, IndicatorPosition.LEGACY_Y,
            Indicator.LEGACY_SPACING, Indicator.WHITELIST_WARNING_COLOR, JournalIndicators.SIZE, JournalIndicators.SPACING,
            MediaStripSettings.WIDTH, MediaStripSettings.SIZE, MediaStripSettings.COLOR, MediaStripSettings.BACKGROUND,
            MediaStripSettings.HEIGHT, MediaStripSettings.RADIUS, MediaStripSettings.BORDER_DP, MediaStripSettings.BORDER_COLOR,
            MediaStripSettings.BG_ALPHA, MediaStripSettings.BORDER_ALPHA, MediaStripSettings.ICON_SIZE, MediaStripSettings.ICON_GAP,
            MediaStripSettings.PADDING, MediaStripSettings.SPEED,
            MediaStripSettings.position.x, MediaStripSettings.position.y) +
            ElementShadow.keys + IndicatorLocations.keys.flatMap { listOf(it.x, it.y) } +
            TemperatureKind.entries.flatMap { listOf(it.style, it.iconSize, it.textSize, it.iconColor, it.textColor, it.position.x, it.position.y) } +
            JournalSymbol.entries.map { it.colorKey } +
            Indicator.entries.flatMap { indicator -> SignalState.entries.map { indicator.colorKey(it) } }) {
            put(key, Kind.INT)
        }
        for (key in listOf(ClockWidgetSettings.DATE_POSITION, "appPalette", "font", AppVisibilityRules.LEGACY, AppVisibilityRules.KEY, "clockTapAction", Indicator.ORDER_KEY)) {
            put(key, Kind.TEXT)
        }
    }
    private val journal = mapOf(
        "entries" to Kind.ARRAY, "reminders" to Kind.ARRAY, "monitor" to Kind.BOOLEAN,
        "engineAccumulated" to Kind.LONG, "baselineHoursMs" to Kind.LONG, "baselineAccumulated" to Kind.LONG,
        "engineTimerLimit" to Kind.LONG, "engineTimerBaseline" to Kind.LONG
    )
    private val liveJournal = mapOf(
        "engineElapsed" to Kind.LONG, "engineReadAt" to Kind.LONG, "engineRaw" to Kind.INT,
        "engineError" to Kind.TEXT
    )
    private val odometer = mapOf(
        "calibrated" to Kind.BOOLEAN, "totalKm" to Kind.LONG, "previousRemaining" to Kind.INT,
        "intervalKm" to Kind.INT, "pendingHigh" to Kind.INT, "lastAcceptedAtMs" to Kind.LONG,
        "reviewRequired" to Kind.BOOLEAN, "reviewReason" to Kind.TEXT, "reviewSinceMs" to Kind.LONG
    )
    private val liveOdometer = mapOf(
        "lastRaw" to Kind.INT, "lastInterval" to Kind.INT, "lastReadAt" to Kind.LONG,
        "lastRawValid" to Kind.BOOLEAN, "lastEvent" to Kind.TEXT, "lastSource" to Kind.TEXT, "details" to Kind.TEXT
    )

    private data class Store(val name: String, val prefs: SharedPreferences, val fields: Map<String, Kind>)

    class Backup internal constructor(
        internal val content: JSONObject, val entryCount: Int, val reminderCount: Int
    )

    fun fileName(): String =
        FILE_PREFIX + SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date()) + ".json"

    private fun stores(context: Context, includeLive: Boolean): List<Store> = listOf(
        Store("settings", Prefs.storage(context), settings),
        Store("journal", JournalStore.prefs(context), if (includeLive) journal + liveJournal else journal),
        Store("odometer", MileageStore.prefs(context), if (includeLive) odometer + liveOdometer else odometer)
    )

    private inline fun <T> locked(body: () -> T): T = synchronized(JournalStore) {
        synchronized(MileageStore.LOCK, body)
    }

    private fun snapshot(stores: List<Store>): JSONObject = JSONObject().apply {
        put("format", FORMAT)
        put("schema", 1)
        for (store in stores) {
            val fields = JSONObject()
            val saved = store.prefs.all
            for ((key, kind) in store.fields) {
                val value = saved[key] ?: if (store.name == "odometer" && key == "lastAcceptedAtMs" &&
                    saved["calibrated"] == true && "lastReadAt" !in store.fields) saved["lastReadAt"] else null
                if (value == null) continue
                fields.put(key, if (kind == Kind.ARRAY) JSONArray(value as String) else value)
            }
            put(store.name, fields)
        }
    }

    private fun encoded(document: JSONObject, pretty: Boolean = false): ByteArray {
        val bytes = (if (pretty) document.toString(2) else document.toString()).toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) throw IOException("Резервная копия превышает 16 МБ")
        return bytes
    }

    fun export(context: Context, destination: OutputStream) {
        val document = locked { snapshot(stores(context, includeLive = false)) }
        destination.write(encoded(document, pretty = true))
    }

    fun saveToDownloads(context: Context): String =
        saveDocumentToDownloads(context, fileName(), MIME) { export(context, it) }

    private fun readDocument(input: InputStream): JSONObject {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            if (output.size() + size > MAX_BYTES) throw IOException("Резервная копия превышает 16 МБ")
            output.write(buffer, 0, size)
        }
        val parser = JSONTokener(output.toString("UTF-8").removePrefix("\uFEFF"))
        val root = try {
            parser.nextValue()
        } catch (error: StackOverflowError) {
            throw IOException("Некорректная структура файла резервной копии", error)
        }
        require(root is JSONObject && parser.nextClean() == '\u0000')
        require(root.opt("format") == FORMAT && root.opt("schema") == 1)
        return root
    }

    private fun checkedValue(value: Any, kind: Kind): Any = when (kind) {
        Kind.BOOLEAN -> value as Boolean
        Kind.INT -> (value as Number).also {
            require((it is Int || it is Long) && it.toLong() in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        }.toInt()
        Kind.LONG -> (value as Number).also { require(it is Int || it is Long) }.toLong()
        Kind.TEXT -> value as String
        Kind.ARRAY -> value as JSONArray
    }

    fun read(context: Context, input: InputStream): Backup {
        val document = readDocument(input)
        // Older backups can contain the retired allowlist. Keep the remaining settings restorable.
        document.getJSONObject("settings").remove("whitelist")
        for (store in stores(context, includeLive = false)) {
            val fields = document.getJSONObject(store.name)
            for (key in fields.keys()) {
                val kind = requireNotNull(store.fields[key])
                checkedValue(fields.get(key), kind)
            }
        }
        val fields = document.getJSONObject("journal")
        val entries = fields.optJSONArray("entries") ?: JSONArray()
        val reminders = fields.optJSONArray("reminders") ?: JSONArray()
        JournalStore.validateBackup(entries, reminders)
        return Backup(document, entries.length(), reminders.length())
    }

    private fun applyDocument(document: JSONObject, stores: List<Store>) {
        for (store in stores) {
            val fields = document.getJSONObject(store.name)
            val editor = store.prefs.edit()
            for ((key, kind) in store.fields) {
                if (!fields.has(key)) {
                    editor.remove(key)
                    continue
                }
                val value = checkedValue(fields.get(key), kind)
                when (kind) {
                    Kind.BOOLEAN -> editor.putBoolean(key, value as Boolean)
                    Kind.INT -> editor.putInt(key, value as Int)
                    Kind.LONG -> editor.putLong(key, value as Long)
                    Kind.TEXT -> editor.putString(key, value as String)
                    Kind.ARRAY -> editor.putString(key, value.toString())
                }
            }
            if (!editor.commit()) throw IOException("Не удалось сохранить данные приложения")
        }
    }

    private fun rollbackFile(context: Context) =
        AtomicFile(File(context.noBackupFilesDir, "backup-restore-rollback.json"))

    fun recover(context: Context) = locked {
        val rollback = rollbackFile(context)
        val previous = try {
            rollback.openRead().use(::readDocument)
        } catch (_: FileNotFoundException) {
            return@locked
        }
        applyDocument(previous, stores(context, includeLive = true))
        rollback.delete()
        generation++
    }

    fun restore(context: Context, backup: Backup) = locked {
        recover(context)
        val stores = stores(context, includeLive = true)
        val previous = snapshot(stores)
        val bytes = encoded(previous)
        val rollback = rollbackFile(context)
        val output = rollback.startWrite()
        try {
            output.write(bytes)
            output.flush()
            output.fd.sync()
            rollback.finishWrite(output)
            check(rollback.openRead().use { it.readBytes().contentEquals(bytes) })
        } catch (error: Exception) {
            rollback.failWrite(output)
            throw error
        }
        try {
            applyDocument(backup.content, stores)
            ElementShadow.migrateDate(context)
        } catch (error: Exception) {
            recover(context)
            throw error
        }
        rollback.delete()
        generation++
    }
}

internal fun saveDocumentToDownloads(
    context: Context, name: String, mime: String, write: (OutputStream) -> Unit
): String {
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: throw IOException("Не удалось создать файл в «Загрузках»")
    try {
        val output = resolver.openOutputStream(uri) ?: throw IOException("Не удалось открыть файл для записи")
        output.use(write)
        check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null, null) == 1)
    } catch (error: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        throw error
    }
    return name
}
