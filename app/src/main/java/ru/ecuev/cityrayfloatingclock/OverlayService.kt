package ru.ecuev.cityrayfloatingclock

import android.app.*
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.*

class OverlayService : Service() {
    companion object {
        private const val CLOCK_NOTIFICATION_ID = 11
        const val ACTION_SHOW = "ru.ecuev.cityrayfloatingclock.SHOW"
        const val ACTION_UPDATE = "ru.ecuev.cityrayfloatingclock.UPDATE"
        const val ACTION_HIDE = "ru.ecuev.cityrayfloatingclock.HIDE"
        internal const val ACTION_START_SCREEN_CONTRAST = "ru.ecuev.cityrayfloatingclock.START_SCREEN_CONTRAST"
        internal const val EXTRA_CAPTURE_DATA = "captureData"
        internal var screenCaptureActive = false
            private set
        internal var screenLuminance: Float? = null
            private set
        internal var screenDarkText: Boolean? = null
            private set
        internal var onScreenContrastChanged: (() -> Unit)? = null
        internal var onIndicatorStatesChanged: (() -> Unit)? = null
        internal var onDisplayStateChanged: (() -> Unit)? = null
        internal var displayVisibility = OverlayVisibility.CLOCK_AND_INDICATORS
            private set
        internal var indicatorsVisible = false
            private set
        internal var indicatorStates: Map<Indicator, SignalState> = emptyMap()
            private set
        @Volatile var isActive = false
            private set
    }
    private lateinit var wm: WindowManager
    private var panel: LinearLayout? = null
    private var clockFace: LinearLayout? = null
    private data class TapStrip(
        val view: View, val params: WindowManager.LayoutParams, var borderShown: Boolean
    )
    private val tapStrips = mutableMapOf<View, TapStrip>()
    private val tapScreenPosition = IntArray(2)
    private val tapDisplayFrame = Rect()
    private val tapDisplaySize = Point()
    private var time: TextView? = null
    private var date: TextView? = null
    private var weekday: TextView? = null
    private class IndicatorWindow(
        val view: View, val layout: WindowManager.LayoutParams, val keys: IndicatorPosition.Keys
    ) {
        var size = Point()
        var dragging = false
    }
    private val indicatorWindows = linkedMapOf<IndicatorPosition.Keys, IndicatorWindow>()
    private val signalIcons = linkedMapOf<Indicator, IndicatorIcon>()
    private val temperatureBadges = linkedMapOf<TemperatureKind, TemperatureBadge>()
    private var temperatureValues = emptyMap<TemperatureKind, Int>()
    private val temperatureMonitor by lazy { TemperatureMonitor(this) { values ->
        temperatureValues = values
        updateTemperatures()
    } }
    private var mediaStrip: MediaStrip? = null
    private var mediaEngine: ClockMediaEngine? = null
    private var lastMediaFailureAt = -60_000L
    private val whitelistMonitor = WhitelistMonitor(this) { suspected ->
        signalIcons[Indicator.WIFI]?.setWhitelistSuspected(suspected)
    }
    private var preferences: SharedPreferences? = null
    private val featureChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == MediaStripSettings.ENABLED || key == WhitelistMonitor.ENABLED || key == Indicator.WIFI.visibilityKey) {
            if (clockWindowReady) {
                syncMediaStrip()
                syncWhitelistMonitor()
            }
        }
    }
    private val journalBadges = linkedMapOf<JournalSymbol, JournalBadge>()
    private var reminderList = emptyList<MaintenanceReminder>()
    private var reminderPrefs: SharedPreferences? = null
    private val reminderChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "reminders") reminderList = JournalStore.reminders(this)
    }
    private lateinit var lp: WindowManager.LayoutParams
    private val indicatorDisplaySize = Point()
    private val clockPrefs by lazy { Prefs.storage(this) }
    private val handler = Handler(Looper.getMainLooper())
    private val quickJournal by lazy {
        QuickJournal(this) { startActivity(MainActivity.journalIntent(this)) }
    }
    private val contrast by lazy { WallpaperContrast(this, ::applyColors) }
    private lateinit var clockNotification: Notification
    private var recoveryActionShown = false
    private var clockWindowReady = false
    private var autoRestoreAttempted = false
    private val autoRestoreContrast = Runnable {
        if (clockWindowReady && !autoRestoreAttempted && ScreenContrastRestoreActivity.canRestore(this)) {
            autoRestoreAttempted = true
            try {
                startActivity(Intent(this, ScreenContrastRestoreActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                DiagnosticLog.record(this, "contrast", "auto_restore_requested")
            } catch (error: RuntimeException) {
                DiagnosticLog.record(this, "contrast", "auto_restore_launch_failed", error.javaClass.simpleName)
            }
        }
    }
    private var screenContrast: ScreenContrast? = null
    private var contrastSampleView: View? = null
    private var foregroundType: Int? = null
    private var gpsForeground = false
    private val indicatorMonitor by lazy {
        IndicatorMonitor(this) { states ->
            indicatorStates = states
            updateIndicators()
            onIndicatorStatesChanged?.invoke()
        }
    }
    private val screenSize = Point()
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val screenTick = object : Runnable {
        override fun run() {
            val capture = screenContrast ?: return
            val view = if (power.isInteractive) {
                clockFace.visibleForContrast()
                    ?: visibleIndicator()
            } else null
            view?.display?.getRealSize(screenSize)
            try {
                if (view !== contrastSampleView) {
                    contrastSampleView = view
                    capture.invalidateMask()
                }
                capture.update(view, screenSize)
            } catch (error: RuntimeException) {
                DiagnosticLog.record(this@OverlayService, "contrast", "update_failed", error.javaClass.simpleName)
                android.util.Log.w("CityrayContrast", "Cannot update screen capture", error)
                stopScreenContrast()
            }
            if (screenContrast != null) handler.postDelayed(this, 250L)
        }
    }
    private fun View?.visibleForContrast(): View? = this?.takeIf { it.isShown && it.isAttachedToWindow }

    private fun visibleIndicator() =
        indicatorWindows.values.firstNotNullOfOrNull { it.view.visibleForContrast() }

    private fun windowsNeedAttach() = panel?.parent == null || indicatorWindows.values.any { it.view.parent == null }

    private var receiverRegistered = false
    private var screenReceiverRegistered = false
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                DiagnosticLog.record(this@OverlayService, "overlay", "screen_off")
                handler.removeCallbacks(autoRestoreContrast)
                autoRestoreAttempted = false
                quickJournal.dismiss()
                removeTapStrips()
                stopMediaStrip()
                whitelistMonitor.stop()
                refreshIndicators()
            }
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                syncMediaStrip()
                syncWhitelistMonitor()
                scheduleContrastRestore()
            }
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                if (!Prefs.boolean(this@OverlayService, "overlayEnabled", true)) return
                RecoveryLog.record(this@OverlayService, "SCREEN_ON")
                contrast.refresh()
                handler.post {
                    if (windowsNeedAttach()) {
                        quickJournal.dismiss()
                        show()
                    } else {
                        updateTime()
                        updateVisibility()
                    }
                    syncMediaStrip()
                    refreshIndicators()
                    scheduleContrastRestore()
                }
            }
        }
    }
    private var lastPackage: String? = null
    private val tick = object : Runnable {
        override fun run() {
            updateTime()
            updateJournalIndicators()
            val mediaWanted = clockWindowReady && power.isInteractive && MediaStripSettings.enabled(this@OverlayService)
            if (mediaWanted != (mediaStrip != null)) syncMediaStrip()
            refreshIndicators()
            updateIndicatorPositions()
            updateVisibility()
            if (panel != null) handler.postDelayed(this, 1500L)
        }
    }
    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_UPDATE) {
                updatePosition()
                applyStyle()
                updateVisibility()
                refreshIndicators(retryGps = true)
                refreshContrastRecovery()
            }
        }
    }
    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.record(this, "overlay", "service_created")
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val channel = NotificationChannel("clock", "Плавающие часы", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        clockNotification = buildClockNotification(recovery = false)
        setForegroundType()
        registerReceiver(changes, IntentFilter(ACTION_UPDATE))
        receiverRegistered = true
        try {
            registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_ON).apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            })
            screenReceiverRegistered = true
        } catch (_: Exception) { }
        reminderList = JournalStore.reminders(this)
        reminderPrefs = JournalStore.prefs(this).also {
            it.registerOnSharedPreferenceChangeListener(reminderChanges)
        }
        preferences = clockPrefs.also { it.registerOnSharedPreferenceChangeListener(featureChanges) }
        isActive = true
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HIDE) { stopSelf(); return START_NOT_STICKY }
        if (!Prefs.boolean(this, "overlayEnabled", true) || !Settings.canDrawOverlays(this)) {
            stopSelf(); return START_NOT_STICKY
        }
        val needsWindow = windowsNeedAttach()
        if (needsWindow) {
            quickJournal.dismiss()
            show()
        } else {
            applyStyle()
            updateVisibility()
        }
        refreshIndicators(retryGps = true)
        if (clockWindowReady && !screenCaptureActive && intent?.action == ACTION_START_SCREEN_CONTRAST &&
            ScreenContrastPreference.enabled(this)
        ) {
            @Suppress("DEPRECATION")
            val captureData = intent.getParcelableExtra<Intent>(EXTRA_CAPTURE_DATA)
            if (captureData != null) startScreenContrast(captureData)
        }
        if (needsWindow) scheduleContrastRestore()
        refreshContrastRecovery()
        return START_STICKY
    }

    private fun scheduleContrastRestore() {
        if (autoRestoreAttempted || !ScreenContrastPreference.needsConsent(this, screenCaptureActive)) return
        handler.removeCallbacks(autoRestoreContrast)
        // Wait for the head unit's screen and launcher to settle after boot or wake.
        handler.postDelayed(autoRestoreContrast, 1500L)
    }

    private fun buildClockNotification(recovery: Boolean): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val builder = Notification.Builder(this, "clock")
            .setContentTitle("Cityray Floating Clock")
            .setContentText(if (recovery) "Автоконтраст по экрану прерван" else "Часы работают поверх приложений")
            .setSmallIcon(R.drawable.ic_stat_clock).setContentIntent(openApp)
            .setOnlyAlertOnce(true).setOngoing(true)
        if (recovery) {
            val intent = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_RESTORE_CONTRAST)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val restore = PendingIntent.getActivity(this, 1, intent, flags)
            builder.addAction(Notification.Action.Builder(null, "Восстановить автоконтраст", restore).build())
        }
        return builder.build()
    }

    private fun refreshContrastRecovery() {
        if (!clockWindowReady) return
        val waiting = ScreenContrastPreference.needsConsent(this, screenCaptureActive)
        if (waiting == recoveryActionShown) return
        recoveryActionShown = waiting
        clockNotification = buildClockNotification(waiting)
        getSystemService(NotificationManager::class.java).notify(CLOCK_NOTIFICATION_ID, clockNotification)
        if (waiting) DiagnosticLog.record(this, "contrast", "awaiting_user_consent")
    }

    private fun setForegroundType(capturing: Boolean = screenContrast != null, tracking: Boolean = gpsForeground) {
        if (Build.VERSION.SDK_INT >= 29) {
            var type = 0
            if (capturing) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (tracking) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if (foregroundType == type) return
            startForeground(CLOCK_NOTIFICATION_ID, clockNotification, type)
            foregroundType = type
            gpsForeground = tracking
        } else if (foregroundType == null) {
            startForeground(CLOCK_NOTIFICATION_ID, clockNotification)
            foregroundType = 0
        }
    }

    private fun startScreenContrast(data: Intent) {
        stopScreenContrast()
        var projection: MediaProjection? = null
        try {
            setForegroundType(capturing = true)
            projection = checkNotNull(getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, data))
            screenContrast = ScreenContrast(projection, resources.displayMetrics.densityDpi,
                handler, ::updateScreenContrast, ::stopScreenContrast)
            screenCaptureActive = true
            DiagnosticLog.record(this, "contrast", "session_started")
            onScreenContrastChanged?.invoke()
            handler.post(screenTick)
        } catch (error: RuntimeException) {
            projection?.stop()
            setForegroundType()
            DiagnosticLog.record(this, "contrast", "start_failed", error.javaClass.simpleName)
            android.util.Log.w("CityrayContrast", "Cannot start screen capture", error)
            onScreenContrastChanged?.invoke()
        }
    }

    private fun stopScreenContrast() {
        val capture = screenContrast ?: return
        screenContrast = null
        contrastSampleView = null
        handler.removeCallbacks(screenTick)
        capture.close()
        setForegroundType()
        screenCaptureActive = false
        screenLuminance = null
        screenDarkText = null
        DiagnosticLog.record(this, "contrast", "session_stopped")
        refreshContrastRecovery()
        applyColors()
        onScreenContrastChanged?.invoke()
    }

    private fun updateScreenContrast(luminance: Float) {
        val previous = screenDarkText
        val next = ColorLuminance.preferDarkText(luminance, previous)
        screenLuminance = luminance
        screenDarkText = next
        if (next != previous) {
            applyColors()
            screenContrast?.invalidateMask()
            onScreenContrastChanged?.invoke()
        }
    }
    private fun overlayLayout(gravity: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply { this.gravity = gravity }

    private fun removeOverlayWindows() {
        clockWindowReady = false
        temperatureMonitor.stop()
        stopMediaStrip()
        removeTapStrips()
        for (view in indicatorWindows.values.map { it.view } + listOfNotNull(panel)) {
            try { wm.removeViewImmediate(view) } catch (_: IllegalArgumentException) {}
        }
        indicatorWindows.clear()
        signalIcons.clear()
        temperatureBadges.clear()
        journalBadges.clear()
        panel = null
    }

    private fun show() {
        removeOverlayWindows()
        lp = overlayLayout(Gravity.TOP or Gravity.START).apply {
            x = Prefs.integer(this@OverlayService, "x", 80)
            y = Prefs.integer(this@OverlayService, "y", 0).coerceAtLeast(0)
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 0, 4, 0)
        }
        time = clockTextView(this)
        date = clockTextView(this)
        weekday = clockTextView(this)
        val dates = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(date)
            addView(weekday)
        }
        clockFace = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(time)
            addView(dates)
        }
        panel!!.addView(clockFace)
        for (indicator in Indicator.entries) {
            val icon = IndicatorIcon(this, indicator)
            signalIcons[indicator] = icon
            addIndicatorWindow(icon, indicator.positionKeys) { openIndicatorSettings(indicator) }
        }
        for (symbol in JournalSymbol.entries) {
            val badge = JournalBadge(this, symbol)
            journalBadges[symbol] = badge
            addIndicatorWindow(badge, symbol.positionKeys) {
                quickJournal.dismiss()
                val target = if (symbol == JournalSymbol.REMINDERS && JournalStore.engineTimer(this).due)
                    JournalDestination.ENGINE_TIMER else symbol.destination
                startActivity(MainActivity.journalIntent(this, target))
            }
        }
        for (kind in TemperatureKind.entries) {
            val badge = TemperatureBadge(this, kind).apply { visibility = View.GONE }
            temperatureBadges[kind] = badge
            addIndicatorWindow(badge, kind.position) { /* drag to reposition */ }
        }
        clockFace?.apply {
            setOnClickListener { onClockTap() }
            setOnTouchListener(overlayGesture(this))
        }
        panel?.apply {
            setOnTouchListener(overlayGesture(null))
            viewTreeObserver.addOnGlobalLayoutListener(::syncTapStrips)
            setOnApplyWindowInsetsListener { view, insets ->
                view.post { syncTapStrips() }
                insets
            }
        }
        applyStyle()
        try {
            updateVisibility()
            wm.addView(panel, lp)
            for (window in indicatorWindows.values) wm.addView(window.view, window.layout)
            clockWindowReady = true
            syncMediaStrip()
            updateVisibility()
            onDisplayStateChanged?.invoke()
            DiagnosticLog.record(this, "overlay", "window_attached")
            handler.removeCallbacks(tick)
            handler.post(tick)
        } catch (error: Exception) {
            DiagnosticLog.record(this, "overlay", "attach_failed", error.javaClass.simpleName)
            removeOverlayWindows()
            stopSelf()
        }
    }
    private fun addIndicatorWindow(view: View, keys: IndicatorPosition.Keys, onTap: () -> Unit) {
        val window = IndicatorWindow(view, overlayLayout(Gravity.TOP or Gravity.LEFT), keys)
        indicatorWindows[keys] = window
        view.setOnClickListener { onTap() }
        view.setOnTouchListener(overlayGesture(view, view, indicator = window))
        view.viewTreeObserver.addOnGlobalLayoutListener(::syncTapStrips)
    }

    private fun onClockTap() {
        when (ClockTapAction.read(this)) {
            ClockTapAction.SETTINGS -> {
                quickJournal.dismiss()
                startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            ClockTapAction.JOURNAL -> clockFace?.let(quickJournal::toggle)
        }
    }

    private fun overlayGesture(
        clickTarget: View?,
        anchor: View? = clockFace,
        allowDrag: Boolean = true,
        indicator: IndicatorWindow? = null
    ): View.OnTouchListener {
        val params = indicator?.layout ?: lp
        fun canDrag() = allowDrag && when {
            indicator?.keys == MediaStripSettings.position -> Prefs.boolean(this, MediaStripSettings.MOVABLE, true)
            TemperatureKind.entries.any { it.position == indicator?.keys } ->
                TemperatureKind.entries.first { it.position == indicator?.keys }.let { Prefs.boolean(this, it.movable, true) }
            indicator != null -> true
            else -> Prefs.boolean(this, "movable", true)
        }
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var windowX = 0
        var windowY = 0
        var moved = false
        var dragged = false
        var canTap = false
        return View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (anchor?.isShown != true) return@OnTouchListener false
                    startX = event.rawX
                    startY = event.rawY
                    windowX = params.x
                    windowY = params.y
                    moved = false
                    dragged = false
                    canTap = true
                    clickTarget != null || canDrag()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    moved = moved || kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop
                    if (canTap && moved && canDrag()) {
                        if (!dragged) quickJournal.dismiss()
                        dragged = true
                        val x = (windowX + dx).toInt()
                        val y = (windowY + dy).toInt()
                        if (indicator != null) {
                            indicator.dragging = true
                            placeIndicator(indicator, IndicatorPosition(x, y))
                        } else {
                            lp.x = x.coerceAtLeast(0)
                            lp.y = snapY(y)
                            updateLayout()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    canTap = false
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragged) {
                        if (indicator != null) {
                            clockPrefs.edit().putPosition(indicator.keys, IndicatorPosition(params.x, params.y)).apply()
                            indicator.dragging = false
                        } else {
                            clockPrefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply()
                        }
                    } else if (canTap && !moved && anchor?.isShown == true && event.actionMasked == MotionEvent.ACTION_UP &&
                        kotlin.math.abs(event.rawX - startX) <= slop && kotlin.math.abs(event.rawY - startY) <= slop
                    ) {
                        clickTarget?.performClick()
                    }
                    true
                }
                else -> true
            }
        }
    }

    private fun snapY(y: Int): Int {
        val threshold = (Prefs.integer(this, "snapDistance", 28) * resources.displayMetrics.density).toInt()
        return if (Prefs.boolean(this, "snapTop", true) && y <= threshold) 0
               else y.coerceAtLeast(0)
    }
    private fun updateLayout() {
        panel?.let { row ->
            try {
                row.requestLayout()
                wm.updateViewLayout(row, lp)
                if (tapStrips.isNotEmpty()) syncTapStrips()
            } catch (_: Exception) {}
        }
    }

    private fun syncTapStrips() {
        val row = panel.visibleForContrast() ?: visibleIndicator()
        if (!clockWindowReady || !power.isInteractive || row == null) {
            removeTapStrips()
            return
        }
        row.getWindowVisibleDisplayFrame(tapDisplayFrame)
        val statusBarBottom = if (Build.VERSION.SDK_INT >= 30) {
            row.rootWindowInsets?.getInsets(WindowInsets.Type.statusBars())?.top ?: 0
        } else {
            @Suppress("DEPRECATION")
            row.rootWindowInsets?.stableInsetTop ?: 0
        }
        @Suppress("DEPRECATION")
        row.display?.getRealSize(tapDisplaySize)
        if (!tapDisplayFrame.intersect(0, 0, tapDisplaySize.x, tapDisplaySize.y)) {
            removeTapStrips()
            return
        }
        val top = maxOf(statusBarBottom, tapDisplayFrame.top)
        val frame = ClockTapArea(tapDisplayFrame.left, top, tapDisplayFrame.width(), tapDisplayFrame.bottom - top)
        val anchors = (listOfNotNull(clockFace) + indicatorWindows.values.map { it.view })
            .mapNotNull { view -> tapAnchor(view)?.let { view to it } }
        val height = Prefs.integer(this, ClockTapArea.HEIGHT, ClockTapArea.DEFAULT_HEIGHT)
            .coerceIn(0, ClockTapArea.MAX_HEIGHT)
        val side = Prefs.integer(this, ClockTapArea.SIDE, ClockTapArea.DEFAULT_SIDE)
            .coerceIn(0, ClockTapArea.MAX_SIDE)
        val border = Prefs.boolean(this, ClockTapArea.SHOW_BORDER, false)
        val directTargets = anchors.map { it.second }
        val areas = ClockTapArea.extensions(directTargets, frame, height, side)
            .map { it?.stopAt(directTargets) }
        val anchorViews = anchors.map { it.first }.toSet()
        tapStrips.keys.filterNot(anchorViews::contains).forEach(::removeTapStrip)
        anchors.zip(areas).forEach { (target, area) ->
            val anchor = target.first
            if (area == null || anchor === mediaStrip) removeTapStrip(anchor) else syncTapStrip(anchor, area, border)
        }
    }

    private fun tapAnchor(view: View): ClockTapArea? {
        if (!view.isShown || !view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return null
        view.getLocationOnScreen(tapScreenPosition)
        return ClockTapArea(tapScreenPosition[0], tapScreenPosition[1], view.width, view.height)
    }

    private fun syncTapStrip(anchor: View, area: ClockTapArea, border: Boolean) {
        val current = tapStrips[anchor]
        try {
            if (current == null) {
                val strip = View(this).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    background = tapBorder(border)
                    setOnClickListener { if (anchor.isShown) anchor.performClick() }
                    setOnTouchListener(overlayGesture(this, anchor, allowDrag = false))
                }
                val layout = WindowManager.LayoutParams(area.width, area.height, lp.type, lp.flags, lp.format).apply {
                    gravity = Gravity.TOP or Gravity.LEFT
                    x = area.left
                    y = area.top
                }
                wm.addView(strip, layout)
                tapStrips[anchor] = TapStrip(strip, layout, border)
            } else {
                if (current.borderShown != border) {
                    current.view.background = tapBorder(border)
                    current.borderShown = border
                }
                val params = current.params
                if (params.x != area.left || params.y != area.top ||
                    params.width != area.width || params.height != area.height) {
                    params.x = area.left
                    params.y = area.top
                    params.width = area.width
                    params.height = area.height
                    wm.updateViewLayout(current.view, params)
                }
            }
        } catch (error: RuntimeException) {
            removeTapStrip(anchor)
            DiagnosticLog.record(this, "overlay", "tap_strip_failed", error.javaClass.simpleName)
        }
    }

    private fun tapBorder(shown: Boolean) = if (shown) GradientDrawable().apply {
        setColor(0x2069BCEB)
        setStroke(2, 0xFF69BCEB.toInt())
    } else null

    private fun removeTapStrip(anchor: View) {
        val strip = tapStrips.remove(anchor) ?: return
        try { wm.removeViewImmediate(strip.view) } catch (_: RuntimeException) {}
    }

    private fun removeTapStrips() {
        tapStrips.keys.toList().forEach(::removeTapStrip)
    }
    private fun updatePosition() {
        if (!::lp.isInitialized) return
        lp.x = Prefs.integer(this, "x", 80).coerceAtLeast(0)
        lp.y = Prefs.integer(this, "y", 0).coerceAtLeast(0)
        updateLayout()
    }
    private fun applyStyle() {
        val font = ClockFonts.typeface(this)
        val timeSize = Prefs.integer(this, "timeSize", 42).toFloat()
        val dateSize = Prefs.integer(this, "dateSize", 18).toFloat()
        time?.apply {
            textSize = timeSize; typeface = font
            val dateGap = if (Prefs.boolean(this@OverlayService, "showDate", true)) {
                (8 * resources.displayMetrics.density).toInt()
            } else 0
            setPadding(0, 0, dateGap, 0)
        }
        listOf(date, weekday).forEach { view ->
            view?.apply {
                textSize = dateSize; typeface = font
            }
        }
        val showDate = Prefs.boolean(this, "showDate", true)
        date?.visibility = if (showDate) View.VISIBLE else View.GONE
        weekday?.visibility = if (showDate) View.VISIBLE else View.GONE
        val opacity = Prefs.integer(this, "opacity", 100) / 100f
        panel?.alpha = opacity
        for (window in indicatorWindows.values) window.view.alpha = if (window.view === mediaStrip) 1f else opacity
        if (!ScreenContrastPreference.enabled(this)) stopScreenContrast()
        contrast.setEnabled(Prefs.boolean(this, "autoContrast", false))
        val signalSize = Indicator.iconSize(this)
        for (indicator in signalIcons.keys) {
            indicatorWindows.getValue(indicator.positionKeys).size = Point(signalSize, signalSize)
        }
        for ((symbol, badge) in journalBadges) {
            badge.applyStyle()
            indicatorWindows.getValue(symbol.positionKeys).size = badge.indicatorSize()
        }
        for ((kind, badge) in temperatureBadges) {
            badge.applyStyle()
            indicatorWindows.getValue(kind.position).size = badge.indicatorSize()
        }
        applyColors()
        screenContrast?.invalidateMask()
        updateTime()
        updateJournalIndicators()
        syncMediaStrip()
        updateIndicatorPositions()
    }

    private fun shouldTrackGps(): Boolean =
        power.isInteractive && Indicator.GPS.isEnabled(this) && IndicatorMonitor.canUseGps(this)

    private fun refreshIndicators(retryGps: Boolean = false) {
        val visible = power.isInteractive && Indicator.entries.any { it.isEnabled(this) }
        val tracking = shouldTrackGps()
        try {
            setForegroundType(tracking = tracking)
            indicatorMonitor.refresh(visible, retryGps)
        } catch (error: SecurityException) {
            DiagnosticLog.record(this, "indicator", "gps_start_failed", error.javaClass.simpleName)
            android.util.Log.w("CityrayIndicators", "Cannot enable GPS foreground service", error)
            indicatorMonitor.refresh(false)
        }
        updateIndicators()
        syncWhitelistMonitor()
        temperatureMonitor.update(if (clockWindowReady && power.isInteractive)
            TemperatureKind.entries.filter { it.isEnabled(this) }.toSet() else emptySet())
        updateTemperatures()
    }

    private fun updateTemperatures() {
        val polarity = indicatorPolarity()
        for ((kind, badge) in temperatureBadges) {
            val value = temperatureValues[kind].takeIf { kind.isEnabled(this) && power.isInteractive }
            badge.update(value, polarity)
            val visibility = if (value != null) View.VISIBLE else View.GONE
            if (badge.visibility != visibility) {
                badge.visibility = visibility
                screenContrast?.invalidateMask()
            }
        }
    }

    private fun syncWhitelistMonitor() {
        whitelistMonitor.update(clockWindowReady && power.isInteractive &&
            Indicator.WIFI.isEnabled(this) && Prefs.boolean(this, WhitelistMonitor.ENABLED, false) &&
            indicatorMonitor.states[Indicator.WIFI] == SignalState.CONNECTED)
    }

    private fun syncMediaStrip() {
        if (!clockWindowReady || !power.isInteractive || !MediaStripSettings.enabled(this)) {
            stopMediaStrip()
            return
        }
        val current = mediaStrip
        if (current != null) {
            current.applyStyle()
            current.alpha = 1f
            syncMediaVisibility(current)
            val window = indicatorWindows[MediaStripSettings.position] ?: return
            wm.defaultDisplay.getRealSize(indicatorDisplaySize)
            window.size = MediaStripSettings.dimensions(this, indicatorDisplaySize)
            updateIndicatorPositions()
            return
        }
        if (SystemClock.elapsedRealtime() - lastMediaFailureAt < 30_000L) return
        val row = panel ?: return
        val strip = MediaStrip(this)
        val key = MediaStripSettings.position
        mediaStrip = strip
        addIndicatorWindow(strip, key) { /* Metadata only; drag to move. */ }
        val window = indicatorWindows.getValue(key)
        wm.defaultDisplay.getRealSize(indicatorDisplaySize)
        window.size = MediaStripSettings.dimensions(this, indicatorDisplaySize)
        val face = row.indicatorSize()
        val clock = ClockTapArea(lp.x, lp.y, face.x, face.y)
        val initial = MediaStripSettings.initial(this, indicatorDisplaySize, clock)
        val position = key.read(clockPrefs, initial)
        if (!key.isSaved(clockPrefs)) clockPrefs.edit().putPosition(key, position).apply()
        try {
            placeIndicator(window, position)
            syncMediaVisibility(strip)
            wm.addView(strip, window.layout)
            mediaEngine = ClockMediaEngine(this) { card ->
                if (mediaStrip === strip && MediaStripSettings.enabled(this)) {
                    strip.showCard(card)
                    syncMediaVisibility(strip)
                }
            }
        } catch (error: RuntimeException) {
            lastMediaFailureAt = SystemClock.elapsedRealtime()
            stopMediaStrip()
            DiagnosticLog.record(this, "media", "start_failed", error.javaClass.simpleName)
        }
    }

    private fun syncMediaVisibility(strip: MediaStrip) {
        val window = indicatorWindows[MediaStripSettings.position] ?: return
        val hidden = !strip.wantsVisible()
        val oldFlags = window.layout.flags
        val noTouch = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        window.layout.flags = if (hidden) oldFlags or noTouch else oldFlags and noTouch.inv()
        val next = if (hidden) View.GONE else View.VISIBLE
        val changed = strip.visibility != next
        strip.visibility = next
        if (strip.parent != null && oldFlags != window.layout.flags) wm.updateViewLayout(strip, window.layout)
        if (changed) { screenContrast?.invalidateMask(); syncTapStrips() }
    }

    private fun stopMediaStrip() {
        mediaEngine?.close()
        mediaEngine = null
        val strip = mediaStrip ?: return
        mediaStrip = null
        indicatorWindows.remove(MediaStripSettings.position)
        removeTapStrip(strip)
        try { if (strip.parent != null) wm.removeViewImmediate(strip) } catch (_: RuntimeException) { }
        screenContrast?.invalidateMask()
    }

    private fun openIndicatorSettings(indicator: Indicator) {
        quickJournal.dismiss()
        try {
            startActivity(Intent(indicator.settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: ActivityNotFoundException) {
            Toast.makeText(this, "Меню ${indicator.label} недоступно на ГУ", Toast.LENGTH_SHORT).show()
        } catch (error: SecurityException) {
            Toast.makeText(this, "ГУ запретило открытие меню ${indicator.label}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun indicatorPolarity() = screenDarkText ?: contrast.background?.let(ClockColors::wallpaperPolarity)

    private fun updateIndicators() {
        val polarity = indicatorPolarity()
        for ((indicator, icon) in signalIcons) {
            val enabled = indicator.isEnabled(this)
            icon.visibility = if (enabled) View.VISIBLE else View.GONE
            if (enabled) icon.update(indicatorMonitor.states[indicator] ?: SignalState.ON, polarity, opensSettings = true)
            if (indicator == Indicator.WIFI) icon.setWhitelistSuspected(enabled && whitelistMonitor.suspected)
        }
    }

    @Suppress("DEPRECATION")
    private fun updateIndicatorPositions() {
        if (indicatorWindows.isEmpty()) return
        wm.defaultDisplay.getRealSize(indicatorDisplaySize)
        if (indicatorWindows.keys.any { !it.isSaved(clockPrefs) }) {
            val row = panel ?: return
            val size = row.indicatorSize()
            val clock = ClockTapArea(lp.x, lp.y, size.x, size.y)
            val badgeSizes = journalBadges.mapValues { (symbol, _) ->
                indicatorWindows.getValue(symbol.positionKeys).size
            }
            val initial = IndicatorLocations.initial(this, indicatorDisplaySize, clock, badgeSizes) +
                TemperatureKind.initial(this, indicatorDisplaySize, clock,
                    temperatureBadges.mapValues { (kind, _) -> indicatorWindows.getValue(kind.position).size })
            clockPrefs.edit().apply {
                for ((keys, position) in initial) {
                    if (!keys.isSaved(clockPrefs)) putPosition(keys, keys.read(clockPrefs, position))
                }
            }.apply()
        }
        for (window in indicatorWindows.values) {
            if (window.dragging) continue
            placeIndicator(window, window.keys.read(clockPrefs, IndicatorPosition(0, 0)))
        }
    }

    private fun placeIndicator(window: IndicatorWindow, position: IndicatorPosition) {
        val view = window.view
        val layout = window.layout
        val size = window.size
        val fitted = position.fit(indicatorDisplaySize.x, indicatorDisplaySize.y, size.x, size.y)
        if (fitted.x == layout.x && fitted.y == layout.y && layout.width == size.x && layout.height == size.y) return
        layout.x = fitted.x
        layout.y = fitted.y
        layout.width = size.x
        layout.height = size.y
        if (view.parent != null) wm.updateViewLayout(view, layout)
        screenContrast?.invalidateMask()
    }

    private fun applyColors() {
        val colors = screenDarkText?.let(ClockColors::forPolarity)
            ?: ClockColors.forBackground(this, contrast.background)
        val radius = Prefs.integer(this, "shadowRadius", 4).toFloat()
        val dx = Prefs.integer(this, "shadowX", 1).toFloat()
        val dy = Prefs.integer(this, "shadowY", 1).toFloat()
        time?.setTextColor(colors.time)
        date?.setTextColor(colors.date)
        weekday?.setTextColor(colors.date)
        listOfNotNull(time, date, weekday).forEach { it.setShadowLayer(radius, dx, dy, colors.shadow) }
        val polarity = indicatorPolarity()
        for (badge in journalBadges.values) badge.applyColors(colors.time, radius, dx, dy, colors.shadow, polarity)
        updateIndicators()
        updateTemperatures()
    }

    private fun updateJournalIndicators() {
        val enabled = JournalStore.enabled(this)
        val readings = if (enabled) JournalStore.readings(this) else null
        val review = readings?.review != null
        val due = readings?.let { JournalStore.hasDueReminder(this, it, reminderList) } == true
        for ((symbol, badge) in journalBadges) {
            val active = if (symbol == JournalSymbol.ODOMETER) review else due
            val visibility = if (active && symbol.isEnabled(this)) View.VISIBLE else View.GONE
            if (badge.visibility != visibility) {
                badge.visibility = visibility
                screenContrast?.invalidateMask()
            }
        }
        if (enabled) quickJournal.refresh() else quickJournal.dismiss()
    }

    private fun updateTime() {
        val (hours, monthDay, day) = ClockText.read()
        if (time?.text != hours || date?.text != monthDay || weekday?.text != day) {
            time?.text = hours
            date?.text = monthDay
            weekday?.text = day
            screenContrast?.invalidateMask()
        }
    }
    private fun usageAccessGranted(): Boolean {
        val ops = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    }
    private fun foregroundPackage(): String? {
        if (!usageAccessGranted()) return null
        val manager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val events = manager.queryEvents(end - 60_000L, end)
        val event = UsageEvents.Event()
        var latest: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) latest = event.packageName
        }
        return latest
    }
    private fun updateVisibility() {
        val black = Prefs.string(this, "blacklist", "").lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val app = if (black.isEmpty()) {
            lastPackage = null
            null
        } else {
            foregroundPackage()?.also { lastPackage = it } ?: lastPackage
        }
        val visibility = OverlayVisibility.forApp(app, black)
        panel?.visibility = if (visibility == OverlayVisibility.INDICATORS_ONLY) View.INVISIBLE else View.VISIBLE
        if (visibility != OverlayVisibility.CLOCK_AND_INDICATORS) quickJournal.dismiss()
        val showsIndicators = indicatorWindows.values.any { it.view.visibility == View.VISIBLE }
        if (displayVisibility != visibility || indicatorsVisible != showsIndicators) {
            displayVisibility = visibility
            indicatorsVisible = showsIndicators
            onDisplayStateChanged?.invoke()
        }
        syncTapStrips()
    }
    override fun onTaskRemoved(rootIntent: Intent?) {
        // Removing a settings task should not stop this foreground clock service.
        // stopWithTask=false is also set explicitly in AndroidManifest.xml.
        RecoveryLog.record(this, "TASK_REMOVED_SERVICE_CONTINUES")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        DiagnosticLog.record(this, "overlay", "service_destroyed")
        clockWindowReady = false
        quickJournal.dismiss()
        handler.removeCallbacks(tick)
        handler.removeCallbacks(autoRestoreContrast)
        reminderPrefs?.unregisterOnSharedPreferenceChangeListener(reminderChanges)
        preferences?.unregisterOnSharedPreferenceChangeListener(featureChanges)
        preferences = null
        stopMediaStrip()
        whitelistMonitor.stop()
        temperatureMonitor.stop()
        indicatorMonitor.close()
        indicatorStates = emptyMap()
        onIndicatorStatesChanged?.invoke()
        stopScreenContrast()
        contrast.setEnabled(false)
        if (receiverRegistered) { unregisterReceiver(changes); receiverRegistered = false }
        if (screenReceiverRegistered) { unregisterReceiver(screenReceiver); screenReceiverRegistered = false }
        isActive = false
        displayVisibility = OverlayVisibility.CLOCK_AND_INDICATORS
        indicatorsVisible = false
        onDisplayStateChanged?.invoke()
        removeOverlayWindows()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
