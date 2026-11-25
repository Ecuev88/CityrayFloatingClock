package ru.ecuev.cityrayfloatingclock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log

internal class JournalMonitor : Service() {
    companion object {
        @Volatile var running = false
            private set

        private val distanceWorker by lazy {
            Handler(HandlerThread("CityrayJournal-distance").apply { start() }.looper)
        }
        private var activeMonitor: JournalMonitor? = null

        fun calibrate(context: Context, km: Long, onComplete: (String?) -> Unit) {
            val app = context.applicationContext
            val monitor = activeMonitor
            val generation = ClockBackup.generation
            val main = Handler(Looper.getMainLooper())
            // Keep reading and saving in the same queue as regular polling.
            distanceWorker.post {
                val started = SystemClock.elapsedRealtime()
                var sample: MaintenanceClient.Sample? = null
                val problem = try {
                    if (!JournalStore.enabled(app)) {
                        main.post { onComplete("Журнал ТО отключён") }
                        return@post
                    }
                    val owner = monitor?.takeUnless { it.closed }
                    val reading = if (owner != null) {
                        owner.readMileage()
                    } else {
                        val client = MaintenanceClient(app)
                        try {
                            client.read()
                        } finally {
                            client.close()
                        }
                    }
                    sample = reading
                    synchronized(MileageStore.LOCK) {
                        when {
                            generation != ClockBackup.generation -> "Восстановлена резервная копия. Повторите настройку пробега"
                            !JournalStore.enabled(app) -> "Журнал ТО отключён"
                            else -> MileageStore.calibrate(app, km, reading)
                        }
                    }
                } catch (error: Throwable) {
                    if (error is VirtualMachineError || error is ThreadDeath) throw error
                    DiagnosticLog.record(app, "mileage", "calibration_error", "${error.javaClass.simpleName}: ${error.message}")
                    Log.w("CityrayJournal", "Calibration read failed", error)
                    "Не удалось считать остаток до ТО с ГУ. Повторите попытку"
                }
                if (DiagnosticLog.enabled(app)) {
                    DiagnosticLog.record(app, "mileage", if (problem == null) "calibrated" else "calibration_failed",
                        "entered_km=$km read_ms=${SystemClock.elapsedRealtime() - started} " +
                        "raw_remaining_km=${sample?.remainder} interval_km=${sample?.intervalKm} " +
                        "source=${sample?.source} problem=${problem.orEmpty()} detail=${sample?.detail}")
                }
                main.post { onComplete(problem) }
            }
        }

        fun start(context: Context): Boolean = try {
            val intent = Intent(context, JournalMonitor::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
            true
        } catch (error: RuntimeException) {
            DiagnosticLog.record(context, "journal", "monitor_start_failed", error.javaClass.simpleName)
            Log.w("CityrayJournal", "Monitor could not start", error)
            false
        }
    }

    private val hoursThread = HandlerThread("CityrayJournal-hours")
    private lateinit var hoursWorker: Handler
    private var reader: MaintenanceClient? = null
    private var vehicle: Any? = null
    private var engine = EngineHoursEngine.State()
    private var engineGeneration = ClockBackup.generation
    @Volatile private var closed = false
    private var lastDistanceRead = -1L

    private fun logDistance(sample: MaintenanceClient.Sample, measurement: MileageStore.Measurement, elapsed: Long,
                            readMs: Long, gapMs: Long) {
        if (!DiagnosticLog.enabled(this)) return
        val before = measurement.before
        val after = measurement.after
        DiagnosticLog.record(this, "mileage", measurement.event,
            "elapsed_ms=$elapsed gap_ms=$gapMs read_ms=$readMs raw_remaining_km=${sample.remainder} " +
            "valid=${sample.valid()} measured_interval_km=${sample.intervalKm} source=${sample.source} " +
            "total_km=${before.totalKm}->${after.totalKm} credited_km=${measurement.addedKm} " +
            "reference_km=${before.previousRemaining}->${after.previousRemaining} " +
            "interval_km=${before.intervalKm}->${after.intervalKm} " +
            "reset_candidate=${before.pendingHigh}->${after.pendingHigh} " +
            "last_accepted_utc_ms=${before.lastAcceptedAtMs}->${after.lastAcceptedAtMs} " +
            "calibrated=${after.calibrated} review=${after.reviewRequired} saved=${measurement.saved} " +
            "reason=${measurement.explanation} detail=${sample.detail}")
    }

    private fun readMileage(): MaintenanceClient.Sample =
        (reader ?: MaintenanceClient(this).also { reader = it }).read()

    private val distancePoll = object : Runnable {
        override fun run() {
            if (closed || !JournalStore.monitorWanted(this@JournalMonitor)) return
            val generation = ClockBackup.generation
            val service = this@JournalMonitor
            val elapsed = SystemClock.elapsedRealtime()
            val gap = if (lastDistanceRead >= 0L) elapsed - lastDistanceRead else -1L
            lastDistanceRead = elapsed
            try {
                val sample = readMileage()
                val measurement = synchronized(MileageStore.LOCK) {
                    if (!closed && generation == ClockBackup.generation && JournalStore.monitorWanted(service)) {
                        MileageStore.sample(service, sample)
                    } else null
                }
                if (measurement != null) {
                    logDistance(sample, measurement, elapsed, SystemClock.elapsedRealtime() - elapsed, gap)
                }
            } catch (error: Throwable) {
                if (error is VirtualMachineError || error is ThreadDeath) throw error
                if (!closed && JournalStore.monitorWanted(service)) {
                    val reason = "${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                    synchronized(MileageStore.LOCK) {
                        if (!closed && generation == ClockBackup.generation) MileageStore.failure(service, reason)
                    }
                    DiagnosticLog.record(service, "mileage", "read_error",
                        "elapsed_ms=$elapsed gap_ms=$gap read_ms=${SystemClock.elapsedRealtime() - elapsed} error=$reason")
                }
                reader?.close()
                reader = null
            }
            if (!closed && JournalStore.monitorWanted(service)) {
                distanceWorker.postDelayed(this, 15_000L)
            }
        }
    }

    private val hoursPoll = object : Runnable {
        override fun run() {
            if (closed || !JournalStore.monitorWanted(this@JournalMonitor)) return
            val generation = ClockBackup.generation
            val started = SystemClock.uptimeMillis()
            val readStarted = SystemClock.elapsedRealtime()
            var raw = -1
            var failure = ""
            try {
                val source = vehicle ?: HidlProbe.obtain().also { vehicle = it }
                raw = HidlProbe.readEngineSpeed(source)
            } catch (error: Throwable) {
                // Reflection in the OEM API can propagate checked exceptions and linkage errors.
                if (error is VirtualMachineError || error is ThreadDeath) throw error
                vehicle = null
                failure = error.message ?: error.javaClass.simpleName
            }
            if (!closed) {
                synchronized(JournalStore) {
                    val service = this@JournalMonitor
                    if (!closed && generation == ClockBackup.generation) {
                        if (engineGeneration != generation) {
                            engine = EngineHoursEngine.State()
                            engine.accumulatedMs = JournalStore.accumulatedEngineMs(service)
                            engineGeneration = generation
                        }
                        JournalStore.saveEngineSample(service, engine, raw, failure,
                            SystemClock.elapsedRealtime() - readStarted)
                    }
                }
                hoursWorker.postAtTime(this, started + 1_000L)
            }
        }
    }

    private val wake = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SCREEN_ON || !running) return
            DiagnosticLog.record(context, "journal", "screen_on_poll", "elapsed_ms=${SystemClock.elapsedRealtime()}")
            distanceWorker.post {
                distanceWorker.removeCallbacks(distancePoll)
                distancePoll.run()
            }
            hoursWorker.post {
                hoursWorker.removeCallbacks(hoursPoll)
                hoursPoll.run()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        hoursThread.start()
        hoursWorker = Handler(hoursThread.looper)
        engine.accumulatedMs = JournalStore.accumulatedEngineMs(this)
        registerReceiver(wake, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = "maintenance_monitor"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "Учёт пробега и моточасов", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(this, 22, MainActivity.journalIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
            else Notification.Builder(this)
        startForeground(22, notification.setSmallIcon(R.drawable.ic_stat_clock)
            .setContentTitle("Cityray · журнал обслуживания")
            .setContentText("Учёт пробега и моточасов")
            .setContentIntent(open).setOngoing(true).build())
        if (!JournalStore.monitorWanted(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            activeMonitor = this
            DiagnosticLog.record(this, "journal", "monitor_started")
            distanceWorker.post(distancePoll)
            hoursWorker.post(hoursPoll)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        closed = true
        DiagnosticLog.record(this, "journal", "monitor_stopped")
        if (activeMonitor === this) {
            activeMonitor = null
            running = false
        }
        unregisterReceiver(wake)
        distanceWorker.removeCallbacks(distancePoll)
        distanceWorker.post {
            reader?.close()
            reader = null
        }
        hoursWorker.removeCallbacksAndMessages(null)
        hoursThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
