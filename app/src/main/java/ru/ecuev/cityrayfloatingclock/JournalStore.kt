package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

internal data class MaintenanceEntry(
    val id: String, val title: String, val dateMs: Long, val km: Long?, val hoursMs: Long?, val notes: String
)

internal enum class ReminderUnit(val label: String) {
    KM("Километры"), HOURS("Моточасы"), DATE("Дата")
}

internal enum class ReminderMatch(val label: String) {
    SINGLE("Одно условие"), ALL("Все условия (И)"), ANY("Любое условие (ИЛИ)")
}

internal data class ReminderCondition(val unit: ReminderUnit, val target: Long, val advance: Long) {
    fun met(readings: JournalReadings, today: Long): Boolean {
        val current = when (unit) {
            ReminderUnit.KM -> readings.km.takeUnless { readings.review != null }
            ReminderUnit.HOURS -> readings.hoursMs
            ReminderUnit.DATE -> today
        }
        return current != null && current >= target - advance
    }
}

internal data class MaintenanceReminder(
    val id: String, val title: String, val match: ReminderMatch, val conditions: List<ReminderCondition>,
    val completed: Boolean = false
) {
    fun due(readings: JournalReadings, today: Long = ReminderDate.today()): Boolean {
        if (completed || conditions.isEmpty()) return false
        return when (match) {
            ReminderMatch.SINGLE -> conditions.singleOrNull()?.met(readings, today) == true
            ReminderMatch.ALL -> conditions.all { it.met(readings, today) }
            ReminderMatch.ANY -> conditions.any { it.met(readings, today) }
        }
    }
}

// A calendar date stays the same when the head unit changes time zone.
internal object ReminderDate {
    private const val DAY_MILLIS = 86_400_000L
    private val utc = TimeZone.getTimeZone("UTC")

    fun fromParts(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance(utc).apply { clear(); set(year, month, day) }.timeInMillis / DAY_MILLIS

    fun today(now: Calendar = Calendar.getInstance()): Long =
        fromParts(now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH))

    fun calendar(day: Long): Calendar = Calendar.getInstance(utc).apply { timeInMillis = day * DAY_MILLIS }
}

internal data class JournalReadings(
    val km: Long?, val hoursMs: Long?, val review: String?,
    val distanceStatus: String, val engineStatus: String
)

internal data class EngineTimer(val limitMs: Long = 0L, val baselineMs: Long = 0L, val accumulatedMs: Long = 0L) {
    val active get() = limitMs > 0
    val workedMs get() = (accumulatedMs - baselineMs).coerceAtLeast(0L)
    val remainingMs get() = (limitMs - workedMs).coerceAtLeast(0L)
    val due get() = active && remainingMs == 0L
}

internal object JournalStore {
    private const val MILLIS_PER_HOUR = 3_600_000L
    private const val MAX_HOURS = 1_000_000L
    const val MAX_KM = 2_000_000L
    const val ENABLED_KEY = "journalEnabled"

    fun enabled(c: Context) = Prefs.boolean(c, ENABLED_KEY, true)

    fun prefs(c: Context) = c.getSharedPreferences("maintenance_journal", Context.MODE_PRIVATE)

    fun monitorWanted(c: Context) = enabled(c) && prefs(c).getBoolean("monitor", false)
    @Synchronized
    fun setMonitorWanted(c: Context, wanted: Boolean) = prefs(c).edit().putBoolean("monitor", wanted).commit()
    fun accumulatedEngineMs(c: Context) = prefs(c).getLong("engineAccumulated", 0)

    fun engineTimer(c: Context): EngineTimer {
        val values = prefs(c).all
        return EngineTimer(values["engineTimerLimit"] as? Long ?: 0L,
            values["engineTimerBaseline"] as? Long ?: 0L, values["engineAccumulated"] as? Long ?: 0L)
    }

    @Synchronized
    fun startEngineTimer(c: Context, limitMs: Long): Boolean {
        if (!enabled(c) || limitMs <= 0L) return false
        val baseline = accumulatedEngineMs(c)
        val saved = prefs(c).edit().putLong("engineTimerLimit", limitMs)
            .putLong("engineTimerBaseline", baseline).putBoolean("monitor", true).commit()
        if (saved) DiagnosticLog.record(c, "engine_timer", "started", "limit_ms=$limitMs baseline_ms=$baseline")
        return saved
    }

    @Synchronized
    fun clearEngineTimer(c: Context): Boolean {
        val saved = prefs(c).edit().remove("engineTimerLimit").remove("engineTimerBaseline").commit()
        if (saved) DiagnosticLog.record(c, "engine_timer", "cleared")
        return saved
    }

    @Synchronized
    fun saveEngineSample(c: Context, state: EngineHoursEngine.State, raw: Int, error: String, readMs: Long) {
        if (!monitorWanted(c)) return
        // A prior service instance can finish a save while a replacement is starting.
        state.accumulatedMs = maxOf(state.accumulatedMs, accumulatedEngineMs(c))
        val trace = DiagnosticLog.enabled(c)
        val previousElapsed = state.lastElapsedMs
        val previousMode = state.lastMode
        val before = state.accumulatedMs
        val gaps = state.gaps
        val elapsed = SystemClock.elapsedRealtime()
        val mode = EngineHoursEngine.modeFromSpeed(raw)
        EngineHoursEngine.accept(state, mode, elapsed)
        val counted = state.accumulatedMs - before
        val journal = prefs(c)
        journal.edit().putLong("engineAccumulated", state.accumulatedMs)
            .putLong("engineElapsed", elapsed).putLong("engineReadAt", System.currentTimeMillis())
            .putInt("engineRaw", raw).putString("engineError", error).apply()
        if (trace) {
            val gap = if (previousElapsed >= 0) (elapsed - previousElapsed).toString() else "NA"
            val decision = when {
                previousElapsed < 0 -> "first_sample"
                state.gaps > gaps -> if (elapsed - previousElapsed !in 0..EngineHoursEngine.MAX_SAMPLE_GAP_MS) "time_gap" else "signal_gap"
                counted > 0 -> "counted"
                previousMode == EngineHoursEngine.RUN || mode == EngineHoursEngine.RUN -> "run_transition"
                else -> "stopped"
            }
            val base = journal.getLong("baselineHoursMs", -1L)
            val baseAt = journal.getLong("baselineAccumulated", 0L)
            val displayed = if (base >= 0) base + (state.accumulatedMs - baseAt).coerceAtLeast(0L) else -1L
            val timerLimit = journal.getLong("engineTimerLimit", 0L)
            val timerBase = journal.getLong("engineTimerBaseline", 0L)
            val timer = EngineTimer(timerLimit, timerBase, state.accumulatedMs)
            DiagnosticLog.record(c, "engine", decision,
                "elapsed_ms=$elapsed gap_ms=$gap read_ms=$readMs rpm_raw=$raw mode=$previousMode->$mode " +
                "credited_ms=$counted accumulated_ms=${state.accumulatedMs} gaps=${state.gaps} " +
                "base_ms=$base base_at_ms=$baseAt displayed_ms=$displayed " +
                "timer_worked_ms=${if (timer.active) timer.workedMs else 0L} timer_limit_ms=$timerLimit source=${HidlProbe.SOURCE}" +
                if (error.isEmpty()) "" else " error=$error")
            if (timer.due && before - timerBase < timerLimit) {
                DiagnosticLog.record(c, "engine_timer", "expired", "limit_ms=$timerLimit worked_ms=${timer.workedMs}")
            }
        }
    }

    @Synchronized
    fun setEngineHours(c: Context, millis: Long): Boolean {
        val baseline = accumulatedEngineMs(c)
        val saved = prefs(c).edit().putLong("baselineHoursMs", millis)
            .putLong("baselineAccumulated", baseline).commit()
        DiagnosticLog.record(c, "engine", if (saved) "baseline_saved" else "baseline_save_failed",
            "entered_ms=$millis accumulated_ms=$baseline")
        return saved
    }

    fun readings(c: Context): JournalReadings {
        val distance = MileageStore.get(c)
        val engine = prefs(c).all
        val accumulated = engine["engineAccumulated"] as? Long ?: 0L
        val error = engine["engineError"] as? String
        val base = engine["baselineHoursMs"] as? Long
        val baseAccumulated = engine["baselineAccumulated"] as? Long ?: 0L
        val raw = engine["engineRaw"] as? Int ?: -1
        val elapsed = engine["engineElapsed"] as? Long ?: -1L
        val readAt = engine["engineReadAt"] as? Long ?: 0L
        val now = System.currentTimeMillis()
        val fresh = SystemClock.elapsedRealtime() - elapsed in 0L..3_000L && now - readAt in 0L..3_000L
        val distanceStatus = when {
            !JournalMonitor.running -> {
                val freshSample = now - distance.lastReadAt in 0L..60_000L && distance.lastRawValid
                if (freshSample) "Учёт выключен · До ТО осталось ${distance.lastRaw} км" else "Учёт выключен"
            }
            distance.lastReadAt == 0L -> "Ожидание показания"
            now - distance.lastReadAt !in 0L..60_000L -> "Нет свежего показания"
            !distance.lastRawValid -> "Чтение недоступно" + distance.details.take(240).let { if (it.isBlank()) "" else " · $it" }
            distance.lastRaw == 0 -> "Остаток до ТО равен нулю"
            else -> "До ТО осталось ${distance.lastRaw} км"
        }
        val engineStatus = when {
            !JournalMonitor.running -> "Учёт выключен"
            !fresh -> "Нет свежего сигнала двигателя"
            raw < 0 -> "Сигнал двигателя недоступен" + error.orEmpty().take(240).let { if (it.isBlank()) "" else " · $it" }
            raw == 0 -> "Двигатель остановлен"
            else -> "Двигатель работает"
        }
        return JournalReadings(
            distance.state.totalKm.takeIf { distance.state.calibrated },
            base?.plus((accumulated - baseAccumulated).coerceAtLeast(0L)),
            distance.state.reviewReason.takeIf { distance.state.reviewRequired },
            distanceStatus, engineStatus
        )
    }

    fun hasDueReminder(c: Context, readings: JournalReadings, reminders: List<MaintenanceReminder>): Boolean {
        val today = ReminderDate.today()
        return engineTimer(c).due || reminders.any { it.due(readings, today) }
    }

    fun parseKm(value: String) = value.trim().toLongOrNull()?.takeIf { it in 0..MAX_KM }

    fun parseHours(value: String): Long? {
        val fields = value.trim().split(':')
        if (fields.size > 3 || fields.any { it.isEmpty() || it.any { ch -> ch !in '0'..'9' } }) return null
        val hours = fields[0].toLongOrNull()?.takeIf { it <= MAX_HOURS } ?: return null
        val minutes = if (fields.size > 1) fields[1].toLongOrNull()?.takeIf { it < 60 } ?: return null else 0L
        val seconds = if (fields.size > 2) fields[2].toLongOrNull()?.takeIf { it < 60 } ?: return null else 0L
        return hours * MILLIS_PER_HOUR + minutes * 60_000L + seconds * 1_000L
    }

    fun formatHoursMinutes(value: Long): String =
        String.format(Locale.ROOT, "%d:%02d", value / MILLIS_PER_HOUR, value / 60_000 % 60)

    fun parseReminderHours(value: String): Long? =
        value.trim().takeIf { it.count { ch -> ch == ':' } <= 1 }?.let(::parseHours)

    fun formatHours(value: Long): String = String.format(Locale.ROOT, "%d:%02d:%02d",
        value / MILLIS_PER_HOUR, value / 60_000 % 60, value / 1_000 % 60)

    fun entries(c: Context): List<MaintenanceEntry> = objects(c, "entries").map(::readEntry).sortedByDescending { it.dateMs }

    private fun readEntry(it: JSONObject) =
        MaintenanceEntry(it.getString("id"), it.getString("title"), it.getLong("date"),
            it.optLong("km", -1).takeIf { n -> n >= 0 },
            it.optLong("hours", -1).takeIf { n -> n >= 0 }, it.optString("notes"))

    fun reminders(c: Context): List<MaintenanceReminder> = objects(c, "reminders").map(::readReminder)

    fun exportExcel(context: Context, destination: OutputStream) {
        val (entries, reminders) = synchronized(this) { entries(context) to reminders(context) }
        JournalWorkbook.write(destination, entries, reminders)
    }

    private fun readReminder(item: JSONObject): MaintenanceReminder {
        val list = item.optJSONArray("conditions")
        val conditions = if (list == null) listOf(readCondition(item))
            else List(list.length()) { readCondition(list.getJSONObject(it)) }
        return MaintenanceReminder(item.getString("id"), item.getString("title"),
            ReminderMatch.valueOf(item.optString("match", ReminderMatch.SINGLE.name)),
            conditions, item.optBoolean("completed"))
    }

    fun validateBackup(entries: JSONArray, reminders: JSONArray) {
        val entryIds = HashSet<String>()
        for (index in 0 until entries.length()) {
            val entry = readEntry(entries.getJSONObject(index))
            require(entry.id.isNotEmpty() && entryIds.add(entry.id))
        }
        val reminderIds = HashSet<String>()
        for (index in 0 until reminders.length()) {
            val reminder = readReminder(reminders.getJSONObject(index))
            val conditions = reminder.conditions
            require(reminder.id.isNotEmpty() && reminderIds.add(reminder.id))
            require(conditions.size in 1..3 && conditions.distinctBy { it.unit }.size == conditions.size)
            require((conditions.size == 1) == (reminder.match == ReminderMatch.SINGLE))
        }
    }

    private fun readCondition(item: JSONObject) = ReminderCondition(ReminderUnit.valueOf(item.getString("unit")),
        item.getLong("target"), item.getLong("advance"))

    private fun conditionJson(condition: ReminderCondition) =
        JSONObject().put("unit", condition.unit.name).put("target", condition.target).put("advance", condition.advance)

    fun putEntry(c: Context, entry: MaintenanceEntry): Boolean = replace(c, "entries", entry.id,
        JSONObject().put("id", entry.id).put("title", entry.title).put("date", entry.dateMs)
            .put("km", entry.km).put("hours", entry.hoursMs).put("notes", entry.notes))

    fun putReminder(c: Context, reminder: MaintenanceReminder): Boolean {
        val item = if (reminder.match == ReminderMatch.SINGLE) conditionJson(reminder.conditions.single())
            else JSONObject().put("match", reminder.match.name).put("conditions",
                JSONArray().apply { reminder.conditions.forEach { put(conditionJson(it)) } })
        return replace(c, "reminders", reminder.id,
            item.put("id", reminder.id).put("title", reminder.title).put("completed", reminder.completed))
    }

    fun deleteEntry(c: Context, id: String) = replace(c, "entries", id, null)
    fun deleteReminder(c: Context, id: String) = replace(c, "reminders", id, null)

    private fun objects(c: Context, key: String): List<JSONObject> {
        val array = JSONArray(prefs(c).getString(key, "[]") ?: "[]")
        return List(array.length()) { array.getJSONObject(it) }
    }

    @Synchronized
    private fun replace(c: Context, key: String, id: String, item: JSONObject?): Boolean {
        val result = JSONArray()
        // Replace an edit in place so ordering stays consistent for entries on the same date.
        var found = false
        for (saved in objects(c, key)) {
            if (saved.getString("id") != id) result.put(saved)
            else {
                found = true
                if (item != null) result.put(item)
            }
        }
        if (!found && item != null) result.put(item)
        return prefs(c).edit().putString(key, result.toString()).commit()
    }
}
