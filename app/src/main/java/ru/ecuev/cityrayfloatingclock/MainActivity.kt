package ru.ecuev.cityrayfloatingclock

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Automotive-friendly settings screen. Uses only Android SDK widgets: no extra libraries.
 * All setting keys and the package name are compatible with previous releases.
 */
class MainActivity : Activity() {
    private data class MenuEntry(val page: Int, val title: String, val icon: Int = 0)

    companion object {
        private const val HOME_TAB = 0
        private const val JOURNAL_TAB = 1
        private const val APPEARANCE_TAB = 2
        private const val INDICATORS_TAB = 3
        private const val POSITION_TAB = 4
        private const val RULES_TAB = 5
        private const val SYSTEM_TAB = 6
        private const val WIDGET_TAB = 7
        private const val MEDIA_TAB = 8
        private val menuEntries = listOf(
            MenuEntry(HOME_TAB, "Главная", R.drawable.ic_nav_home),
            MenuEntry(APPEARANCE_TAB, "Плавающие часы", R.drawable.ic_nav_clock),
            MenuEntry(MEDIA_TAB, "Медиаполоска", R.drawable.ic_nav_media),
            MenuEntry(WIDGET_TAB, "Виджет", R.drawable.ic_nav_widget),
            MenuEntry(JOURNAL_TAB, "Журнал ТО", R.drawable.ic_nav_journal),
            MenuEntry(SYSTEM_TAB, "Настройки", R.drawable.ic_nav_settings)
        )
        private val clockEntries = listOf(
            MenuEntry(APPEARANCE_TAB, "Внешний вид"),
            MenuEntry(POSITION_TAB, "Положение и нажатия"),
            MenuEntry(INDICATORS_TAB, "Индикаторы"),
            MenuEntry(RULES_TAB, "Показ в приложениях")
        )
        private const val REQUEST_EXPORT_LOG = 439
        private const val REQUEST_EXPORT_BACKUP = 440
        private const val REQUEST_IMPORT_BACKUP = 441
        private const val REQUEST_IMPORT_FONT = 442
        private const val REQUEST_EXPORT_EXCEL = 443
        private const val REQUEST_NETWORK_REPORT = 444
        private const val PERMISSION_SETUP_INSTALL = "permissionSetupInstall"
        private const val SETUP_LOCATION_REQUESTED = "setupLocationRequested"
        private const val G_SETTINGS_DOWNLOAD = "https://disk.yandex.ru/d/4XJG-6Zy_QOguw"
        private const val MENU_SCALE = "settingsMenuScale"
        private const val SCALE_MIN = 50
        private const val SCALE_MAX = 175
        private const val SCALE_DEFAULT = SCALE_MAX
        private const val SCALE_UNSCALED = 100
        internal const val ACTION_SETTINGS = "ru.ecuev.cityrayfloatingclock.SETTINGS"
        internal const val ACTION_RESTORE_CONTRAST = "ru.ecuev.cityrayfloatingclock.RESTORE_CONTRAST"
        private const val ACTION_JOURNAL = "ru.ecuev.cityrayfloatingclock.JOURNAL"
        private const val EXTRA_JOURNAL_DESTINATION = "journalDestination"

        internal fun journalIntent(context: Context, destination: JournalDestination = JournalDestination.OVERVIEW) =
            Intent(context, MainActivity::class.java).setAction(ACTION_JOURNAL)
                .putExtra(EXTRA_JOURNAL_DESTINATION, destination.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        const val REQUEST_SCREEN_CONTRAST = 437
        const val REQUEST_GPS_INDICATOR = 438
    }

    private val palette by lazy { AppPalette.read(this) }
    private val base get() = palette.base
    private val surface get() = palette.surface
    private val surfaceAlt get() = palette.surfaceAlt
    private val outline get() = palette.outline
    private val white get() = palette.ink
    private val muted get() = palette.muted
    private val accent get() = palette.accent

    private lateinit var section: LinearLayout
    private lateinit var pageTitle: TextView
    private var navigationRail: LinearLayout? = null
    private lateinit var timePreview: TextView
    private lateinit var datePreview: TextView
    private lateinit var dayPreview: TextView
    private lateinit var overlayPreviewContext: Context
    private lateinit var settingsScroll: ScrollView
    private lateinit var previewPanel: LinearLayout
    private lateinit var previewClock: LinearLayout
    private lateinit var overlayPreview: View
    private lateinit var previewIndicators: IndicatorRow
    private val indicatorPositionControls = linkedMapOf<IndicatorPosition.Keys, Pair<SeekBar, SeekBar>>()
    private val indicatorPositionChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (indicatorPositionControls.keys.any { key == it.x || key == it.y }) refreshIndicatorPositionControls()
    }
    private lateinit var previewJournalIndicators: JournalIndicators
    private lateinit var previewJournalLabel: TextView
    private lateinit var previewBackground: LinearLayout
    private lateinit var contrastStatus: TextView
    private var homeClockStatus: TextView? = null
    private var homeClockAction: TextView? = null
    private var widgetPreview: ClockWidgetPreview? = null
    private var screenContrastAction: TextView? = null
    private var screenContrastDisable: TextView? = null
    private var screenContrastRequestPending = false
    private var permissionSetupActive = false
    private var showClockAfterSetup = false
    private var setupCaptureData: Intent? = null
    private var permissionSetupDialog: AlertDialog? = null
    private var updatePermissionSteps: (() -> Boolean)? = null
    private val screenContrastListener: () -> Unit = ::refreshPreview
    private val indicatorsListener: () -> Unit = ::refreshIndicatorsPreview
    private val overlayStatusListener: () -> Unit = ::refreshClockControl
    private val contrast by lazy { WallpaperContrast(this, ::refreshPreview) }
    private var activeTab = HOME_TAB
    private val journal by lazy { JournalScreen(this, scrollTo = ::scrollToJournalItem, redraw = ::renderSection) }
    private val dialogs by lazy { AppDialogs(this) }
    private val displayVersion by lazy {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.2.7"
    }
    private val journalPrefs by lazy { JournalStore.prefs(this) }
    private val journalContentsChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (activeTab == JOURNAL_TAB && (key == "entries" || key == "reminders")) {
            section.post { if (!isDestroyed && activeTab == JOURNAL_TAB) renderSection() }
        }
    }
    private val ticker = Handler(Looper.getMainLooper())
    private val journalTick = object : Runnable {
        override fun run() {
            if (activeTab == JOURNAL_TAB && JournalStore.enabled(this@MainActivity)) journal.refresh()
            ticker.postDelayed(this, 1_000L)
        }
    }
    private val previewTick = object : Runnable {
        override fun run() {
            refreshPreview()
            ticker.postDelayed(this, 20_000L)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    @Suppress("DEPRECATION")
    private fun settingsWindowSize(): Point {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            return Point(bounds.width(), bounds.height())
        }
        return Point().also { windowManager.defaultDisplay.getSize(it) }
    }

    @Suppress("DEPRECATION")
    private fun isHeadUnit(): Boolean {
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)) return true
        val info = try {
            packageManager.getApplicationInfo(MaintenanceClient.OEM_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        return info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    }

    override fun attachBaseContext(newBase: Context) {
        overlayPreviewContext = newBase
        val percent = Prefs.integer(newBase, MENU_SCALE, SCALE_DEFAULT).coerceIn(SCALE_MIN, SCALE_MAX)
        super.attachBaseContext(newBase)
        if (percent != SCALE_UNSCALED) {
            val density = newBase.resources.displayMetrics.densityDpi
            applyOverrideConfiguration(Configuration().apply {
                densityDpi = (density * (percent.toFloat() / SCALE_UNSCALED)).roundToInt().coerceAtLeast(1)
            })
        }
    }

    private fun shape(color: Int, radius: Int = 16, border: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (border != null) setStroke(dp(1), border)
        }

    private fun text(value: String, size: Float = 15f, color: Int = white, bold: Boolean = false) =
        TextView(this).apply {
            this.text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = true
        }

    private fun gap(layout: LinearLayout, height: Int) {
        layout.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }

    private fun action(label: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        text(label, 15f, if (primary) palette.onAccent else white, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            background = shape(if (primary) accent else surfaceAlt, 12, if (primary) null else outline)
            setTag(R.id.action_control, true)
            setOnClickListener { onClick() }
        }

    private val actionGap get() = resources.getDimensionPixelSize(R.dimen.action_spacing)

    private fun addAction(layout: LinearLayout, label: String, primary: Boolean = false, onClick: () -> Unit) {
        addActionControl(layout, action(label, primary, onClick))
    }

    private fun addActionControl(layout: LinearLayout, control: View) {
        val previous = layout.getChildAt(layout.childCount - 1)
        layout.addView(control, LinearLayout.LayoutParams(-1, -2).apply {
            if (previous?.getTag(R.id.action_control) == true) topMargin = actionGap
        })
    }

    private fun card(title: String, description: String? = null, contents: (LinearLayout) -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(17), dp(18), dp(18))
            background = shape(surface, 18, outline)
        }
        box.addView(text(title, 19f, white, true))
        if (!description.isNullOrEmpty()) {
            gap(box, 6)
            box.addView(text(description, 13.5f, muted))
        }
        gap(box, 15)
        contents(box)
        section.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
    }

    private fun note(layout: LinearLayout, message: String) {
        layout.addView(text(message, 13f, muted))
    }

    private fun sendUpdate() {
        sendBroadcast(Intent(OverlayService.ACTION_UPDATE).setPackage(packageName))
        contrast.setEnabled(Prefs.boolean(this, "autoContrast", false))
        refreshPreview()
    }

    private fun settingSwitch(
        layout: LinearLayout, label: String, caption: String, key: String, default: Boolean,
        icon: String? = null, symbol: JournalSymbol? = null, onChange: (Boolean) -> Unit = {}
    ) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        if (icon != null) addSettingIcon(row, icon)
        symbol?.let { addJournalSymbol(row, it) }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(text(label, 15f, white, true))
        gap(left, 3)
        left.addView(text(caption, 12.5f, muted))
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Switch(this).apply {
            isChecked = Prefs.boolean(this@MainActivity, key, default)
            thumbTintList = ColorStateList.valueOf(0xFFE1F4FF.toInt())
            trackTintList = ColorStateList.valueOf(if (isChecked) accent else outline)
            setOnCheckedChangeListener { _, checked ->
                trackTintList = ColorStateList.valueOf(if (checked) accent else outline)
                Prefs.putBool(this@MainActivity, key, checked)
                sendUpdate()
                onChange(checked)
            }
        })
        layout.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
    }

    private fun slider(layout: LinearLayout, name: String, key: String, minimum: Int, maximum: Int,
                       default: Int, suffix: String = "", icon: String? = null,
                       recreateOnCommit: Boolean = false, fineStep: Boolean = false,
                       showDefault: Boolean = true, saveValue: ((Int) -> Unit)? = null): SeekBar {
        fun save(updated: Int) {
            if (saveValue == null) Prefs.putInt(this, key, updated) else saveValue(updated)
        }
        val value = Prefs.integer(this, key, default).coerceIn(minimum, maximum)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (icon != null) addSettingIcon(row, icon)
        row.addView(text(name, 15f), LinearLayout.LayoutParams(0, -2, 1f))
        val number = text("$value$suffix", 15f, accent, true)
        layout.addView(row)
        val bar = if (showDefault) DefaultMarkedSeekBar(this, default - minimum, muted) else SeekBar(this)
        val control = bar.apply {
            max = maximum - minimum
            progress = value - minimum
            keyProgressIncrement = 1
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            contentDescription = name
            var dragging = false
            val applyScale = Runnable {
                val updated = minimum + progress
                if (updated != Prefs.integer(this@MainActivity, key, default)) {
                    Prefs.putInt(this@MainActivity, key, updated)
                    recreate()
                }
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val updated = minimum + progress
                    number.text = "$updated$suffix"
                    if (!fromUser) return
                    if (recreateOnCommit) {
                        if (!dragging) {
                            ticker.removeCallbacks(applyScale)
                            ticker.postDelayed(applyScale, 220L)
                        }
                    } else {
                        save(updated)
                        sendUpdate()
                    }
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {
                    dragging = true
                    ticker.removeCallbacks(applyScale)
                }

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    dragging = false
                    if (recreateOnCommit) applyScale.run()
                }
            })
        }
        if (fineStep) {
            for (step in listOf(-1, 1)) {
                val button = action(if (step < 0) "−" else "+") {
                    val next = (control.progress + step).coerceIn(0, control.max)
                    if (next != control.progress) {
                        control.progress = next
                        save(minimum + next)
                        sendUpdate()
                    }
                }.apply { contentDescription = "$name · ${if (step < 0) "уменьшить" else "увеличить"} на пиксель" }
                row.addView(button, LinearLayout.LayoutParams(-2, -2).apply { marginStart = actionGap })
                if (step < 0) {
                    number.gravity = Gravity.CENTER
                    row.addView(number, LinearLayout.LayoutParams(-2, -2).apply { marginStart = actionGap })
                }
            }
        } else row.addView(number)
        layout.addView(control, LinearLayout.LayoutParams(-1, dp(54)))
        if (showDefault) {
            layout.addView(text("По умолчанию · $default$suffix", 12.5f, muted),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        return control
    }

    private fun addSettingIcon(row: LinearLayout, symbol: String) {
        val icon = text(symbol, 16f, accent, true).apply {
            gravity = Gravity.CENTER
            background = shape(surfaceAlt, 8)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(10) })
    }

    private fun addJournalSymbol(row: LinearLayout, symbol: JournalSymbol) {
        val icon = symbol.view(this).apply {
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = shape(surfaceAlt, 8)
        }
        row.addView(icon, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(10) })
    }

    private fun colorSetting(layout: LinearLayout, caption: String, key: String, initial: Int,
                             symbol: JournalSymbol? = null, opaque: Boolean = false) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val swatch = View(this).apply {
            background = shape(Prefs.integer(this@MainActivity, key, initial), 9, 0xFF718094.toInt())
        }
        row.addView(swatch, LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) })
        symbol?.let { addJournalSymbol(row, it) }
        val label = text(caption, 15f, white, true)
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text("Изменить ›", 13f, accent))
        row.setPadding(dp(2), dp(10), dp(2), dp(10))
        row.setOnClickListener {
            ColorPickerDialog.show(this, caption, Prefs.integer(this, key, initial), initial, allowAlpha = !opaque) { newValue ->
                if (opaque && key == MediaStripSettings.BACKGROUND && !Prefs.storage(this).contains(MediaStripSettings.BG_ALPHA)) {
                    Prefs.putInt(this, MediaStripSettings.BG_ALPHA, MediaStripSettings.defaultBgAlpha(this))
                }
                val saved = if (opaque) newValue or 0xFF000000.toInt() else newValue
                Prefs.putInt(this, key, saved)
                swatch.background = shape(saved, 9, 0xFF718094.toInt())
                sendUpdate()
                if (symbol != null) renderSection()
            }
        }
        layout.addView(row)
    }

    private fun fontPicker(layout: LinearLayout) {
        val choices = ClockFonts.choices(this)
        val selectedId = ClockFonts.selectedId(this)
        val selected = choices.indexOfFirst { it.id == selectedId }
        val caption = choices.getOrNull(selected)?.name ?: "Тонкий"
        addAction(layout, "Шрифт: $caption     ›") {
            dialogs.builder()
                .setTitle("Шрифт часов и виджета")
                .setSingleChoiceItems(choices.map { it.name }.toTypedArray(), selected) { dialog, which ->
                    Prefs.putString(this, ClockFonts.KEY, choices[which].id)
                    sendUpdate()
                    dialog.dismiss()
                    renderSection()
                }.setNegativeButton("Отмена", null).show()
        }
        addAction(layout, "Добавить шрифт TTF или OTF", onClick = ::chooseFont)
        choices.getOrNull(selected)?.takeIf { it.imported }?.let { choice ->
            addAction(layout, "Удалить выбранный шрифт") {
                dialogs.builder().setTitle("Удалить «${choice.name}»?")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ ->
                        if (ClockFonts.delete(this, choice)) {
                            sendUpdate()
                            renderSection()
                        } else Toast.makeText(this, "Не удалось удалить шрифт", Toast.LENGTH_LONG).show()
                    }.show()
            }
        }
    }

    private fun chooseFont() {
        val document = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(document, REQUEST_IMPORT_FONT)
        } catch (_: android.content.ActivityNotFoundException) {
            try {
                startActivityForResult(document.setAction(Intent.ACTION_GET_CONTENT), REQUEST_IMPORT_FONT)
            } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(this, "Файловый менеджер недоступен", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun importFont(uri: Uri) {
        val app = applicationContext
        Thread({
            val result = runCatching { ClockFonts.import(app, uri) }
            result.getOrNull()?.let { Prefs.putString(app, ClockFonts.KEY, it.id) }
            Handler(Looper.getMainLooper()).post {
                if (isDestroyed) {
                    if (result.isSuccess) app.sendBroadcast(Intent(OverlayService.ACTION_UPDATE).setPackage(packageName))
                    return@post
                }
                if (result.isSuccess) {
                    sendUpdate()
                    if (activeTab == APPEARANCE_TAB) renderSection()
                } else {
                    val message = (result.exceptionOrNull() as? java.io.IOException)?.message
                        ?: "Не удалось загрузить шрифт"
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }, "Cityray-font-import").start()
    }

    private fun refreshPreview() {
        widgetPreview?.refresh()
        for ((kind, preview) in temperaturePreviews) {
            preview.applyStyle()
            preview.update(if (kind == TemperatureKind.OUTSIDE) -12 else 22, previewPolarity())
        }
        if (!::timePreview.isInitialized) return
        val labels = ClockText.read()
        timePreview.text = labels.time
        datePreview.text = labels.date
        dayPreview.text = labels.weekday
        val font = ClockFonts.typeface(this)
        val automatic = Prefs.boolean(this, "autoContrast", false)
        val screenRequested = ScreenContrastPreference.enabled(this)
        val needsConsent = ScreenContrastPreference.needsConsent(this, OverlayService.screenCaptureActive)
        val screenSample = OverlayService.screenLuminance.takeIf { screenRequested }
        val screenDark = OverlayService.screenDarkText.takeIf { screenRequested }
        val background = contrast.background.takeIf { automatic }
        val previewColor = screenSample?.let {
            val gray = ColorLuminance.sampleGray(it)
            Color.rgb(gray, gray, gray)
        } ?: background
        val colors = screenDark?.let(ClockColors::forPolarity)
            ?: ClockColors.forBackground(this, background)
        val clockShadow = ElementShadow.clock(this)
        val dateShadow = ElementShadow.read(this, ElementShadow.DATE)
        val autoShadow = screenDark != null || background != null
        val radius = clockShadow.blur.toFloat()
        val offsetX = clockShadow.x.toFloat()
        val offsetY = clockShadow.y.toFloat()
        listOf(timePreview, datePreview, dayPreview).forEach { view ->
            val effect = if (view === timePreview) clockShadow else dateShadow
            view.typeface = font
            view.applyClockShadow(effect.blur.toFloat(), effect.x.toFloat(), effect.y.toFloat(),
                if (autoShadow) colors.shadow else effect.color, effect.width.coerceIn(0,12).toFloat())
            view.paintFlags = view.paintFlags or Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG
        }
        timePreview.textSize = Prefs.integer(this, "timeSize", 42).toFloat()
        datePreview.textSize = Prefs.integer(this, "dateSize", 18).toFloat()
        dayPreview.textSize = Prefs.integer(this, "dateSize", 18).toFloat()
        timePreview.setTextColor(colors.time)
        datePreview.setTextColor(colors.date)
        dayPreview.setTextColor(colors.date)
        previewBackground.background = previewColor?.let { shape(it, 12) }
        val fallback = if (background == null) "ручной цвет" else "по обоям"
        val polarity = if (colors.time == Color.BLACK) "тёмный текст" else "светлый текст"
        contrastStatus.text = when {
            screenSample != null -> "Цвет сейчас · по экрану · $polarity"
            screenRequested && OverlayService.screenCaptureActive -> "Цвет сейчас · $fallback · ожидаем фон под часами"
            screenRequested && !Prefs.boolean(this, "overlayEnabled", true) -> "Цвет сейчас · $fallback · часы скрыты"
            needsConsent -> "Цвет сейчас · $fallback · восстановите захват экрана"
            background != null -> "Цвет сейчас · по обоям · $polarity"
            automatic -> "Цвет сейчас · ручной · обои недоступны"
            else -> "Цвет сейчас · ручной"
        }
        screenContrastAction?.text = when {
            OverlayService.screenCaptureActive -> "Остановить автоконтраст по экрану"
            needsConsent -> "Восстановить автоконтраст"
            else -> "Запустить автоконтраст по экрану"
        }
        screenContrastDisable?.visibility = if (needsConsent) View.VISIBLE else View.GONE
        val showTime = Prefs.boolean(this, "showTime", true)
        val showDate = Prefs.boolean(this, "showDate", true)
        val visibility = if (showDate) View.VISIBLE else View.GONE
        timePreview.visibility = if (showTime) View.VISIBLE else View.GONE
        datePreview.visibility = visibility
        dayPreview.visibility = visibility
        previewClock.visibility = if (showTime || showDate) View.VISIBLE else View.GONE
        (datePreview.parent as? LinearLayout)?.let { dates ->
            dates.visibility = visibility
            val lp = dates.layoutParams as LinearLayout.LayoutParams
            val gap = if (showTime && showDate) (8 * overlayPreviewContext.resources.displayMetrics.density).toInt() else 0
            if (lp.marginStart != gap) { lp.marginStart = gap; dates.layoutParams = lp }
        }
        refreshIndicatorsPreview()
        previewJournalIndicators.applyColors(colors.time, radius, offsetX, offsetY, colors.shadow,
            previewPolarity())
        refreshJournalPreview()
        refreshIndicatorPositionControls()
        previewPanel.alpha = Prefs.integer(this, "opacity", 100) / 100f
        refreshClockControl()
    }

    private fun previewPolarity() =
        OverlayService.screenDarkText.takeIf { ScreenContrastPreference.enabled(this) }
            ?: contrast.background?.takeIf { Prefs.boolean(this, "autoContrast", false) }
                ?.let(ClockColors::wallpaperPolarity)

    private fun refreshIndicatorsPreview() {
        if (!::previewIndicators.isInitialized) return
        previewIndicators.update(OverlayService.indicatorStates, previewPolarity())
    }

    private fun refreshJournalPreview() {
        if (!::previewJournalIndicators.isInitialized) return
        val showExamples = activeTab == INDICATORS_TAB && JournalStore.enabled(this)
        previewJournalIndicators.placeIn(previewPanel, previewClock)
        previewJournalIndicators.applyStyle()
        previewJournalIndicators.update(review = showExamples, due = showExamples)
        previewJournalLabel.visibility = if (previewJournalIndicators.visibility == View.VISIBLE) View.VISIBLE else View.GONE
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screenContrastRequestPending = savedInstanceState?.getBoolean("screenContrastRequestPending") ?: false
        permissionSetupActive = savedInstanceState?.getBoolean("permissionSetupActive") ?: needsInitialPermissionSetup()
        showClockAfterSetup = savedInstanceState?.getBoolean("showClockAfterSetup") ?: permissionSetupActive
        setupCaptureData = savedInstanceState?.getParcelable("setupCaptureData")
        activeTab = savedInstanceState?.getInt("tab") ?: if (intent.action == ACTION_JOURNAL) JOURNAL_TAB else HOME_TAB
        // Hide the existing task too when updating from an older version.
        // The launcher remains visible; only the Recents task card is excluded.
        try {
            val tasks = (getSystemService(ACTIVITY_SERVICE) as ActivityManager).appTasks
            tasks.forEach { it.setExcludeFromRecents(true) }
        } catch (_: Exception) {
            // Some OEM task managers restrict app task operations; manifest flag still applies.
        }
        // Migrate old experimental negative coordinates; keep all other settings unchanged.
        if (Prefs.integer(this, "y", 0) < 0) Prefs.putInt(this, "y", 0)
        window.statusBarColor = base
        window.navigationBarColor = base
        // Upright head units and other broad portrait screens have room for a permanent menu.
        val windowSize = settingsWindowSize()
        val sidebar = windowSize.x * 3L >= windowSize.y * 2L || isHeadUnit()
        fun adjacentTab(step: Int) = menuEntries.getOrNull(
            menuEntries.indexOfFirst { it.page == primaryTab(activeTab) } + step
        )
        val layout = if (sidebar) LinearLayout(this) else TabSwipeLayout(this, { step -> adjacentTab(step) != null }) { step ->
            adjacentTab(step)?.let { selectTab(it.page) }
        }
        val root = layout.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(base)
        }
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(15), dp(22), dp(12))
        }
        val brand = text("◷", 31f, accent, true).apply { gravity = Gravity.CENTER }
        heading.addView(brand, LinearLayout.LayoutParams(dp(44), dp(50)))
        val brandName = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brandName.addView(text("CITYRAY CLOCK", 21f, white, true))
        brandName.addView(text("Настройки  •  $displayVersion", 12f, muted))
        heading.addView(brandName, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = actionGap })
        val headingActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageButton(this@MainActivity).apply {
                setImageResource(R.drawable.ic_support_heart)
                imageTintList = ColorStateList.valueOf(accent)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = "Поддержать автора"
                background = RippleDrawable(ColorStateList.valueOf((accent and 0x00FFFFFF) or 0x30000000),
                    shape(surfaceAlt, 12, outline), null)
                setOnClickListener { showAuthorSupport() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = actionGap })
            addView(action("?") { showHelp() }.apply {
                contentDescription = "Обучение и справка"
                textSize = 23f
                setPadding(0, 0, 0, 0)
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = actionGap })
            addView(action("Свернуть настройки") { moveTaskToBack(true) })
        }
        root.addView(heading)
        if (windowSize.x < dp(440)) {
            root.addView(headingActions, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.END
                marginEnd = dp(22)
                bottomMargin = dp(12)
            })
        } else {
            heading.addView(headingActions)
        }

        settingsScroll = ScrollView(this).apply { setFillViewport(true); isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(5), dp(18), dp(24))
        }
        pageTitle = text("", 24f, white, true).apply {
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            setPadding(0, 0, 0, dp(12))
        }
        body.addView(pageTitle, LinearLayout.LayoutParams(-1, -2))
        settingsScroll.addView(body)
        if (sidebar) {
            val columns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val items = newMenuList()
            navigationRail = items
            val rail = menuScroll(items).apply {
                background = shape(surface, 16, outline)
                isFillViewport = true
            }
            val railShare = if (windowSize.x < windowSize.y) 30 else 27
            val railWidth = minOf(dp(228), (windowSize.x * railShare / 100).coerceAtLeast(1))
            columns.addView(rail, LinearLayout.LayoutParams(railWidth, -1).apply {
                marginStart = dp(14)
                topMargin = dp(5)
                bottomMargin = dp(14)
            })
            columns.addView(settingsScroll, LinearLayout.LayoutParams(0, -1, 1f))
            root.addView(columns, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            val menuButton = action("☰  Разделы", onClick = ::showVerticalMenu).apply {
                contentDescription = "Открыть меню разделов"
            }
            root.addView(menuButton, LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = dp(18)
                bottomMargin = actionGap
            })
            root.addView(settingsScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(20))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(palette.heroStart, palette.surface)).apply {
                cornerRadius = dp(20).toFloat()
            }
        }
        hero.addView(text("Предпросмотр плавающих часов", 14f, white, true))
        gap(hero, 18)
        val previewContext = overlayPreviewContext
        previewPanel = LinearLayout(previewContext).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        timePreview = clockTextView(previewContext)
        datePreview = clockTextView(previewContext)
        dayPreview = clockTextView(previewContext)
        val dates = LinearLayout(previewContext).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        dates.addView(datePreview)
        dates.addView(dayPreview)
        previewClock = LinearLayout(previewContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(timePreview)
            addView(dates)
        }
        previewPanel.addView(previewClock)
        previewIndicators = IndicatorRow(previewContext).also {
            previewPanel.addView(it, LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = (IndicatorPosition.INITIAL_GAP_DP * previewContext.resources.displayMetrics.density).toInt()
            })
        }
        previewJournalIndicators = JournalIndicators(previewContext)
        previewJournalLabel = text("Пример предупреждений ТО", 12.5f, muted).apply {
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        previewBackground = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(HorizontalScrollView(this@MainActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(previewPanel, FrameLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-1, -2))
        }
        hero.addView(previewBackground, LinearLayout.LayoutParams(-1, -2))
        hero.addView(previewJournalLabel)
        contrastStatus = text("", 12.5f, muted).apply { setPadding(0, dp(6), 0, 0) }
        hero.addView(contrastStatus)
        overlayPreview = hero
        section = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(section)
        if (root is TabSwipeLayout) root.page = section
        setContentView(root)
        journalPrefs.registerOnSharedPreferenceChangeListener(journalContentsChanged)
        openJournalDestination(intent)
        updateNavigation()
        renderSection()
        refreshPreview()
        savedInstanceState?.let {
            val scrollY = (it.getFloat("settingsScrollDp") * resources.displayMetrics.density).roundToInt()
            settingsScroll.post { settingsScroll.scrollTo(0, scrollY) }
        }
    }

    private fun openJournalDestination(intent: Intent) {
        if (!JournalStore.enabled(this)) return
        val name = intent.getStringExtra(EXTRA_JOURNAL_DESTINATION)
        JournalDestination.entries.firstOrNull { it.name == name }?.let(journal::open)
    }

    private fun selectTab(index: Int) {
        if (index == activeTab) return
        activeTab = index
        updateNavigation()
        renderSection()
        settingsScroll.scrollTo(0, 0)
    }

    private fun primaryTab(index: Int): Int = when (index) {
        POSITION_TAB, INDICATORS_TAB, RULES_TAB -> APPEARANCE_TAB
        else -> index
    }

    private fun updateNavigation() {
        val inClock = primaryTab(activeTab) == APPEARANCE_TAB
        pageTitle.text = (if (inClock) clockEntries else menuEntries)
            .firstOrNull { it.page == activeTab }?.title ?: "Настройки"
        navigationRail?.let { rail ->
            val hadFocus = rail.hasFocus()
            populateMenu(rail, ::selectTab)?.let { selected ->
                if (hadFocus) selected.requestFocus()
                selected.post {
                    selected.requestRectangleOnScreen(Rect(0, 0, selected.width, selected.height), false)
                }
            }
        }
    }

    private fun newMenuList() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun menuScroll(items: LinearLayout) = ScrollView(this).apply {
        addView(items, FrameLayout.LayoutParams(-1, -2))
    }

    private fun showVerticalMenu() {
        val items = newMenuList()
        val dialog = dialogs.builder().setTitle("Разделы").setView(menuScroll(items))
            .setNegativeButton("Закрыть", null).create()
        val selected = populateMenu(items) { page ->
            dialog.dismiss()
            selectTab(page)
        }
        dialog.show()
        selected?.post {
            selected.requestRectangleOnScreen(Rect(0, 0, selected.width, selected.height), true)
        }
    }

    private fun populateMenu(items: LinearLayout, open: (Int) -> Unit): View? {
        items.removeAllViews()
        var activeRow: View? = null
        val inClock = primaryTab(activeTab) == APPEARANCE_TAB
        for (entry in menuEntries) {
            val isClock = entry.page == APPEARANCE_TAB
            val selected = entry.page == activeTab && !isClock
            val row = menuRow(entry, selected, isClock && inClock, open)
            items.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                if (items.childCount > 0) topMargin = actionGap
            })
            if (selected) activeRow = row
            if (isClock) {
                for (child in clockEntries) {
                    val childSelected = child.page == activeTab
                    val childRow = menuRow(child, childSelected, false, open)
                    items.addView(childRow, LinearLayout.LayoutParams(-1, -2).apply {
                        marginStart = dp(16)
                        topMargin = actionGap
                    })
                    if (childSelected) activeRow = childRow
                }
            }
        }
        return activeRow
    }

    private fun menuRow(entry: MenuEntry, selected: Boolean, inGroup: Boolean,
                        open: (Int) -> Unit): LinearLayout {
        val tint = if (selected || inGroup) accent else if (entry.icon == 0) muted else white
        val fill = when {
            selected -> palette.heroStart
            inGroup -> surfaceAlt
            else -> Color.TRANSPARENT
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(if (entry.icon == 0) 48 else 52)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            isFocusable = true
            isSelected = selected
            contentDescription = entry.title
            val states = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(fill, 11, accent))
                addState(intArrayOf(), shape(fill, 11))
            }
            background = RippleDrawable(ColorStateList.valueOf((accent and 0x00FFFFFF) or 0x30000000),
                states, shape(Color.WHITE, 11))
            addView(View(this@MainActivity).apply {
                background = shape(if (selected) accent else Color.TRANSPARENT, 2)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(3), dp(25)).apply { marginEnd = dp(7) })
            if (entry.icon != 0) {
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(entry.icon)
                    setColorFilter(tint)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
            }
            addView(text(entry.title, 15f, tint, selected || entry.icon != 0).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(0, -2, 1f))
            setOnClickListener { open(entry.page) }
        }
    }

    private fun renderSection() {
        widgetPreview = null
        homeClockStatus = null
        homeClockAction = null
        indicatorPositionControls.clear()
        temperaturePreviews.clear()
        section.removeAllViews()
        screenContrastAction = null
        screenContrastDisable = null
        if (activeTab == APPEARANCE_TAB) {
            section.addView(overlayPreview, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        }
        refreshJournalPreview()
        when (activeTab) {
            HOME_TAB -> renderHome()
            JOURNAL_TAB -> renderJournal()
            APPEARANCE_TAB -> renderClockAppearance()
            POSITION_TAB -> renderPosition()
            INDICATORS_TAB -> renderIndicators()
            RULES_TAB -> renderRules()
            WIDGET_TAB -> renderWidget()
            MEDIA_TAB -> renderMedia()
            else -> renderSystem()
        }
    }

    private fun renderHome() {
        card("Плавающие часы") { box ->
            homeClockStatus = text("", 15f, muted).also { box.addView(it) }
            gap(box, 12)
            homeClockAction = action("", true, ::toggleClock).also {
                box.addView(it, LinearLayout.LayoutParams(-1, -2))
            }
            refreshClockControl()
            addAction(box, "Настроить положение") { selectTab(POSITION_TAB) }
            val autoStart = if (Prefs.boolean(this, "autoStart", true)) "включён" else "выключен"
            addAction(box, "Автозапуск $autoStart") { selectTab(SYSTEM_TAB) }
        }
        renderGSettings()
        if (JournalStore.enabled(this)) {
            card("Обслуживание") { box ->
                addAction(box, "Открыть журнал ТО") { selectTab(JOURNAL_TAB) }
            }
        }
    }

    private fun clockIsActive() = Prefs.boolean(this, "overlayEnabled", true) && OverlayService.isActive

    private fun refreshClockControl() {
        val active = clockIsActive()
        homeClockAction?.text = if (active) "Скрыть оверлей" else "Показать оверлей"
        homeClockStatus?.text = when {
            !Settings.canDrawOverlays(this) -> "Нужно разрешение на показ поверх других окон"
            !active -> "Оверлей выключен"
            !Prefs.boolean(this, "showTime", true) && !Prefs.boolean(this, "showDate", true) -> "Оверлей включён · время и дата выключены"
            OverlayService.displayVisibility == OverlayVisibility.INDICATORS_ONLY &&
                OverlayService.indicatorsVisible -> "Правила показа оставили только индикаторы"
            OverlayService.displayVisibility == OverlayVisibility.INDICATORS_ONLY -> "Часы скрыты правилами показа"
            OverlayService.displayHiddenMask != 0 -> "Оверлей включён · действуют правила показа"
            else -> "Оверлей включён"
        }
    }

    private fun toggleClock() {
        val service = Intent(this, OverlayService::class.java)
        if (clockIsActive()) {
            Prefs.putBool(this, "overlayEnabled", false)
            stopService(service)
            refreshClockControl()
        } else if (!Settings.canDrawOverlays(this)) {
            openOverlayPermission()
        } else {
            Prefs.putBool(this, "overlayEnabled", true)
            startService(service.setAction(OverlayService.ACTION_SHOW))
            moveTaskToBack(true)
        }
    }

    private fun renderTapAction() {
        card("Нажатие на время или дату") { box ->
            val choices = RadioGroup(this)
            val selected = ClockTapAction.read(this)
            for (choice in ClockTapAction.entries) {
                val button = RadioButton(this).apply {
                    id = View.generateViewId()
                    text = choice.label
                    textSize = 15f
                    setTextColor(white)
                    buttonTintList = ColorStateList.valueOf(accent)
                    minHeight = dp(48)
                    isEnabled = choice == ClockTapAction.SETTINGS || JournalStore.enabled(this@MainActivity)
                    setOnClickListener { ClockTapAction.save(this@MainActivity, choice) }
                }
                choices.addView(button)
                if (choice == selected) choices.check(button.id)
            }
            box.addView(choices)
        }
    }

    private fun scrollToJournalItem(target: View) {
        target.post {
            if (!target.isAttachedToWindow || activeTab != JOURNAL_TAB) return@post
            val bounds = Rect(0, 0, target.width, target.height)
            settingsScroll.offsetDescendantRectToMyCoords(target, bounds)
            settingsScroll.smoothScrollTo(0, (bounds.top - dp(12)).coerceAtLeast(0))
        }
    }

    private fun renderJournal() {
        if (JournalStore.enabled(this)) journal.render(section)
        card("Настройки журнала ТО") { box ->
            settingSwitch(box, "Включить журнал ТО", "Записи, напоминания и учёт пробега и моточасов",
                JournalStore.ENABLED_KEY, true) { enabled ->
                if (!enabled) {
                    ClockTapAction.save(this, ClockTapAction.SETTINGS)
                    stopService(Intent(this, JournalMonitor::class.java))
                } else if (JournalStore.monitorWanted(this)) {
                    JournalMonitor.start(this)
                }
                DiagnosticLog.record(this, "journal", if (enabled) "enabled" else "disabled")
                renderSection()
            }
            addAction(box, "Выгрузить журнал в Excel (.xlsx)", onClick = ::requestJournalExcel)
        }
    }

    private fun renderMedia() {
        val m = MediaStripSettings
        card("Плавающая медиаполоска", "Текущий источник, название и исполнитель") { box ->
            settingSwitch(box, "Показывать медиаполоску", "При выключении мониторинг медиасессий полностью останавливается.", m.ENABLED, false) { enabled ->
                ClockMediaListener.syncComponent(this, enabled)
                if (enabled && !notificationMediaAccess()) openMediaAccess()
            }
            settingSwitch(box, "Скрывать без воспроизведения", "Полоска исчезает при паузе и отсутствии активного воспроизведения. Мониторинг продолжает работать для автоматического появления.", m.HIDE_IDLE, false)
            settingSwitch(box, "Две строки", "Вверху проигрыватель и состояние, внизу исполнитель и композиция. Две независимые бегущие строки.", m.TWO_LINES, false)
            settingSwitch(box, "Название проигрывателя", "Скрыть название источника; пустая верхняя строка убирается.", m.SHOW_PLAYER, true)
            settingSwitch(box, "Статус воспроизведения", "Показывать пиктограмму воспроизведения или паузы.", m.SHOW_STATUS, true)
            settingSwitch(box, "Иконка активного приложения", "Для штатного источника — значок медиаприложения, если доступен.", m.SHOW_ICON, true)
            settingSwitch(box, "Перемещение пальцем", "Разрешить перетаскивание полоски отдельно от часов.", m.MOVABLE, true)
            addAction(box, if (notificationMediaAccess()) "Доступ к уведомлениям выдан" else "Разрешить доступ к уведомлениям") {
                if (m.enabled(this)) { ClockMediaListener.syncComponent(this, true); openMediaAccess() }
                else Toast.makeText(this, "Сначала включи медиаполоску", Toast.LENGTH_SHORT).show()
            }
            note(box, "Разрешение нужно выдать Cityray Floating Clock. Обложки не загружаются.")
        }
        card("Размеры и положение") { box ->
            slider(box, "Ширина строки", m.WIDTH, 150, 1000, 360, " dp")
            slider(box, "Высота одной строки", m.HEIGHT, 22, 100, 38, " dp")
            slider(box, "Размер текста", m.SIZE, 10, 36, 16, " sp")
            slider(box, "Скругление", m.RADIUS, 0, 32, 13, " dp")
            slider(box, "Толщина рамки", m.BORDER_DP, 0, 5, 1, " dp")
            slider(box, "Размер иконки приложения", m.ICON_SIZE, 12, 72, 19, " dp")
            slider(box, "Отступ после иконки", m.ICON_GAP, 0, 22, 7, " dp")
            slider(box, "Внутренние отступы", m.PADDING, 2, 28, 9, " dp")
            slider(box, "Скорость бегущей строки", m.SPEED, 15, 130, 45, " dp/с")
            val screen = realDisplaySize()
            val sizes = indicatorSizes()
            addIndicatorPosition(box, m.position, screen, sizes.getValue(m.position), initialIndicatorPositions(screen, sizes).getValue(m.position))
            note(box, "При включённом названии проигрывателя двухстрочный режим удваивает высоту. Размер иконки ограничен высотой одной строки. Координаты доступны по всей площади экрана с учётом размеров окна.")
        }
        card("Цвета и прозрачность") { box ->
            colorSetting(box, "Цвет фона", m.BACKGROUND, m.DEFAULT_BACKGROUND, opaque = true)
            slider(box, "Непрозрачность фона", m.BG_ALPHA, 0, 255, m.defaultBgAlpha(this), " /255")
            colorSetting(box, "Цвет рамки", m.BORDER_COLOR, 0xFF88C8FF.toInt(), opaque = true)
            slider(box, "Непрозрачность рамки", m.BORDER_ALPHA, 0, 255, 165, " /255")
            colorSetting(box, "Цвет текста", m.COLOR, Color.WHITE)
        }
        card("Тень текста медиаполоски", "Только буквы, без подложки, рамки и пиктограмм.") { box -> shadowControls(box, ElementShadow.MEDIA, true) }
    }

    private val temperaturePreviews = mutableMapOf<TemperatureKind, TemperatureBadge>()

    private fun renderTemperatureSettings(box: LinearLayout, kind: TemperatureKind, screen: Point,
                                          sizes: Map<IndicatorPosition.Keys, Point>, initial: Map<IndicatorPosition.Keys, IndicatorPosition>) {
        settingSwitch(box, "Показывать температуру", "Штатный датчик ECARX, целые градусы", kind.enabled, false)
        val choices = RadioGroup(this)
        TemperatureKind.styles.forEachIndexed { index, name ->
            val button = RadioButton(this).apply {
                id = View.generateViewId(); text = name; textSize = 15f; setTextColor(white)
                buttonTintList = ColorStateList.valueOf(accent); minHeight = dp(42)
                setOnClickListener { Prefs.putInt(this@MainActivity, kind.style, index); sendUpdate() }
            }
            choices.addView(button)
            if (kind.style(this) == index) choices.check(button.id)
        }
        box.addView(choices)
        slider(box, "Размер пиктограммы", kind.iconSize, 10, 64, 24, " dp")
        slider(box, "Размер цифр", kind.textSize, 10, 64, 18, " dp")
        colorSetting(box, "Цвет пиктограммы", kind.iconColor, Color.WHITE)
        colorSetting(box, "Цвет температуры", kind.textColor, kind.defaultColor)
        settingSwitch(box, "Автоконтраст", "Белый и чёрный меняются по фону, если автоконтраст часов включён", kind.autoContrast, true)
        settingSwitch(box, "Перемещение пальцем", "Разрешить перетаскивание индикатора", kind.movable, true)
        addIndicatorPosition(box, kind.position, screen, sizes.getValue(kind.position), initial.getValue(kind.position))
        gap(box, 12)
        note(box, "Тень пиктограммы и температуры")
        shadowControls(box, kind.shadowPrefix, true)
        note(box, "При отсутствии достоверных данных значок скрывается.")
    }

    private val expandedIndicators = mutableSetOf<String>()
    private fun foldCard(title: String, description: String? = null, contents: (LinearLayout) -> Unit) {
        card(title, description) { outer ->
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val toggle = action(if (title in expandedIndicators) "Свернуть ▲" else "Настроить ▼", false) {
                if (!expandedIndicators.add(title)) expandedIndicators.remove(title)
                renderSection()
            }
            outer.addView(toggle, LinearLayout.LayoutParams(-1,-2))
            if (title in expandedIndicators) {
                outer.addView(inner, LinearLayout.LayoutParams(-1,-2))
                gap(inner, 10)
                contents(inner)
            }
        }
    }
    private fun shadowControls(box: LinearLayout, prefix: String, copy: Boolean) {
        val a = ElementShadow.defaults(this,prefix)
        slider(box, "Ширина тени", prefix+"width", 0, 12, a.width.coerceIn(0,12), " px")
        slider(box, "Размытие тени", prefix+"blur", 0, 30, a.blur.coerceIn(0,30), " px")
        slider(box, "Смещение X", prefix+"x", -15, 15, a.x.coerceIn(-15,15), " px")
        slider(box, "Смещение Y", prefix+"y", -15, 15, a.y.coerceIn(-15,15), " px")
        colorSetting(box, "Цвет тени", prefix+"color", a.color)
        if (copy) addAction(box, "Скопировать с часов") {
            ElementShadow.write(this,prefix,ElementShadow.clock(this))
            sendUpdate()
            renderSection()
        }
    }
    private fun renderIndicators() {
        foldCard("Внешний вид индикаторов") { box ->
            note(box, "Каждый индикатор можно перетащить отдельно или выставить его координаты в настройках ниже.")
            gap(box, 12)
            slider(box, "Размер Wi-Fi, Bluetooth и GPS", Indicator.SIZE, 10, 48, 18, " dp")
            note(box, "Белые и чёрные значки подстраиваются под фон при включённом автоконтрасте.")
            shadowControls(box, ElementShadow.INDICATOR, true)
            gap(box, 12)
            addAction(box, "Выровнять все индикаторы по Y") { alignIndicatorsVertically() }
            note(box, "По центру часов, без изменения X. Индикаторы с одинаковым X могут перекрыться.")
        }
        val screen = realDisplaySize()
        val sizes = indicatorSizes()
        val initial = initialIndicatorPositions(screen, sizes)
        for (indicator in Indicator.entries) {
            val detail = when (indicator) {
                Indicator.WIFI -> "Подключение к сети Wi-Fi"
                Indicator.BLUETOOTH -> "Соединение с устройством Bluetooth"
                Indicator.GPS -> "Свежая позиция по спутникам"
            }
            foldCard(indicator.label, detail) { box ->
                settingSwitch(box, "Показывать значок", "Нажатие открывает настройки Android", indicator.visibilityKey, false) { enabled ->
                    if (enabled && indicator == Indicator.GPS && !IndicatorMonitor.canUseGps(this)) {
                        requestGpsAccess()
                    }
                }
                val keys = indicator.positionKeys
                addIndicatorPosition(box, keys, screen, sizes.getValue(keys), initial.getValue(keys))
                SignalState.entries.forEach { state ->
                    colorSetting(box, indicator.stateLabel(state), indicator.colorKey(state), indicator.defaultColor(state))
                }
                if (indicator == Indicator.WIFI) {
                    settingSwitch(box, "Проверять белые списки", "Восклицательный знак при вероятной фильтрации Wi-Fi или мобильного интернета.", WhitelistMonitor.ENABLED, false)
                    colorSetting(box, "Цвет восклицательного знака", Indicator.WHITELIST_WARNING_COLOR, Indicator.DEFAULT_WHITELIST_WARNING_COLOR, opaque = true)
                    note(box, "Значок с ! по центру — вероятная фильтрация. Остальные состояния сети доступны только в отчёте. Проверки не обходят блокировки.")
                    note(box, "Алгоритм определения")
                    val networkChoices = RadioGroup(this)
                    for (mode in WhitelistMode.entries) {
                        val button = RadioButton(this).apply {
                            id = android.view.View.generateViewId()
                            text = mode.label + if (mode == WhitelistMode.NORMAL) " — 1–2 запроса" else " — расширенная проверка"
                            setTextColor(white)
                            textSize = 14f
                            buttonTintList = ColorStateList.valueOf(accent)
                        }
                        networkChoices.addView(button)
                        if (WhitelistMode.read(this) == mode) networkChoices.check(button.id)
                        button.setOnClickListener {
                            Prefs.putString(this, WhitelistMode.KEY, mode.name)
                            sendUpdate()
                        }
                    }
                    box.addView(networkChoices)
                    gap(box, 8)
                    addAction(box, "Проверить доступность интернета") { runNetworkCheck() }
                    addAction(box, "Последний автоматический отчёт") {
                        val report = WhitelistCheck.latestAutomatic
                        if (report == null) Toast.makeText(this, "Автоматических проверок ещё нет", Toast.LENGTH_SHORT).show()
                        else showNetworkReport(report)
                    }
                }
                if (indicator == Indicator.GPS && !IndicatorMonitor.canUseGps(this)) {
                    gap(box, 8)
                    addAction(box, "Разрешить точное местоположение") { requestGpsAccess() }
                }
            }
        }
        for (kind in TemperatureKind.entries) {
            foldCard(kind.label) { box -> renderTemperatureSettings(box, kind, screen, sizes, initial) }
        }
        val journalEnabled = JournalStore.enabled(this)
        foldCard("Внешний вид предупреждений ТО", if (journalEnabled) null else "Журнал ТО выключен") { box ->
            settingSwitch(box, "Подписи", "Пробег и ТО рядом со значками",
                JournalIndicators.SHOW_LABELS, true, "Аа")
            slider(box, "Размер значков и подписей", JournalIndicators.SIZE,
                10, 32, JournalIndicators.DEFAULT_SIZE, " sp", "±")
        }
        for (symbol in JournalSymbol.entries) {
            val title = if (symbol == JournalSymbol.ODOMETER) "Проверка пробега" else "Напоминания о ТО"
            val detail = if (symbol == JournalSymbol.ODOMETER) "При необходимости сверить одометр"
                else "Когда подошёл срок обслуживания"
            foldCard(title, if (journalEnabled) detail else "Журнал ТО выключен") { box ->
                val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                box.addView(controls, LinearLayout.LayoutParams(-1, -2))
                settingSwitch(controls, "Показывать предупреждение", detail, symbol.visibilityKey, true, symbol = symbol)
                val keys = symbol.positionKeys
                addIndicatorPosition(controls, keys, screen, sizes.getValue(keys), initial.getValue(keys))
                colorSetting(controls, "Цвет значка", symbol.colorKey, symbol.defaultColor, symbol)
                if (!journalEnabled) {
                    setControlsDisabled(controls)
                    controls.alpha = 0.45f
                }
            }
        }
    }

    private fun setControlsDisabled(view: View) {
        view.isEnabled = false
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) setControlsDisabled(view.getChildAt(index))
        }
    }

    private fun notificationMediaAccess(): Boolean = try {
        val name = ComponentName(this, ClockMediaListener::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(name)
        } else {
            Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it) == name }
        }
    } catch (_: RuntimeException) { false }

    private fun openMediaAccess() {
        try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        catch (_: RuntimeException) { Toast.makeText(this, "Открой доступ к уведомлениям в настройках Android", Toast.LENGTH_LONG).show() }
    }

    private fun requestGpsAccess() {
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQUEST_GPS_INDICATOR
        )
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_GPS_INDICATOR) return
        sendUpdate()
        if (activeTab == INDICATORS_TAB) renderSection()
        refreshPermissionSetup()
    }

    private fun renderClockAppearance() {
        card("Шрифт и размеры", "Шрифт общий для плавающих часов и виджета.") { box ->
            fontPicker(box)
            gap(box, 15)
            slider(box, "Размер часов", "timeSize", 16, 100, 42, " sp")
            slider(box, "Размер даты", "dateSize", 10, 48, 18, " sp")
            settingSwitch(box, "Показывать часы", "Отображение времени в плавающем оверлее", "showTime", true)
            settingSwitch(box, "Показывать дату", "Дата и день недели; могут отображаться без времени", "showDate", true)
        }
        if (Build.VERSION.SDK_INT >= 27) {
            card("Контраст") { box ->
                val control = action("Запустить автоконтраст по экрану", true) {
                    if (OverlayService.screenCaptureActive) {
                        ScreenContrastPreference.setEnabled(this, false)
                        sendUpdate()
                    } else {
                        requestScreenContrast()
                    }
                }
                screenContrastAction = control
                box.addView(control, LinearLayout.LayoutParams(-1, -2))
                screenContrastDisable = action("Выключить автоконтраст по экрану") {
                    ScreenContrastPreference.setEnabled(this, false)
                    sendUpdate()
                }.also {
                    addActionControl(box, it)
                }
                gap(box, 8)
                note(box, "Цвет надписи зависит от фона под часами.")
                gap(box, 14)
                settingSwitch(box, "Автоконтраст по обоям",
                    "Применяется, когда захват экрана недоступен",
                    "autoContrast", false)
            }
            refreshPreview()
        }
        renderGSettings()
        card("Часы · цвет и тень", "Ручной цвет применяется, когда автоконтраст не определил фон.") { box ->
            colorSetting(box, "Цвет часов", "timeColor", Color.WHITE)
            textColorPresets(box, "timeColor", listOf(Color.WHITE, 0xFFE5B76B.toInt(), 0xFF8EDBFF.toInt()))
            colorSetting(box, "Цвет тени часов", "shadowColor", 0x99000000.toInt())
            slider(box, "Ширина тени", SHADOW_WIDTH, 0, 12, 0, " px")
            slider(box, "Размытие тени", "shadowRadius", 0, 30, 4, " px")
            slider(box, "Смещение X", "shadowX", -15, 15, 1, " px")
            slider(box, "Смещение Y", "shadowY", -15, 15, 1, " px")
        }
        card("Дата · цвет и тень", "Отдельное оформление даты и дня недели.") { box ->
            colorSetting(box, "Цвет даты", "dateColor", 0xFFD0D6DC.toInt())
            textColorPresets(box, "dateColor", listOf(0xFFD0D6DC.toInt(), 0xFFE5B76B.toInt(), 0xFFB7E8FF.toInt()))
            shadowControls(box, ElementShadow.DATE, false)
            addAction(box, "Скопировать с часов") {
                Prefs.putInt(this, "dateColor", Prefs.integer(this, "timeColor", Color.WHITE))
                ElementShadow.write(this, ElementShadow.DATE, ElementShadow.clock(this))
                sendUpdate()
                renderSection()
            }
        }
        card("Общая прозрачность", "Сохраняет прежнее действие на оверлей и виджет.") { box ->
            slider(box, "Непрозрачность", "opacity", 10, 100, 100, "%")
        }
    }

    private fun textColorPresets(box: LinearLayout, key: String, colors: List<Int>) {
        gap(box, 12)
        note(box, "Быстрые цветовые схемы")
        gap(box, 8)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Белый", "Янтарь", "Лёд").forEachIndexed { i, label ->
            row.addView(action(label) {
                Prefs.putInt(this, key, colors[i])
                sendUpdate()
                renderSection()
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (i != 2) marginEnd = actionGap })
        }
        box.addView(row)
    }

    private fun renderWidget() {
        card("Виджет на главном экране") { box ->
            val preview = ClockWidgetPreview(this, overlayPreviewContext).apply {
                background = shape(0xFF707986.toInt(), 12, outline)
                clipToOutline = true
            }
            widgetPreview = preview
            box.addView(preview, LinearLayout.LayoutParams(-1, dp(112)).apply { bottomMargin = dp(16) })
            val settings = ClockWidgetSettings.read(this)
            settingSwitch(box, "Показывать дату", "Дата и день недели", ClockWidgetSettings.SHOW_DATE, true)
            addAction(box, "Расположение даты · ${settings.position.label}") {
                val positions = WidgetDatePosition.entries
                dialogs.builder()
                    .setTitle("Расположение даты")
                    .setSingleChoiceItems(positions.map { it.label }.toTypedArray(), settings.position.ordinal) { dialog, index ->
                        Prefs.putString(this, ClockWidgetSettings.DATE_POSITION, positions[index].key)
                        dialog.dismiss()
                        renderSection()
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
            gap(box, 12)
            slider(box, "Размер времени", ClockWidgetSettings.TIME_SIZE, 16, 100,
                ClockWidgetSettings.DEFAULT_TIME_SIZE, " sp")
            slider(box, "Размер даты", ClockWidgetSettings.DATE_SIZE, 10, 48,
                ClockWidgetSettings.DEFAULT_DATE_SIZE, " sp")
            colorSetting(box, "Цвет текста виджета", ClockWidgetSettings.TEXT_COLOR, ClockWidgetSettings.DEFAULT_TEXT_COLOR)
            gap(box, 12)
            addAction(box, "Общий шрифт часов и виджета") { selectTab(APPEARANCE_TAB) }
        }
        card("Тень виджета", "Независимо от плавающих часов.") { box -> shadowControls(box, ElementShadow.WIDGET, false) }
        card("Предупреждения ТО на виджете") { box ->
            settingSwitch(box, "Перед часами", "Поместить предупреждения слева от часов",
                JournalIndicators.BEFORE_CLOCK, true, "↔")
            settingSwitch(box, "В столбик", "Если выключено, значки идут в строку",
                JournalIndicators.STACKED, true, "↕")
            slider(box, "Расстояние между значками", JournalIndicators.SPACING,
                0, JournalIndicators.MAX_SPACING, 0, " dp")
        }
    }

    private fun renderGSettings() {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.R) return
        card("G Settings и автоконтраст") { box ->
            note(box, "Откройте G Settings → Telnet (root) и выполните две команды по порядку. Первая выдаёт разрешение на захват экрана, вторая проверяет результат. В ответе должно быть PROJECT_MEDIA: allow.")
            gap(box, 8)
            addAction(box, "Скачать G Settings", onClick = ::openGSettingsDownload)
            gap(box, 8)
            addTelnetCommands(box,
                "cmd appops set $packageName PROJECT_MEDIA allow\n" +
                    "cmd appops get $packageName PROJECT_MEDIA")
            gap(box, 8)
            note(box, "Оставьте включёнными автозапуск часов и автоконтраст по экрану. Разрешение нужно выдать один раз, чтобы захват восстанавливался после перезагрузки без диалога.")
            gap(box, 8)
            note(box, "Чтобы отозвать разрешение, остановите автоконтраст и выполните команду ниже.")
            gap(box, 8)
            addTelnetCommands(box, "cmd appops set $packageName PROJECT_MEDIA default")
        }
    }

    private fun openGSettingsDownload() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(G_SETTINGS_DOWNLOAD)))
        } catch (_: android.content.ActivityNotFoundException) {
            getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("G Settings", G_SETTINGS_DOWNLOAD))
            Toast.makeText(this, "Браузер недоступен. Ссылка скопирована", Toast.LENGTH_LONG).show()
        }
    }

    private fun addTelnetCommands(layout: LinearLayout, commands: String) {
        val commandView = text(commands, 13f).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = shape(surfaceAlt, 8, outline)
        }
        layout.addView(commandView, LinearLayout.LayoutParams(-1, -2))
    }

    private fun renderPosition() {
        card("Перемещение", "Разместите плавающие часы и зафиксируйте их.") { box ->
            settingSwitch(box, "Свободное перемещение", "Перетаскивание пальцем", "movable", true)
            settingSwitch(box, "Примагничивание к верху", "Автоматическое выравнивание при перетаскивании", "snapTop", true)
            slider(box, "Зона примагничивания", "snapDistance", 4, 100, 28, " dp")
        }
        renderTapAction()
        card("Зоны нажатия", "Настройте дополнительную область под часами и индикаторами.") { box ->
            settingSwitch(box, "Показать границы зон", "Рамки можно убрать после настройки",
                ClockTapArea.SHOW_BORDER, false)
            slider(box, "Высота зон", ClockTapArea.HEIGHT, 0, ClockTapArea.MAX_HEIGHT,
                ClockTapArea.DEFAULT_HEIGHT, " px")
            slider(box, "Расширение по бокам", ClockTapArea.SIDE, 0, ClockTapArea.MAX_SIDE,
                ClockTapArea.DEFAULT_SIDE, " px")
        }
        card("Точные координаты", "Ось X направлена вправо, Y вниз. Значения в пикселях.") { box ->
            val bounds = coordinateLimits()
            slider(box, "Ось X", "x", 0, bounds.x, 80, " px", fineStep = true)
            val y = slider(box, "Ось Y", "y", 0, bounds.y, 0, " px", fineStep = true)
            addAction(box, "Выровнять по верхнему краю (Y = 0)") {
                Prefs.putInt(this, "y", 0)
                y.progress = 0
                sendUpdate()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun realDisplaySize() = Point().also { windowManager.defaultDisplay.getRealSize(it) }

    private fun coordinateLimits(): Point {
        val displaySize = realDisplaySize()
        refreshPreview()
        val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        previewClock.measure(free, free)
        return Point(
            (displaySize.x - previewClock.measuredWidth - 8).coerceAtLeast(0),
            (displaySize.y - previewClock.measuredHeight).coerceAtLeast(0)
        )
    }

    private fun indicatorSizes(): Map<IndicatorPosition.Keys, Point> {
        val size = Indicator.windowSize(overlayPreviewContext)
        return buildMap {
            for (indicator in Indicator.entries) put(indicator.positionKeys, Point(size, size))
            put(MediaStripSettings.position, MediaStripSettings.dimensions(overlayPreviewContext, realDisplaySize()))
            for (kind in TemperatureKind.entries) put(kind.position, TemperatureBadge(overlayPreviewContext, kind).indicatorSize())
            for ((symbol, badge) in previewJournalIndicators.widgetBadges()) {
                put(symbol.positionKeys, badge.indicatorSize())
            }
        }
    }

    private fun initialIndicatorPositions(
        screen: Point, sizes: Map<IndicatorPosition.Keys, Point>
    ): Map<IndicatorPosition.Keys, IndicatorPosition> {
        val face = previewClock.indicatorSize()
        val clock = ClockTapArea(Prefs.integer(this, "x", 80), Prefs.integer(this, "y", 0), face.x + 8, face.y)
        val badgeSizes = JournalSymbol.entries.associateWith { sizes.getValue(it.positionKeys) }
        return IndicatorLocations.initial(overlayPreviewContext, screen, clock, badgeSizes) +
            (MediaStripSettings.position to MediaStripSettings.initial(overlayPreviewContext, screen, clock)) +
            TemperatureKind.initial(overlayPreviewContext, screen, clock, TemperatureKind.entries.associateWith { sizes.getValue(it.position) })
    }

    private fun alignIndicatorsVertically() {
        refreshPreview()
        val screen = realDisplaySize()
        val sizes = indicatorSizes()
        val initial = initialIndicatorPositions(screen, sizes)
        val clockHeight = previewClock.indicatorSize().y
        val prefs = Prefs.storage(this)
        val clockY = prefs.getInt("y", 0).coerceAtLeast(0)
        val editor = prefs.edit()
        for ((keys, size) in sizes) {
            val current = keys.read(prefs, initial.getValue(keys))
            val aligned = current.alignVertically(clockY, clockHeight, size.y, screen.y)
            // Initialize missing X only; never change an existing horizontal coordinate.
            if (!prefs.contains(keys.x)) editor.putInt(keys.x, current.x)
            editor.putInt(keys.y, aligned.y)
        }
        editor.apply()
        refreshIndicatorPositionControls()
        sendUpdate()
    }

    private fun addIndicatorPosition(
        box: LinearLayout, keys: IndicatorPosition.Keys, screen: Point, size: Point, initial: IndicatorPosition
    ) {
        val (maxX, maxY) = IndicatorPosition(screen.x, screen.y).fit(screen.x, screen.y, size.x, size.y)
        val prefs = Prefs.storage(this)
        fun current(): IndicatorPosition {
            val fallback = indicatorPositionControls[keys]?.let { (x, y) -> IndicatorPosition(x.progress, y.progress) }
            return keys.read(prefs, fallback ?: initial)
        }
        val x = slider(box, "Положение по горизонтали (X)", keys.x, 0, maxX, initial.x, " px",
            fineStep = true, showDefault = false, saveValue = { value ->
                prefs.edit().putPosition(keys, current().copy(x = value)).apply()
            })
        val y = slider(box, "Положение по вертикали (Y)", keys.y, 0, maxY, initial.y, " px",
            fineStep = true, showDefault = false, saveValue = { value ->
                prefs.edit().putPosition(keys, current().copy(y = value)).apply()
            })
        indicatorPositionControls[keys] = x to y
    }

    private fun refreshIndicatorPositionControls() {
        if (indicatorPositionControls.isEmpty()) return
        val screen = realDisplaySize()
        val sizes = indicatorSizes()
        val prefs = Prefs.storage(this)
        val initial = if (indicatorPositionControls.keys.any { !it.isSaved(prefs) }) {
            initialIndicatorPositions(screen, sizes)
        } else emptyMap()
        for ((keys, controls) in indicatorPositionControls) {
            val (x, y) = controls
            val size = sizes.getValue(keys)
            val (maxX, maxY) = IndicatorPosition(screen.x, screen.y).fit(screen.x, screen.y, size.x, size.y)
            val position = keys.read(prefs, initial[keys] ?: IndicatorPosition(0, 0))
                .fit(screen.x, screen.y, size.x, size.y)
            x.max = maxX
            y.max = maxY
            x.progress = position.x
            y.progress = position.y
        }
    }

    private data class AppChoice(val name: String, val pkg: String, val icon: Drawable?)

    private fun renderRules() {
        card("Правила отображения",
            "Для каждого приложения выберите элементы оверлея, которые нужно скрывать.") { box ->
            val count = AppVisibilityRules.read(this).size
            note(box, if (count == 0) "Исключений пока нет" else "Настроено приложений: $count")
            gap(box, 8)
            addAction(box, "Выбрать приложения") { editAppList() }
        }
        card("Разрешение Android", "Для отслеживания открытого приложения нужен доступ к статистике использования.") { box ->
            addAction(box, "Открыть доступ к статистике") {
                try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                catch (_: Exception) { Toast.makeText(this, "Недоступно на этой ГУ", Toast.LENGTH_LONG).show() }
            }
            gap(box, 11)
            note(box, "Некоторые оболочки Geely могут не показывать все приложения. Существующие сохранённые правила не удаляются.")
        }
    }

    private fun ruleIcon(element: OverlayElement, selected: Boolean, size: Int) = ImageView(this).apply {
        val res = when (element) {
            OverlayElement.TIME -> R.drawable.ic_rule_clock
            OverlayElement.DATE -> R.drawable.ic_rule_date
            OverlayElement.OUTSIDE -> R.drawable.ic_rule_outside
            OverlayElement.INSIDE -> R.drawable.ic_rule_inside
            OverlayElement.WIFI -> R.drawable.ic_rule_wifi
            OverlayElement.BLUETOOTH -> R.drawable.ic_rule_bluetooth
            OverlayElement.GPS -> R.drawable.ic_rule_gps
            OverlayElement.MEDIA -> R.drawable.ic_rule_media
            OverlayElement.JOURNAL -> R.drawable.ic_rule_journal
        }
        setImageResource(res)
        setColorFilter(if (selected) accent else muted)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = element.label
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginEnd = dp(5) }
    }

    private fun editAppList() {
        val pm = packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = pm.queryIntentActivities(query, 0).map { info ->
            AppChoice(info.loadLabel(pm).toString(), info.activityInfo.packageName,
                try { info.loadIcon(pm) } catch (_: Exception) { null })
        }.distinctBy { it.pkg }
        val chosen = AppVisibilityRules.read(this).toMutableMap()
        val elements = OverlayElement.entries.filter { it != OverlayElement.JOURNAL || JournalStore.enabled(this) }
        val availableMask = elements.fold(0) { mask, element -> mask or element.bit }
        val carPlay = "com.autolink.carplay.app"
        fun resolveChoice(pkg: String): AppChoice {
            val info = try { pm.getApplicationInfo(pkg, 0) } catch (_: Exception) { null }
            val label = when {
                pkg == carPlay -> if (info != null) "Apple CarPlay" else "Apple CarPlay (пакет не обнаружен)"
                info != null -> try { pm.getApplicationLabel(info).toString() } catch (_: Exception) { pkg }
                else -> pkg
            }
            return AppChoice(label, pkg, try { info?.let { pm.getApplicationIcon(it) } } catch (_: Exception) { null })
        }
        val known = linkedMapOf(carPlay to resolveChoice(carPlay))
        for (app in found) if (app.pkg !in known) known[app.pkg] = app
        for (pkg in chosen.keys) if (pkg !in known) known[pkg] = resolveChoice(pkg)
        val ordinary = known.keys.toMutableSet()
        var additionalLoaded = false
        var showAdditional = false
        var expanded: String? = null
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
            setBackgroundColor(base)
        }
        note(container, "Раскройте приложение. Включённый переключатель означает, что элемент будет скрыт.")
        gap(container, 8)
        val search = EditText(dialogs.context).apply {
            hint = "Название или имя пакета"
            setSingleLine(true)
            setTextColor(white); setHintTextColor(muted)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = shape(surfaceAlt, 12, outline)
        }
        container.addView(search, LinearLayout.LayoutParams(-1, dp(48)))
        gap(container, 8)
        val additional = Switch(dialogs.context).apply {
            text = "Приложения без иконки запуска"
            setTextColor(white)
            thumbTintList = ColorStateList.valueOf(0xFFE1F4FF.toInt())
            trackTintList = ColorStateList.valueOf(outline)
            minHeight = dp(46)
        }
        container.addView(additional)
        val manual = action("Добавить по имени пакета") {}
        container.addView(manual, LinearLayout.LayoutParams(-1, -2))
        gap(container, 8)
        val number = text("", 13f, muted)
        container.addView(number)
        gap(container, 6)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scrolling = ScrollView(this).apply { addView(rows); isFillViewport = false }
        container.addView(scrolling, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.48f).toInt()))
        data class RuleCard(val header: View, val arrow: TextView, val summary: LinearLayout, val details: LinearLayout, val card: LinearLayout)
        val cards = mutableMapOf<String, RuleCard>()
        fun current(pkg: String) = chosen[pkg] ?: 0
        fun saveMask(pkg: String, mask: Int) {
            if (mask == 0) chosen.remove(pkg) else chosen[pkg] = mask
        }
        fun refreshSummary(pkg: String) {
            val item = cards[pkg] ?: return
            item.summary.removeAllViews()
            val hidden = elements.filter { AppVisibilityRules.hidden(current(pkg), it) }
            item.summary.contentDescription = if (hidden.isEmpty()) "Все элементы разрешены" else
                "Скрываются: " + hidden.joinToString { it.label }
            if (hidden.isEmpty()) item.summary.addView(text("Все элементы разрешены", 12f, muted))
            else {
                // Three compact rows at most; no horizontal clipping on narrow settings screens.
                hidden.chunked(5).forEach { group ->
                    val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    for (element in group) line.addView(ruleIcon(element, true, 18))
                    item.summary.addView(line)
                }
                item.summary.addView(text("Скрыто: ${hidden.size}", 11f, accent))
            }
            number.text = "Настроено: ${chosen.size}  ·  Найдено: ${rows.childCount}"
        }
        fun setExpanded(pkg: String?) {
            expanded?.let { old ->
                cards[old]?.let { item ->
                    item.details.removeAllViews(); item.details.visibility = View.GONE
                    item.arrow.text = "⌄"
                    item.card.background = shape(surface, 16, if (current(old) and availableMask != 0) accent else outline)
                }
            }
            expanded = pkg
            val item = pkg?.let(cards::get) ?: return
            item.arrow.text = "⌃"
            item.card.background = shape(surface, 16, accent)
            item.details.visibility = View.VISIBLE
            val controls = mutableMapOf<OverlayElement, Switch>()
            var bulk = false
            for (element in elements) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                }
                row.addView(ruleIcon(element, false, 24))
                row.addView(text(element.label, 14f, white), LinearLayout.LayoutParams(0, -2, 1f))
                val toggle = Switch(this).apply {
                    isChecked = AppVisibilityRules.hidden(current(pkg), element)
                    contentDescription = "Скрывать: " + element.label
                    thumbTintList = ColorStateList.valueOf(0xFFE1F4FF.toInt())
                    trackTintList = ColorStateList.valueOf(if (isChecked) accent else outline)
                    setOnCheckedChangeListener { _, checked ->
                        trackTintList = ColorStateList.valueOf(if (checked) accent else outline)
                        if (!bulk) {
                            saveMask(pkg, AppVisibilityRules.set(current(pkg), element, checked))
                            refreshSummary(pkg)
                        }
                    }
                }
                controls[element] = toggle
                row.addView(toggle)
                row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
                item.details.addView(row)
            }
            fun bulkSet(hide: Boolean) {
                // Preserve a saved journal rule while the journal is globally disabled.
                saveMask(pkg, if (hide) current(pkg) or availableMask else current(pkg) and availableMask.inv())
                bulk = true
                for ((element, control) in controls) control.isChecked = AppVisibilityRules.hidden(current(pkg), element)
                bulk = false
                refreshSummary(pkg)
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(action("Скрыть всё") { bulkSet(true) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            actions.addView(action("Показать всё") { bulkSet(false) }, LinearLayout.LayoutParams(0, -2, 1f))
            item.details.addView(actions)
        }
        fun display(term: String) {
            val retain = expanded
            expanded = null
            rows.removeAllViews()
            cards.clear()
            known.values.asSequence()
                .filter { showAdditional || it.pkg in ordinary || it.pkg in chosen }
                .filter { it.name.contains(term, true) || it.pkg.contains(term, true) }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                .forEach { app ->
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        background = shape(surface, 16, if (current(app.pkg) and availableMask != 0) accent else outline)
                    }
                    val header = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL
                        minimumHeight = dp(56)
                    }
                    header.addView(ImageView(this).apply {
                        if (app.icon != null) setImageDrawable(app.icon) else setImageResource(R.drawable.ic_nav_settings)
                    }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(10) })
                    val label = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(text(app.name, 15f, white, true))
                        addView(text(app.pkg, 11f, muted))
                    }
                    val summary = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    label.addView(summary)
                    header.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                    val arrow = text("⌄", 22f, accent, true)
                    header.addView(arrow)
                    card.addView(header)
                    val details = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; visibility = View.GONE
                        setPadding(0, dp(8), 0, dp(4))
                    }
                    card.addView(details)
                    cards[app.pkg] = RuleCard(header, arrow, summary, details, card)
                    header.setOnClickListener {
                        setExpanded(if (expanded == app.pkg) null else app.pkg)
                        if (expanded == app.pkg) card.post { card.requestRectangleOnScreen(android.graphics.Rect(0, 0, card.width, header.height), false) }
                    }
                    rows.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                    refreshSummary(app.pkg)
                }
            number.text = "Настроено: ${chosen.size}  ·  Найдено: ${rows.childCount}"
            if (retain != null && retain in cards) setExpanded(retain)
        }
        additional.setOnCheckedChangeListener { _, checked ->
            additional.trackTintList = ColorStateList.valueOf(if (checked) accent else outline)
            showAdditional = checked
            if (checked && !additionalLoaded) {
                val installed = try { pm.getInstalledApplications(0) } catch (_: Exception) { emptyList() }
                for (info in installed) if (info.packageName !in known) {
                    val label = try { pm.getApplicationLabel(info).toString() } catch (_: Exception) { info.packageName }
                    val drawable = try { pm.getApplicationIcon(info) } catch (_: Exception) { null }
                    known[info.packageName] = AppChoice(label, info.packageName, drawable)
                }
                additionalLoaded = true
            }
            display(search.text.toString())
        }
        manual.setOnClickListener {
            val input = EditText(dialogs.context).apply {
                hint = "com.autolink.carplay.app"
                setSingleLine(true)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            val prompt = dialogs.builder().setTitle("Имя пакета")
                .setMessage("Введите точное имя Android-пакета, даже если его нет в списке.")
                .setView(input).setNegativeButton("Отмена", null)
                .setPositiveButton("Добавить", null).create()
            prompt.setOnShowListener {
                prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    val pkg = input.text.toString().trim()
                    if (!VisibilityPackageName.valid(pkg)) {
                        input.error = "Введите корректное имя пакета"
                        return@setOnClickListener
                    }
                    if (pkg !in known) known[pkg] = resolveChoice(pkg)
                    ordinary.add(pkg)
                    search.setText(pkg)
                    display(pkg)
                    setExpanded(pkg)
                    prompt.dismiss()
                }
            }
            prompt.show()
        }
        display("")
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = display(s?.toString().orEmpty())
            override fun afterTextChanged(s: Editable?) = Unit
        })
        dialogs.builder().setTitle("Правила отображения").setView(container)
            .setNegativeButton("Отмена", null)
            .setNeutralButton("Очистить") { _, _ ->
                AppVisibilityRules.save(this, emptyMap())
                sendUpdate(); renderSection()
            }
            .setPositiveButton("Сохранить") { _, _ ->
                AppVisibilityRules.save(this, chosen)
                sendUpdate(); renderSection()
            }.show()
    }

    private fun renderSystem() {
        card("Цветовая схема приложения") { box ->
            val schemes = AppPalette.entries
            addAction(box, palette.label) {
                val list = LinearLayout(dialogs.context).apply { orientation = LinearLayout.VERTICAL }
                val scroll = ScrollView(dialogs.context).apply { addView(list) }
                val dialog = dialogs.builder().setTitle("Цветовая схема").setView(scroll)
                    .setNegativeButton("Закрыть", null).create()
                for (scheme in schemes) {
                    val option = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(48)
                        setPadding(dp(18), 0, dp(16), 0)
                    }
                    option.addView(View(this).apply { background = shape(scheme.accent, 6) },
                        LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(12) })
                    option.addView(text(scheme.label, 15f, white, scheme == palette),
                        LinearLayout.LayoutParams(0, -2, 1f))
                    if (scheme == palette) option.addView(text("✓", 18f, accent))
                    option.setOnClickListener {
                        dialog.dismiss()
                        if (scheme != palette) {
                            AppPalette.save(this, scheme)
                            recreate()
                        }
                    }
                    list.addView(option)
                }
                dialog.show()
            }
            gap(box, 12)
            slider(box, "Масштаб меню настроек", MENU_SCALE, SCALE_MIN, SCALE_MAX, SCALE_DEFAULT, "%", recreateOnCommit = true)
        }
        card("Резервная копия", "Настройки, записи и напоминания ТО, пробег и моточасы.") { box ->
            addAction(box, "Создать резервную копию", true) { requestBackupExport() }
            addAction(box, "Восстановить из файла") { requestBackupImport() }
        }
        card("Журнал отладки") { box ->
            settingSwitch(box, "Логирование", "Запуск, состояние оверлеев и медиаполоски, контраст, ошибки со стеком, аварии, пробег и моточасы. Без названий треков.", DiagnosticLog.ENABLED_KEY, false) { enabled ->
                if (enabled) DiagnosticLog.record(this, "app", "logging_enabled", DiagnosticLog.environment(this))
            }
            addAction(box, "Экспортировать лог (.txt)") { requestLogExport() }
        }
        card("Автозапуск плавающих часов") { box ->
            settingSwitch(box, "Запускать часы автоматически", "После загрузки Android; при включении экрана активная служба восстанавливает оверлей", "autoStart", true)
            gap(box, 10)
            addAction(box, "Настройки энергосбережения") {
                safeSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            gap(box, 12)
            note(box, "Последнее событие: ${Prefs.string(this, "lastRecoveryEvent", "событий пока нет")}")
        }
        card("Разрешения приложения") { box ->
            addAction(box, "Проверить и выдать разрешения") {
                permissionSetupActive = true
                showClockAfterSetup = false
                showPermissionSetup()
            }
        }
        card("О программе") { box ->
            box.addView(text("Cityray Floating Clock $displayVersion", 16f, white, true))
            gap(box, 8)
            note(box, "Android 11 · Geely Cityray 2024")
            gap(box, 10)
            box.addView(text("Автор", 13f, muted))
            aboutLink(box, "@ecuev", ::openAuthorProfile)
            aboutLink(box, "Фиссурный Борис Михалыч", ::openAuthorProfile)
            aboutLink(box, "Поддержать автора", ::showAuthorSupport)
            aboutLink(box, "Лицензионное соглашение", ::showLicense)
            gap(box, 10)
            box.addView(text("Программа не для продажи", 14f, accent, true))
            gap(box, 10)
            note(box, "Координаты, цвета и правила отображения из предыдущих версий сохраняются при обновлении поверх установленного APK.")
        }
    }

    private fun aboutLink(container: LinearLayout, label: String, open: () -> Unit) {
        addActionControl(container, text(label, 15f, accent, true).apply {
            minHeight = dp(48)
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            isFocusable = true
            setTag(R.id.action_control, true)
            setOnClickListener { open() }
        })
    }

    private fun showHelp() {
        val chapters = HelpGuide.chapters
        dialogs.builder().setTitle("Обучение · оглавление")
            .setItems(chapters.map { it.title }.toTypedArray()) { _, index -> showHelpChapter(index) }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun showHelpChapter(index: Int) {
        val chapters = HelpGuide.chapters
        val chapter = chapters.getOrNull(index) ?: return
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(20))
        }
        body.addView(text("Глава "+(index+1)+" из "+chapters.size, 13f, muted))
        for (entry in chapter.entries) {
            gap(body, 14)
            body.addView(text(entry.title, 16f, accent, true))
            gap(body, 4)
            body.addView(text(entry.description, 15f, white).apply {
                setTextIsSelectable(true)
                setLineSpacing(dp(3).toFloat(), 1f)
            })
        }
        val scroll = ScrollView(this).apply { addView(body) }
        val builder = dialogs.builder().setTitle(chapter.title).setView(scroll)
            .setNegativeButton("Оглавление") { _, _ -> showHelp() }
            .setNeutralButton("Закрыть", null)
        if (index < chapters.lastIndex) {
            builder.setPositiveButton("Далее") { _, _ -> showHelpChapter(index+1) }
        }
        builder.show()
    }

    private fun showAuthorSupport() {
        val windowSize = settingsWindowSize()
        val padding = dp(24)
        val codeSize = minOf(dp(300), (windowSize.x - padding * 2).coerceAtLeast(1),
            (windowSize.y * 55 / 100).coerceAtLeast(1))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(padding, dp(16), padding, dp(16))
            addView(text("На корм ИИ и на чай с печеньками автору. Очень благодарен!", 17f,
                white, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
            gap(this, 16)
            addView(ImageView(this@MainActivity).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.WHITE)
                val qr = getDrawable(R.drawable.donation_qr)?.mutate()
                (qr as? BitmapDrawable)?.isFilterBitmap = false
                setImageDrawable(qr)
                contentDescription = "QR-код для добровольного доната автору"
            }, LinearLayout.LayoutParams(codeSize, codeSize))
        }
        dialogs.builder()
            .setTitle("Поддержать автора")
            .setView(ScrollView(dialogs.context).apply { addView(content) })
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun openAuthorProfile() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/ecuev")))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Нет приложения для открытия ссылки t.me/ecuev", Toast.LENGTH_LONG).show()
        }
    }

    private fun showLicense() {
        val agreement = resources.openRawResource(R.raw.license_ru).bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }
        val content = text(agreement, 15f, white).apply {
            setPadding(dp(22), dp(10), dp(22), dp(16))
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        dialogs.builder().setTitle("Лицензионное соглашение")
            .setView(ScrollView(dialogs.context).apply { addView(content) })
            .setPositiveButton("Закрыть", null).show()
    }

    private fun openOverlayPermission() {
        safeSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        Toast.makeText(this, "Разрешите показ поверх других окон, затем вернитесь к часам", Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    private fun needsInitialPermissionSetup(): Boolean {
        val install = packageManager.getPackageInfo(packageName, 0)
        return install.firstInstallTime == install.lastUpdateTime &&
            Prefs.storage(this).getLong(PERMISSION_SETUP_INSTALL, -1L) != install.firstInstallTime
    }

    @Suppress("DEPRECATION")
    private fun hasUsageAccess(): Boolean =
        getSystemService(AppOpsManager::class.java)
            ?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, applicationInfo.uid, packageName) ==
            AppOpsManager.MODE_ALLOWED

    private fun showPermissionSetup() {
        val body = LinearLayout(dialogs.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(12))
        }
        note(body, "Для плавающих часов разрешите показ поверх окон. Остальные разрешения включают отдельные функции. Их можно выдать позже в настройках.")
        val steps = mutableListOf<() -> Boolean>()
        fun step(title: String, description: String, granted: () -> Boolean, optional: Boolean = false,
                 open: () -> Unit) {
            gap(body, 12)
            body.addView(text(title, 15f, white, true))
            note(body, description)
            val control = action("Разрешить", onClick = open)
            body.addView(control, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            steps += {
                val allowed = granted()
                control.text = when {
                    allowed -> "Включено"
                    optional -> "Открыть настройки"
                    else -> "Разрешить"
                }
                control.contentDescription = "$title · ${control.text}"
                control.isEnabled = !allowed
                allowed || optional
            }
        }
        step("Поверх других окон", "Показывает часы поверх рабочего стола и приложений.",
            { Settings.canDrawOverlays(this) }, open = ::openOverlayPermission)
        step("Доступ к статистике использования", "Нужен для правил показа в выбранных приложениях.",
            ::hasUsageAccess) { safeSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        step("Точное местоположение", "Нужно индикатору GPS, чтобы показать, определилась ли позиция.",
            { IndicatorMonitor.canUseGps(this) }, open = ::requestSetupLocation)
        step("Энергосбережение", "Исключение из оптимизации помогает часам работать в фоне.", {
            getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
        }, optional = true) {
            safeSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        if (Build.VERSION.SDK_INT >= 26 && getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == false) {
            step("Уведомления", "Показывают, что часы или учёт работают в фоне.",
                { getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true },
                optional = true) {
                safeSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }
        if (Build.VERSION.SDK_INT >= 27) {
            step("Захват экрана", "Нужен автоконтрасту по экрану.",
                { setupCaptureData != null || OverlayService.screenCaptureActive }, open = ::requestScreenContrast)
        }
        updatePermissionSteps = { steps.map { it() }.all { it } }
        permissionSetupDialog = dialogs.builder().setTitle("Разрешения для работы")
            .setView(ScrollView(dialogs.context).apply { addView(body) })
            .setCancelable(false)
            .setPositiveButton("Продолжить", null)
            .create().also { dialog ->
                dialog.show()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { finishPermissionSetup() }
            }
        updatePermissionSteps?.invoke()
    }

    private fun requestSetupLocation() {
        if (Prefs.boolean(this, SETUP_LOCATION_REQUESTED, false) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            safeSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } else {
            Prefs.putBool(this, SETUP_LOCATION_REQUESTED, true)
            requestGpsAccess()
        }
    }

    private fun refreshPermissionSetup() {
        if (!permissionSetupActive || isFinishing || isDestroyed) return
        if (permissionSetupDialog == null) showPermissionSetup()
        if (updatePermissionSteps?.invoke() == true && showClockAfterSetup) finishPermissionSetup()
    }

    @Suppress("DEPRECATION")
    private fun finishPermissionSetup() {
        val capture = setupCaptureData
        val showClock = showClockAfterSetup
        permissionSetupActive = false
        showClockAfterSetup = false
        setupCaptureData = null
        updatePermissionSteps = null
        permissionSetupDialog?.dismiss()
        permissionSetupDialog = null
        val installTime = packageManager.getPackageInfo(packageName, 0).firstInstallTime
        Prefs.storage(this).edit().putLong(PERMISSION_SETUP_INSTALL, installTime).apply()
        if (Settings.canDrawOverlays(this)) {
            when {
                capture != null -> startScreenContrast(capture)
                showClock && !clockIsActive() -> {
                    Prefs.putBool(this, "overlayEnabled", true)
                    startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_SHOW))
                }
            }
        }
        sendUpdate()
    }

    @Suppress("DEPRECATION")
    private fun requestScreenContrast() {
        if (screenContrastRequestPending) return
        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermission()
            return
        }
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            screenContrastRequestPending = true
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CONTRAST)
        } catch (error: RuntimeException) {
            screenContrastRequestPending = false
            DiagnosticLog.record(this, "contrast", "consent_request_failed", error.javaClass.simpleName)
            Toast.makeText(this, "Системный запрос захвата экрана недоступен", Toast.LENGTH_LONG).show()
        }
    }

    private var manualNetworkRound: WhitelistCheck.Round? = null
    private var manualNetworkThread: Thread? = null
    private var pendingNetworkReport: String? = null
    private fun runNetworkCheck() {
        if (manualNetworkRound != null) {
            Toast.makeText(this, "Проверка уже выполняется", Toast.LENGTH_SHORT).show()
            return
        }
        val app = applicationContext
        val round = WhitelistCheck.Round(app, WhitelistCheck.select(app))
        manualNetworkRound = round
        val progress = dialogs.builder().setTitle("Диагностика сети")
            .setMessage("Выполняются обычный и чувствительный алгоритмы…")
            .setNegativeButton("Отмена") { _, _ -> round.cancel(); manualNetworkThread?.interrupt() }
            .setCancelable(false).create()
        progress.show()
        progress.window?.setLayout(minOf(settingsWindowSize().x * 9 / 10, dp(840)), android.view.WindowManager.LayoutParams.WRAP_CONTENT)
        manualNetworkThread = Thread({
            val normal = round.run(WhitelistMode.NORMAL)
            val sensitive = round.run(WhitelistMode.SENSITIVE, true)
            val reportText = "Сравнительная диагностика\n" +
                "Обычный: " + normal.raw.label + " (" + normal.results.size + " адресов; " + normal.elapsedMs + " мс)\n" +
                "Чувствительный: " + sensitive.raw.label + " (" + sensitive.results.size + " адресов; " + sensitive.elapsedMs + " мс)\n" +
                (if (normal.raw == sensitive.raw) "Результаты совпадают" else "Результаты различаются") +
                "\n\n" + normal.text() + "\n\n" + sensitive.text()
            if (!round.cancelled && DiagnosticLog.enabled(app)) {
                for (report in listOf(normal, sensitive)) {
                    DiagnosticLog.record(app,"whitelist","manual_cycle",report.mode.name + " " + report.raw.name +
                        " | " + report.results.joinToString(" | ") { it.line() })
                }
            }
            runOnUiThread {
                if (manualNetworkRound === round) {
                    manualNetworkRound = null
                    manualNetworkThread = null
                    if (!isDestroyed && !isFinishing) {
                        progress.dismiss()
                        if (!round.cancelled) showNetworkReport(reportText)
                    }
                }
            }
        },"Cityray-manual-network").apply { start() }
    }

    private fun showNetworkReport(report: String) {
        val ctx = dialogs.context
        val bounds = settingsWindowSize()
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16),dp(8),dp(16),dp(12))
        }
        val body = TextView(ctx).apply {
            text = report
            textSize = 15f
            setTextColor(white)
            setTextIsSelectable(true)
            setLineSpacing(dp(2).toFloat(),1f)
        }
        val scroll = ScrollView(ctx).apply { addView(body) }
        content.addView(scroll, LinearLayout.LayoutParams(-1, minOf(bounds.y * 46 / 100, dp(480))))
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        content.addView(actions, LinearLayout.LayoutParams(-1,-2))
        val dialog = dialogs.builder().setTitle("Диагностика сети").setView(content).create()
        fun action(label: String, callback: () -> Unit) {
            val button = Button(ctx).apply {
                text = label; textSize = 14f; isAllCaps = false
                minWidth = 0; minimumWidth = 0
                setPadding(dp(3),0,dp(3),0)
                setOnClickListener { callback() }
            }
            actions.addView(button,LinearLayout.LayoutParams(0,-2,1f))
        }
        action("Копировать") {
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Cityray network report", report))
            Toast.makeText(this, "Отчёт скопирован", Toast.LENGTH_SHORT).show()
        }
        action("Сохранить") { saveNetworkReport(report) }
        action("Закрыть") { dialog.dismiss() }
        dialog.show()
        dialog.window?.setLayout(minOf(bounds.x * 9 / 10,dp(840)),android.view.WindowManager.LayoutParams.WRAP_CONTENT)
    }

    @Suppress("DEPRECATION")
    private fun saveNetworkReport(report: String) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        val name = "Cityray-network-" + stamp + ".txt"
        if (Build.VERSION.SDK_INT >= 29) {
            runLogExport { app ->
                saveDocumentToDownloads(app, name, "text/plain") { it.write(report.toByteArray(Charsets.UTF_8)) }
                "Отчёт сохранён в Загрузки"
            }
        } else {
            pendingNetworkReport = report
            try {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"; putExtra(Intent.EXTRA_TITLE,name)
                },REQUEST_NETWORK_REPORT)
            } catch (_: android.content.ActivityNotFoundException) {
                pendingNetworkReport = null
                Toast.makeText(this,"Файловый менеджер недоступен; используйте копирование",Toast.LENGTH_LONG).show()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun requestLogExport() {
        if (!DiagnosticLog.hasData(this)) {
            Toast.makeText(this, "Лог пуст. Включите логирование и повторите нужное действие", Toast.LENGTH_LONG).show()
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, "CityrayClock-$stamp.txt")
            }, REQUEST_EXPORT_LOG)
        } catch (_: android.content.ActivityNotFoundException) {
            // Some head units ship without a document picker.
            runLogExport { app -> DiagnosticLog.saveToDownloads(app, "CityrayClock-$stamp.txt") }
        }
    }

    @Suppress("DEPRECATION")
    private fun requestJournalExcel() {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        val name = "Cityray-TO-$stamp.xlsx"
        if (Build.VERSION.SDK_INT >= 29) {
            runBackupTask("Не удалось выгрузить журнал ТО", { context ->
                saveDocumentToDownloads(context, name, JournalWorkbook.MIME) {
                    JournalStore.exportExcel(context, it)
                }
            }, progressMessage = "Подготовка таблицы Excel…") { fileName ->
                backupMessage("Таблица сохранена в «Загрузках»: $fileName")
            }
            return
        }
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = JournalWorkbook.MIME
                putExtra(Intent.EXTRA_TITLE, name)
            }, REQUEST_EXPORT_EXCEL)
        } catch (_: android.content.ActivityNotFoundException) {
            backupMessage("Файловый менеджер недоступен")
        }
    }

    @Suppress("DEPRECATION")
    private fun requestBackupExport() {
        if (Build.VERSION.SDK_INT >= 29) {
            runBackupTask("Не удалось сохранить резервную копию", { app ->
                ClockBackup.saveToDownloads(app)
            }) { name -> backupMessage("Сохранено в «Загрузках»: $name") }
            return
        }
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = ClockBackup.MIME
                putExtra(Intent.EXTRA_TITLE, ClockBackup.fileName())
            }, REQUEST_EXPORT_BACKUP)
        } catch (_: android.content.ActivityNotFoundException) {
            backupMessage("Выбор файла для сохранения недоступен на этой ГУ")
        }
    }

    @Suppress("DEPRECATION")
    private fun requestBackupImport() {
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) {
            try {
                startActivityForResult(Intent(action).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }, REQUEST_IMPORT_BACKUP)
                return
            } catch (_: android.content.ActivityNotFoundException) {
                // Some Geely firmware offers a file manager instead of DocumentsUI.
            }
        }
        backupMessage("Выбор файла для восстановления недоступен на этой ГУ")
    }

    private fun backupMessage(message: String) =
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()

    private var backupBusy = false

    private fun <T> runBackupTask(errorMessage: String, work: (Context) -> T,
                                  progressMessage: String = "Обработка резервной копии…",
                                  complete: (T) -> Unit) {
        if (backupBusy) {
            backupMessage("Дождитесь завершения предыдущей операции")
            return
        }
        backupBusy = true
        val app = applicationContext
        val dialog = dialogs.builder().setMessage(progressMessage).setCancelable(false).show()
        Thread({
            val result = runCatching { work(app) }
            runOnUiThread {
                backupBusy = false
                if (isDestroyed || isFinishing) return@runOnUiThread
                dialog.dismiss()
                result.onSuccess(complete).onFailure { backupMessage(errorMessage) }
            }
        }, "Cityray-backup").start()
    }

    private fun previewBackup(uri: Uri) {
        runBackupTask("Файл не читается или не является резервной копией Cityray Floating Clock", { app ->
            val input = app.contentResolver.openInputStream(uri) ?: throw java.io.IOException()
            input.use { ClockBackup.read(app, it) }
        }) { backup ->
            dialogs.builder().setTitle("Восстановить резервную копию?")
                .setMessage("Текущие настройки и журнал ТО будут заменены данными из файла.\n" +
                    "Записей ТО: ${backup.entryCount}. Напоминаний: ${backup.reminderCount}.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Восстановить") { _, _ ->
                    runBackupTask("Не удалось восстановить резервную копию", { app ->
                        ClockBackup.restore(app, backup)
                    }) { applyRestoredSettings() }
                }.show()
        }
    }

    private fun applyRestoredSettings() {
        if (JournalStore.monitorWanted(this)) {
            if (!JournalMonitor.running) JournalMonitor.start(this)
        } else {
            stopService(Intent(this, JournalMonitor::class.java))
        }
        val overlay = Intent(this, OverlayService::class.java)
        if (Prefs.boolean(this, "overlayEnabled", true) && Settings.canDrawOverlays(this)) {
            if (OverlayService.isActive) sendUpdate()
            else startService(overlay.setAction(OverlayService.ACTION_SHOW))
        } else {
            stopService(overlay)
        }
        backupMessage("Настройки и журнал ТО восстановлены")
        recreate()
    }

    private fun runLogExport(save: (Context) -> String) {
        val app = applicationContext
        Thread({
            val message = try { save(app) } catch (_: Exception) { "Не удалось сохранить лог" }
            Handler(Looper.getMainLooper()).post { Toast.makeText(app, message, Toast.LENGTH_LONG).show() }
        }, "Cityray-log-export").start()
    }

    @Deprecated("Activity result callback used with platform Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_NETWORK_REPORT) {
            val report = pendingNetworkReport
            pendingNetworkReport = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && report != null) runLogExport { app ->
                val output = app.contentResolver.openOutputStream(uri,"wt") ?: throw java.io.IOException()
                output.use { it.write(report.toByteArray(Charsets.UTF_8)) }
                "Отчёт сохранён"
            }
            return
        }
        if (requestCode == REQUEST_IMPORT_FONT) {
            if (resultCode == RESULT_OK) data?.data?.let(::importFont)
            return
        }
        if (requestCode == REQUEST_EXPORT_EXCEL) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                runBackupTask("Не удалось выгрузить журнал ТО", { context ->
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException()
                    output.use { JournalStore.exportExcel(context, it) }
                }, progressMessage = "Подготовка таблицы Excel…") { backupMessage("Таблица журнала ТО сохранена") }
            }
            return
        }
        if (requestCode == REQUEST_EXPORT_BACKUP || requestCode == REQUEST_IMPORT_BACKUP) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                if (requestCode == REQUEST_IMPORT_BACKUP) previewBackup(uri)
                else runBackupTask("Не удалось сохранить резервную копию", { app ->
                    val output = app.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException()
                    output.use { ClockBackup.export(app, it) }
                }) { backupMessage("Резервная копия сохранена") }
            }
            return
        }
        if (requestCode == REQUEST_EXPORT_LOG) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                runLogExport { app ->
                    val output = app.contentResolver.openOutputStream(uri) ?: throw java.io.IOException()
                    output.use { DiagnosticLog.export(app, it) }
                    "Лог сохранён"
                }
            }
            return
        }
        if (requestCode != REQUEST_SCREEN_CONTRAST) return
        screenContrastRequestPending = false
        if (permissionSetupActive) {
            if (resultCode == RESULT_OK && data != null) setupCaptureData = data
            // The permission activity delivers the result before MainActivity resumes.
            return
        }
        if (resultCode != RESULT_OK || data == null) {
            DiagnosticLog.record(this, "contrast", "consent_not_granted")
            refreshPreview()
            return
        }
        startScreenContrast(data)
        moveTaskToBack(true)
    }

    private fun startScreenContrast(data: Intent) {
        Prefs.putBool(this, "overlayEnabled", true)
        ScreenContrastPreference.setEnabled(this, true)
        startForegroundService(Intent(this, OverlayService::class.java)
            .setAction(OverlayService.ACTION_START_SCREEN_CONTRAST)
            .putExtra(OverlayService.EXTRA_CAPTURE_DATA, data))
    }

    private fun safeSettings(intent: Intent) {
        try { startActivity(intent) }
        catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"))) }
            catch (_: Exception) { Toast.makeText(this, "Системные настройки недоступны", Toast.LENGTH_LONG).show() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (JournalStore.monitorWanted(this) && !JournalMonitor.running) JournalMonitor.start(this)
        ticker.removeCallbacks(journalTick)
        ticker.post(journalTick)
        OverlayService.onScreenContrastChanged = screenContrastListener
        OverlayService.onIndicatorStatesChanged = indicatorsListener
        OverlayService.onDisplayStateChanged = overlayStatusListener
        Prefs.storage(this).registerOnSharedPreferenceChangeListener(indicatorPositionChanged)
        refreshIndicatorPositionControls()
        refreshClockControl()
        if (OverlayService.isActive && (Indicator.GPS.isEnabled(this) || MediaStripSettings.enabled(this))) {
            sendBroadcast(Intent(OverlayService.ACTION_UPDATE).setPackage(packageName))
        }
        contrast.setEnabled(Prefs.boolean(this, "autoContrast", false))
        ticker.removeCallbacks(previewTick)
        ticker.post(previewTick)
        if (intent.action == ACTION_RESTORE_CONTRAST) {
            intent.action = null
            if (!permissionSetupActive && ScreenContrastPreference.needsConsent(this, OverlayService.screenCaptureActive)) {
                requestScreenContrast()
            }
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        refreshPermissionSetup()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_JOURNAL || intent.action == ACTION_SETTINGS) {
            activeTab = if (intent.action == ACTION_JOURNAL) JOURNAL_TAB else HOME_TAB
            openJournalDestination(intent)
            updateNavigation()
            renderSection()
            settingsScroll.scrollTo(0, 0)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", activeTab)
        outState.putBoolean("screenContrastRequestPending", screenContrastRequestPending)
        outState.putBoolean("permissionSetupActive", permissionSetupActive)
        outState.putBoolean("showClockAfterSetup", showClockAfterSetup)
        outState.putParcelable("setupCaptureData", setupCaptureData)
        outState.putFloat("settingsScrollDp", settingsScroll.scrollY / resources.displayMetrics.density)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        manualNetworkRound?.cancel()
        manualNetworkThread?.interrupt()
        permissionSetupDialog?.dismiss()
        ticker.removeCallbacksAndMessages(null)
        journalPrefs.unregisterOnSharedPreferenceChangeListener(journalContentsChanged)
        super.onDestroy()
    }

    override fun onPause() {
        Prefs.storage(this).unregisterOnSharedPreferenceChangeListener(indicatorPositionChanged)
        ticker.removeCallbacks(previewTick)
        ticker.removeCallbacks(journalTick)
        if (OverlayService.onScreenContrastChanged === screenContrastListener) {
            OverlayService.onScreenContrastChanged = null
        }
        if (OverlayService.onIndicatorStatesChanged === indicatorsListener) {
            OverlayService.onIndicatorStatesChanged = null
        }
        if (OverlayService.onDisplayStateChanged === overlayStatusListener) {
            OverlayService.onDisplayStateChanged = null
        }
        contrast.setEnabled(false)
        super.onPause()
    }
}
