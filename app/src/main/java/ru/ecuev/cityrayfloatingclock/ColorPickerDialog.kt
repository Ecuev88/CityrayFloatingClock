package ru.ecuev.cityrayfloatingclock

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/** Visual HSV + opacity picker. Uses only Android framework APIs; no third-party dependencies. */
object ColorPickerDialog {
    private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun intHex(color: Int) = String.format(java.util.Locale.US, "#%08X", color)

    fun show(activity: Activity, title: String, originalColor: Int, defaultColor: Int, allowAlpha: Boolean = true, onSave: (Int) -> Unit) {
        val dialogs = AppDialogs(activity)
        val themed = dialogs.context
        val hsv = FloatArray(3)
        Color.colorToHSV(originalColor, hsv)
        var alpha = Color.alpha(originalColor)
        var currentColor = originalColor
        var updateInProgress = false

        val root = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
        }
        fun caption(text: String) = TextView(themed).apply {
            this.text = text
            textSize = 14f
            setPadding(0, activity.dp(10), 0, activity.dp(5))
        }

        root.addView(caption("Проведите по палитре, чтобы выбрать цвет"))
        val sv = SaturationValueView(themed).apply {
            layoutParams = LinearLayout.LayoutParams(-1, activity.dp(180))
            hue = hsv[0]
            saturation = hsv[1]
            value = hsv[2]
        }
        root.addView(sv)

        root.addView(caption("Оттенок"))
        val hueStrip = HueStripView(themed).apply {
            layoutParams = LinearLayout.LayoutParams(-1, activity.dp(31))
            hue = hsv[0]
        }
        root.addView(hueStrip)

        val alphaTitle = caption("Непрозрачность: ${(alpha * 100f / 255f).roundToInt()}%")
        root.addView(alphaTitle)
        val defaultAlpha = Color.alpha(defaultColor)
        val alphaSlider = DefaultMarkedSeekBar(themed, defaultAlpha, AppPalette.read(activity).muted).apply {
            max = 255
            progress = alpha
            contentDescription = "Непрозрачность"
        }
        root.addView(alphaSlider, LinearLayout.LayoutParams(-1, activity.dp(54)))
        root.addView(caption("По умолчанию · ${(defaultAlpha * 100f / 255f).roundToInt()}%").apply { if (!allowAlpha) visibility = View.GONE })
        if (!allowAlpha) { alphaTitle.visibility = View.GONE; alphaSlider.visibility = View.GONE; alpha = 255; currentColor = originalColor or 0xFF000000.toInt() }

        val previewRow = LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, activity.dp(12), 0, 0)
        }
        val swatch = View(themed).apply {
            layoutParams = LinearLayout.LayoutParams(activity.dp(52), activity.dp(52)).apply {
                rightMargin = activity.dp(12)
            }
        }
        previewRow.addView(swatch)
        val hexField = EditText(themed).apply {
            setSingleLine(true)
            textSize = 16f
            typeface = Typeface.MONOSPACE
            hint = "#AARRGGBB"
            setText(intHex(originalColor))
        }
        previewRow.addView(hexField, LinearLayout.LayoutParams(0, activity.dp(56), 1f))
        root.addView(previewRow)

        // Convenient presets for an automotive HUD, including shadows.
        root.addView(caption("Быстрые цвета"))
        val presets = intArrayOf(
            Color.WHITE, 0xFFD0D6DC.toInt(), 0xFFE5B76B.toInt(),
            0xFF8EDBFF.toInt(), 0xFF70D6B4.toInt(), Color.RED,
            Color.BLACK, 0x99000000.toInt()
        )
        val swatchRow = LinearLayout(themed).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(swatchRow)

        fun showSample() {
            val shape = GradientDrawable().apply {
                cornerRadius = activity.dp(9).toFloat()
                setColor(currentColor)
                setStroke(activity.dp(1), 0xFF666666.toInt())
            }
            swatch.background = shape
            alphaTitle.text = "Непрозрачность: ${(alpha * 100f / 255f).roundToInt()}%"
        }

        fun updateColorFromHSV() {
            currentColor = Color.HSVToColor(alpha, hsv)
            showSample()
            updateInProgress = true
            hexField.setText(intHex(currentColor))
            updateInProgress = false
            sv.hue = hsv[0]
            sv.saturation = hsv[1]
            sv.value = hsv[2]
            hueStrip.hue = hsv[0]
            sv.invalidate()
            hueStrip.invalidate()
        }

        fun setSelectedColor(color: Int) {
            currentColor = color
            alpha = Color.alpha(color)
            Color.colorToHSV(color, hsv)
            alphaSlider.progress = alpha
            updateColorFromHSV()
        }

        for (color in presets) {
            val sample = View(themed).apply {
                val dot = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(activity.dp(1), 0xFF909090.toInt())
                }
                background = dot
                setOnClickListener { setSelectedColor(color) }
                contentDescription = "Выбрать ${intHex(color)}"
            }
            swatchRow.addView(sample, LinearLayout.LayoutParams(0, activity.dp(32), 1f).apply {
                leftMargin = activity.dp(2)
                rightMargin = activity.dp(2)
            })
        }

        sv.onSelectionChanged = { saturation, value ->
            hsv[1] = saturation
            hsv[2] = value
            updateColorFromHSV()
        }
        hueStrip.onSelectionChanged = { hue ->
            hsv[0] = hue
            updateColorFromHSV()
        }
        alphaSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    alpha = progress
                    updateColorFromHSV()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        hexField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (updateInProgress) return
                val text = s?.toString()?.trim().orEmpty()
                if (Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?").matches(text)) {
                    try {
                        val parsed = Color.parseColor(text)
                        currentColor = parsed
                        alpha = Color.alpha(parsed)
                        Color.colorToHSV(parsed, hsv)
                        alphaSlider.progress = alpha
                        sv.hue = hsv[0]
                        sv.saturation = hsv[1]
                        sv.value = hsv[2]
                        hueStrip.hue = hsv[0]
                        sv.invalidate()
                        hueStrip.invalidate()
                        showSample()
                    } catch (_: IllegalArgumentException) { /* incomplete color */ }
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        showSample()
        val scroll = ScrollView(themed).apply { addView(root) }
        root.requestFocus()
        dialogs.builder()
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Применить", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val raw = hexField.text.toString().trim()
                        if (!Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?").matches(raw)) {
                            Toast.makeText(activity, "Цвет: #RRGGBB или #AARRGGBB", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        onSave(Color.parseColor(raw))
                        dialog.dismiss()
                    }
                }
                dialog.show()
            }
    }
}

/** HSV rectangle: left-to-right saturation, top-to-bottom brightness. */
private class SaturationValueView(context: Context) : View(context) {
    var hue: Float = 0f
    var saturation: Float = 1f
    var value: Float = 1f
    var onSelectionChanged: ((Float, Float) -> Unit)? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        paint.shader = LinearGradient(0f, 0f, w, 0f, Color.WHITE,
            Color.HSVToColor(floatArrayOf(hue, 1f, 1f)), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = LinearGradient(0f, 0f, 0f, h, Color.TRANSPARENT,
            Color.BLACK, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        val x = saturation * w
        val y = (1f - value) * h
        marker.color = Color.BLACK
        canvas.drawCircle(x, y, 8f * resources.displayMetrics.density, marker)
        marker.color = Color.WHITE
        canvas.drawCircle(x, y, 6f * resources.displayMetrics.density, marker)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
            saturation = (event.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
            value = (1f - event.y / height.coerceAtLeast(1)).coerceIn(0f, 1f)
            invalidate()
            onSelectionChanged?.invoke(saturation, value)
            return true
        }
        return event.actionMasked == MotionEvent.ACTION_UP || super.onTouchEvent(event)
    }
}

/** Rainbow hue bar, with a contrasting selection marker. */
private class HueStripView(context: Context) : View(context) {
    var hue: Float = 0f
    var onSelectionChanged: ((Float) -> Unit)? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        paint.shader = LinearGradient(0f, 0f, w, 0f,
            intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, 0f, w, h, h / 3f, h / 3f, paint)
        paint.shader = null
        val x = (hue.coerceIn(0f, 360f) / 360f * w).coerceIn(2f, w - 2f)
        paint.color = Color.BLACK
        canvas.drawCircle(x, h / 2f, h / 2f - 2f, paint)
        canvas.drawCircle(x, h / 2f, h / 2f - 5f, marker)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
            hue = (event.x / width.coerceAtLeast(1) * 360f).coerceIn(0f, 360f)
            invalidate()
            onSelectionChanged?.invoke(hue)
            return true
        }
        return event.actionMasked == MotionEvent.ACTION_UP || super.onTouchEvent(event)
    }
}
