package ru.ecuev.cityrayfloatingclock

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper

class ClockWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ClockWidgets.ACTION_MINUTE) ClockWidgets.refresh(context)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ClockWidgets.refresh(context, invalidate = true)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        ClockWidgets.refresh(context, invalidate = true)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        ClockWidgets.refresh(context, invalidate = true)
    }

    override fun onDisabled(context: Context) {
        ClockWidgets.refresh(context, invalidate = true)
    }
}

internal object ClockWidgets {
    const val ACTION_MINUTE = "ru.ecuev.cityrayfloatingclock.WIDGET_MINUTE"
    private var instance: Controller? = null

    fun setup(context: Context) {
        refresh(context)
    }

    fun refresh(context: Context, invalidate: Boolean = false) {
        val controller = instance ?: Controller(context.applicationContext).also { instance = it }
        controller.request(invalidate)
    }

    private class Controller(private val context: Context) {
        private val manager = AppWidgetManager.getInstance(context)
        private val component = ComponentName(context, ClockWidgetProvider::class.java)
        private val alarms = context.getSystemService(AlarmManager::class.java)
        private val tick by lazy {
            PendingIntent.getBroadcast(context, 0, Intent(context, ClockWidgetProvider::class.java)
                .setAction(ACTION_MINUTE), PendingIntent.FLAG_IMMUTABLE)
        }
        private val main = Handler(Looper.getMainLooper())
        private var observing = false
        private var nextMinute = 0L
        private var reminders: List<MaintenanceReminder> = emptyList()
        private val displayed = mutableMapOf<Int, Frame>()
        private var styleRevision = 0L
        private val draw = Runnable { update() }
        private val clockKeys = setOf("font", "opacity", "shadowColor", "shadowRadius", SHADOW_WIDTH, "shadowX", "shadowY",
            JournalStore.ENABLED_KEY, ClockWidgetSettings.SHOW_DATE, ClockWidgetSettings.DATE_POSITION,
            ClockWidgetSettings.TIME_SIZE, ClockWidgetSettings.DATE_SIZE, ClockWidgetSettings.TEXT_COLOR)
        private val journalKeys = setOf("reminders", "engineAccumulated", "engineTimerLimit",
            "engineTimerBaseline", "baselineHoursMs", "baselineAccumulated")
        private val mileageKeys = setOf("calibrated", "totalKm", "reviewRequired", "reviewReason")
        private val styleChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in clockKeys || key.startsWith("journalIndicator.") || key.startsWith(ElementShadow.WIDGET)) request(invalidate = true)
        }
        private val journalChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "reminders") reminders = JournalStore.reminders(context)
            if (key == null || key in journalKeys) request()
        }
        private val mileageChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in mileageKeys) request()
        }
        private val systemChanges = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                request(invalidate = intent.action == Intent.ACTION_CONFIGURATION_CHANGED)
            }
        }

        private data class Frame(
            val labels: ClockText, val review: Boolean, val due: Boolean,
            val engineDue: Boolean, val width: Int, val height: Int, val style: Long
        )

        private var queued = false

        fun request(invalidate: Boolean = false) {
            if (invalidate) styleRevision++
            if (queued) return
            queued = true
            main.post(draw)
        }

        private fun update() {
            queued = false
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) {
                stop()
                return
            }
            if (!observing) start()
            schedule()
            displayed.keys.retainAll(ids.toSet())
            val labels = ClockText.read()
            val journalEnabled = JournalStore.enabled(context)
            val readings = if (journalEnabled) JournalStore.readings(context) else null
            val review = readings?.review != null
            val due = readings != null && JournalStore.hasDueReminder(context, readings, reminders)
            val engineDue = journalEnabled && JournalStore.engineTimer(context).due
            var visual: ClockWidgetVisual? = null
            for (id in ids) {
                val (width, height) = dimensions(manager.getAppWidgetOptions(id))
                val frame = Frame(labels, review, due, engineDue, width, height, styleRevision)
                if (displayed[id] == frame) continue
                val view = visual ?: ClockWidgetVisual(context, labels, ClockWidgetSettings.read(context), review, due)
                    .also { visual = it }
                try {
                    val views = view.views(width, height) { symbol ->
                        val destination = when {
                            symbol == null -> JournalDestination.OVERVIEW
                            symbol == JournalSymbol.REMINDERS && engineDue -> JournalDestination.ENGINE_TIMER
                            else -> symbol.destination
                        }
                        tap(id, destination, journalEnabled)
                    }
                    manager.updateAppWidget(id, views)
                    displayed[id] = frame
                } catch (error: RuntimeException) {
                    android.util.Log.w("CityrayWidget", "Could not update widget $id", error)
                }
            }
        }

        private fun start() {
            observing = true
            reminders = JournalStore.reminders(context)
            Prefs.storage(context).registerOnSharedPreferenceChangeListener(styleChanges)
            JournalStore.prefs(context).registerOnSharedPreferenceChangeListener(journalChanges)
            MileageStore.prefs(context).registerOnSharedPreferenceChangeListener(mileageChanges)
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(systemChanges, filter, Context.RECEIVER_NOT_EXPORTED)
            else context.registerReceiver(systemChanges, filter)
        }

        private fun stop() {
            if (!observing) return
            observing = false
            Prefs.storage(context).unregisterOnSharedPreferenceChangeListener(styleChanges)
            JournalStore.prefs(context).unregisterOnSharedPreferenceChangeListener(journalChanges)
            MileageStore.prefs(context).unregisterOnSharedPreferenceChangeListener(mileageChanges)
            context.unregisterReceiver(systemChanges)
            alarms.cancel(tick)
            nextMinute = 0L
            displayed.clear()
        }

        private fun schedule() {
            val now = System.currentTimeMillis()
            val next = (now / 60_000L + 1L) * 60_000L
            if (nextMinute == next) return
            try {
                alarms.setExact(AlarmManager.RTC, next, tick)
            } catch (_: SecurityException) {
                alarms.set(AlarmManager.RTC, next, tick)
            }
            nextMinute = next
        }

        private fun dimensions(options: Bundle): Pair<Int, Int> {
            val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val widthKey = if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH
            val heightKey = if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT
            val width = options.getInt(widthKey).takeIf { it > 0 } ?: 180
            val height = options.getInt(heightKey).takeIf { it > 0 } ?: 42
            return (width - 2).coerceAtLeast(1) to (height - 2).coerceAtLeast(1)
        }

        private fun tap(id: Int, destination: JournalDestination, enabled: Boolean): PendingIntent {
            val intent = if (enabled) WidgetJournalActivity.intent(context, destination)
            else Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(context, id * 4 + destination.ordinal, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
