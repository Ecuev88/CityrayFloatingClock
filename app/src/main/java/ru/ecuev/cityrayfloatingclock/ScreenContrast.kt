package ru.ecuev.cityrayfloatingclock

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.View
import kotlin.math.roundToInt

/** Samples the area occupied by the overlay, ignoring pixels affected by its ink. */
internal class ScreenContrast(
    private val projection: MediaProjection,
    private val densityDpi: Int,
    private val main: Handler,
    private val onSample: (Float) -> Unit,
    private val onStopped: () -> Unit
) {
    private data class Region(val rect: Rect, val mask: IntArray)
    private data class Geometry(val screenWidth: Int, val screenHeight: Int) {
        private val scale = minOf(1f, 640f / maxOf(screenWidth, screenHeight))
        val width = (screenWidth * scale).roundToInt().coerceAtLeast(1)
        val height = (screenHeight * scale).roundToInt().coerceAtLeast(1)
    }

    private val worker = HandlerThread("CityrayContrast").apply { start() }
    private val background = Handler(worker.looper)
    private var display: VirtualDisplay? = null
    @Volatile private var reader: ImageReader? = null
    private var geometry: Geometry? = null
    private var maskSize: Point? = null
    private var mask: IntArray? = null
    @Volatile private var region: Region? = null
    private var lastSampleAt = 0L
    private var closed = false
    private var sampling = false
    private val location = IntArray(2)

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (!closed) onStopped()
        }
    }

    init {
        projection.registerCallback(callback, main)
    }

    fun invalidateMask() {
        mask = null
        region = null
    }

    /** Called on the main thread with the real display dimensions and the overlay view. */
    fun update(view: View?, size: Point) {
        if (closed) return
        if (view == null || view.width == 0 || view.height == 0 ||
            size.x <= 0 || size.y <= 0
        ) {
            pause()
            return
        }

        val next = Geometry(size.x, size.y)
        if (geometry != next) {
            attachReader(next)
            geometry = next
            mask = null
        }
        val sx = next.width.toFloat() / next.screenWidth
        val sy = next.height.toFloat() / next.screenHeight
        val width = (view.width * sx).roundToInt().coerceIn(1, next.width)
        val height = (view.height * sy).roundToInt().coerceIn(1, next.height)
        view.getLocationOnScreen(location)
        val left = (location[0] * sx).roundToInt()
        val top = (location[1] * sy).roundToInt()
        val rect = Rect(left, top, left + width, top + height)
        if (!Rect.intersects(rect, Rect(0, 0, next.width, next.height))) {
            pause()
            return
        }
        val existing = region
        if (mask == null || maskSize != Point(width, height)) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                canvas.scale(sx, sy)
                view.draw(canvas)
                mask = IntArray(width * height).also {
                    bitmap.getPixels(it, 0, width, 0, 0, width, height)
                }
                maskSize = Point(width, height)
            } finally {
                bitmap.recycle()
            }
        }
        val pixels = checkNotNull(mask)
        if (existing?.rect != rect || existing.mask !== pixels) region = Region(rect, pixels)
        if (!sampling) {
            display?.surface = reader?.surface
            sampling = true
        }
    }

    fun pause() {
        region = null
        if (sampling) {
            display?.surface = null
            sampling = false
        }
    }

    private fun attachReader(size: Geometry) {
        pause()
        val previous = reader
        val next = ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, 3)
        reader = next
        releaseReader(previous)
        next.setOnImageAvailableListener({ source ->
            val sampleAt = maxOf(SystemClock.uptimeMillis(), lastSampleAt + 280L)
            if (!background.hasMessages(READ_FRAME, source)) {
                background.postAtTime({ readFrame(source) }, source, sampleAt)
            }
        }, background)
        val current = display
        if (current == null) {
            display = checkNotNull(projection.createVirtualDisplay(
                "Cityray Clock Contrast", size.width, size.height, densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, main
            ))
        } else {
            current.resize(size.width, size.height, densityDpi)
        }
    }

    private fun readFrame(source: ImageReader) {
        if (source !== reader) return
        try {
            source.acquireLatestImage()?.use { image ->
                val current = region ?: return
                lastSampleAt = SystemClock.uptimeMillis()
                val luminance = measure(image, current) ?: return
                main.post {
                    if (!closed && region === current) onSample(luminance)
                }
            }
        } catch (error: RuntimeException) {
            Log.w("CityrayContrast", "Cannot sample screen", error)
            main.post { if (!closed) onStopped() }
        }
    }

    private fun measure(image: Image, current: Region): Float? {
        val rect = current.rect
        val width = rect.width()
        val height = rect.height()
        val plane = image.planes.first()
        if (plane.pixelStride < 3) return null
        val buffer = plane.buffer
        val xStart = maxOf(0, -rect.left)
        val yStart = maxOf(0, -rect.top)
        val xEnd = minOf(width, image.width - rect.left)
        val yEnd = minOf(height, image.height - rect.top)
        if (xEnd <= xStart || yEnd <= yStart) return null
        val visibleArea = (xEnd - xStart) * (yEnd - yStart)
        var luminance = 0f
        var count = 0
        for (y in yStart until yEnd) {
            val row = (rect.top + y) * plane.rowStride
            for (x in xStart until xEnd) {
                if (containsInk(current.mask, width, height, x, y)) continue
                val offset = row + (rect.left + x) * plane.pixelStride
                if (offset + 2 >= buffer.limit()) continue
                luminance += 0.2126f * linear[buffer.get(offset).toInt() and 255] +
                    0.7152f * linear[buffer.get(offset + 1).toInt() and 255] +
                    0.0722f * linear[buffer.get(offset + 2).toInt() and 255]
                count++
            }
        }
        return if (count >= maxOf(4, visibleArea / 12)) luminance / count else null
    }

    private fun containsInk(mask: IntArray, width: Int, height: Int, x: Int, y: Int): Boolean {
        // One pixel of clearance absorbs the display's scaling filter and subpixel positioning.
        for (row in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
            for (column in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                if (mask[row * width + column] ushr 24 > 10) return true
            }
        }
        return false
    }

    fun close() {
        if (closed) return
        closed = true
        region = null
        projection.unregisterCallback(callback)
        display?.release()
        releaseReader(reader)
        reader = null
        worker.quitSafely()
        projection.stop()
    }

    private fun releaseReader(old: ImageReader?) {
        if (old == null) return
        old.setOnImageAvailableListener(null, null)
        background.removeCallbacksAndMessages(old)
        background.post { old.close() }
    }

    companion object {
        private const val READ_FRAME = 0
        private val linear = FloatArray(256) { ColorLuminance.linearize(it / 255f) }
    }
}

internal object ColorLuminance {
    // Black and white have equal WCAG contrast at this relative luminance.
    private const val NEUTRAL = 0.1791288f
    private const val BAND = 0.020f

    fun preferDarkText(luminance: Float, previous: Boolean?): Boolean = when (previous) {
        true -> luminance >= NEUTRAL - BAND
        false -> luminance >= NEUTRAL + BAND
        null -> luminance >= NEUTRAL
    }

    fun linearize(channel: Float): Float = if (channel <= 0.04045f) {
        channel / 12.92f
    } else {
        Math.pow(((channel + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    }

    fun sampleGray(luminance: Float): Int {
        val channel = if (luminance <= 0.0031308f) luminance * 12.92f
        else 1.055f * Math.pow(luminance.toDouble(), 1.0 / 2.4).toFloat() - 0.055f
        return (channel * 255f).roundToInt().coerceIn(0, 255)
    }
}
