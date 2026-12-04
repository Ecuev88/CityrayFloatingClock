package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

internal enum class TemperatureKind(val label: String, val shortLabel: String, val sensorId: Int, val defaultColor: Int, val prefix: String) {
    OUTSIDE("Наружная температура", "OUT", TemperatureClient.OUTSIDE, 0xFF70CFFF.toInt(), "temperature.out"),
    INSIDE("Температура салона", "IN", TemperatureClient.INSIDE, 0xFFFFB460.toInt(), "temperature.in");
    val enabled get() = "$prefix.enabled"
    val style get() = "$prefix.style"
    val iconSize get() = "$prefix.iconSize"
    val textSize get() = "$prefix.textSize"
    val iconColor get() = "$prefix.iconColor"
    val textColor get() = "$prefix.textColor"
    val movable get() = "$prefix.movable"
    val autoContrast get() = "$prefix.autoContrast"
    val shadowPrefix get() = "$prefix.shadow."
    val position get() = IndicatorPosition.Keys(prefix)
    fun isEnabled(c: Context) = Prefs.boolean(c, enabled, false)
    fun style(c: Context) = Prefs.integer(c,style,0).coerceIn(0,2)
    companion object {
        val styles = arrayOf("Термометр, солнце / автомобиль", "Термометр с OUT / IN", "Только OUT / IN")
        fun initial(c: Context, screen: Point, clock: ClockTapArea, sizes: Map<TemperatureKind,Point>): Map<IndicatorPosition.Keys,IndicatorPosition> {
            val gap=(8*c.resources.displayMetrics.density).roundToInt()
            val width=sizes.values.sumOf{it.x}+gap
            val height=sizes.values.maxOf{it.y}
            val y=if(clock.bottom+gap+height<=screen.y) clock.bottom+gap else (clock.top-gap-height).coerceAtLeast(0)
            val start=IndicatorPosition(clock.left,y).fit(screen.x,screen.y,width,height)
            var x=start.x
            return entries.associate { kind -> val size=sizes.getValue(kind); val p=IndicatorPosition(x,y).fit(screen.x,screen.y,size.x,size.y); x+=size.x+gap; kind.position to p }
        }
    }
}

/** Main thread owns scheduling state; each active period owns one worker. No polling while disabled. */
internal class TemperatureMonitor(private val context: Context, private val changed: (Map<TemperatureKind,Int>) -> Unit) {
    private val main=Handler(Looper.getMainLooper())
    private var wanted=emptySet<TemperatureKind>()
    private var generation=0
    private var worker: ScheduledThreadPoolExecutor?=null
    fun update(enabled: Set<TemperatureKind>) {
        if (enabled==wanted) return
        stop()
        if(enabled.isEmpty()) return
        wanted=enabled.toSet()
        val token=generation
        val selected=wanted
        val client=TemperatureClient(context)
        val executor=ScheduledThreadPoolExecutor(1) { task -> Thread(task,"CityrayTemperature").apply { isDaemon=true } }
        worker=executor
        executor.removeOnCancelPolicy=true
        val lastErrors=mutableMapOf<TemperatureKind,String>()
        executor.scheduleWithFixedDelay({
            val values=linkedMapOf<TemperatureKind,Int>()
            for(kind in selected) {
                if(Thread.currentThread().isInterrupted) break
                try {
                    val raw=client.read(kind.sensorId)
                    if(TemperatureMath.valid(raw)) {
                        values[kind]=TemperatureMath.round(raw)
                        if(lastErrors.remove(kind)!=null) DiagnosticLog.record(context,"temperature","available",kind.shortLabel)
                    } else {
                        val error="Invalid or non-numeric reading"
                        if(lastErrors.put(kind,error)!=error) DiagnosticLog.record(context,"temperature","unavailable",kind.shortLabel+": "+error)
                    }
                } catch(error: Exception) {
                    val detail=error.javaClass.simpleName+": "+(error.message?:"")
                    if(lastErrors.put(kind,detail)!=detail) DiagnosticLog.record(context,"temperature","unavailable",kind.shortLabel+": "+detail)
                } catch(error: LinkageError) {
                    val detail=error.javaClass.simpleName
                    if(lastErrors.put(kind,detail)!=detail) DiagnosticLog.record(context,"temperature","unavailable",kind.shortLabel+": "+detail)
                }
            }
            main.post { if(token==generation) changed(values) }
        },0L,10L,TimeUnit.SECONDS)
    }
    fun stop() {
        generation++
        wanted=emptySet()
        worker?.shutdownNow()
        worker=null
        changed(emptyMap())
    }
}

/** Draws three vector styles with an optional cached shadow mask. All sizes are independent. */
internal class TemperatureBadge(context: Context, val kind: TemperatureKind): View(context) {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private var value: Int?=null
    private var darkText: Boolean?=null
    private var effect = ElementShadow.read(context, kind.shadowPrefix)
    private var shadowBitmap: Bitmap? = null
    private data class ShadowKey(val width: Int, val height: Int, val reading: Int,
        val style: Int, val iconSize: Float, val textSize: Float, val ink: Int, val text: Int,
        val effect: ElementShadow)
    private var shadowKey: ShadowKey? = null
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private fun releaseShadow() {
        // The hardware renderer may still hold the previous bitmap in a display list.
        shadowBitmap = null
        shadowKey = null
    }
    override fun onDetachedFromWindow() {
        releaseShadow()
        super.onDetachedFromWindow()
    }
    private val density get()=resources.displayMetrics.density
    private val iconPx get()=Prefs.integer(context,kind.iconSize,24).coerceIn(10,64)*density
    private val textPx get()=Prefs.integer(context,kind.textSize,18).coerceIn(10,64)*density
    private val gap get()=4*density
    private fun prefixWidth(): Float = when(kind.style(context)) { 0->iconPx*1.45f;1->iconPx;else->{ p.textSize=iconPx*.60f;p.typeface=Typeface.DEFAULT_BOLD;p.measureText(kind.shortLabel) } }
    fun update(reading: Int?, polarity: Boolean?) {
        if(value==reading && darkText==polarity) return
        value=reading; darkText=polarity
        if (reading == null) releaseShadow()
        contentDescription=kind.label+": "+(reading?.let(TemperatureMath::label)?:"нет данных")
        invalidate()
    }
    fun applyStyle() {
        val next = ElementShadow.read(context, kind.shadowPrefix)
        if (effect != next) { effect = next; releaseShadow() }
        requestLayout();invalidate()
    }
    override fun onMeasure(w: Int,h: Int) {
        val prefix=prefixWidth()
        p.textSize=textPx;p.typeface=Typeface.DEFAULT
        val pad = effect.padding
        val width=ceil(prefix+gap+p.measureText("−100°")+2*density).toInt()+2*pad
        val height=ceil(max(iconPx,textPx*1.25f)+2*density).toInt()+2*pad
        setMeasuredDimension(resolveSize(width,w),resolveSize(height,h))
    }
    private fun line(c: Canvas,x1:Float,y1:Float,x2:Float,y2:Float) = c.drawLine(x1,y1,x2,y2,p)
    private fun path(c: Canvas, points: FloatArray, closed:Boolean=false) {
        val q=Path();q.moveTo(points[0],points[1]);var i=2;while(i<points.size){q.lineTo(points[i],points[i+1]);i+=2};if(closed)q.close();c.drawPath(q,p)
    }
    private fun text(c:Canvas,s:String,x:Float,y:Float,size:Float,color:Int,bold:Boolean=false) {
        p.style=Paint.Style.FILL;p.color=color;p.textSize=size;p.typeface=if(bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        c.drawText(s,x,y-(p.ascent()+p.descent())/2,p)
    }
    override fun onDraw(c:Canvas) {
        super.onDraw(c)
        val reading=value?:return
        val contrast=darkText.takeIf{Prefs.boolean(context,kind.autoContrast,true)}
        val ink=adaptiveIndicatorColor(Prefs.integer(context,kind.iconColor,Color.WHITE),contrast)
        val color=adaptiveIndicatorColor(Prefs.integer(context,kind.textColor,kind.defaultColor),contrast)
        val pad = effect.padding
        val style = kind.style(context)
        if (pad > 0 && width > 2*pad && height > 2*pad) {
            val key = ShadowKey(width, height, reading, style, iconPx, textPx, ink, color, effect)
            if (shadowKey != key) {
                releaseShadow()
                // Rebuild only on reading, appearance or size changes, not on every draw.
                val base = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                val bc = Canvas(base)
                bc.translate(pad.toFloat(),pad.toFloat())
                drawGlyph(bc,reading,ink,color,style,height-2*pad)
                val alpha = base.extractAlpha()
                val spread = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                val sc = Canvas(spread)
                val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.BLACK }
                sc.drawBitmap(alpha,0f,0f,pen)
                if(effect.width>0) for(i in 0 until 16) {
                    val angle=i*Math.PI/8
                    sc.drawBitmap(alpha,(kotlin.math.cos(angle)*effect.width).toFloat(),(kotlin.math.sin(angle)*effect.width).toFloat(),pen)
                }
                val offsets=IntArray(2)
                val blurPen=Paint().apply { if(effect.blur>0) maskFilter=BlurMaskFilter(effect.blur.toFloat(),BlurMaskFilter.Blur.NORMAL) }
                val blurred=spread.extractAlpha(blurPen,offsets)
                val result=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                Canvas(result).drawBitmap(blurred,(offsets[0]+effect.x).toFloat(),(offsets[1]+effect.y).toFloat(),Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=effect.color })
                base.recycle();alpha.recycle();spread.recycle();blurred.recycle()
                shadowBitmap=result;shadowKey=key
            }
            shadowBitmap?.let { c.drawBitmap(it,0f,0f,bitmapPaint) }
        }
        val saved=c.save()
        c.translate(pad.toFloat(),pad.toFloat())
        drawGlyph(c,reading,ink,color,style,(height-2*pad).coerceAtLeast(1))
        c.restoreToCount(saved)
    }
    private fun drawGlyph(c:Canvas, reading:Int, ink:Int, color:Int, style:Int, contentHeight:Int) {
        val mid=contentHeight/2f
        val prefix=prefixWidth()
        if(style==2) text(c,kind.shortLabel,density,mid,iconPx*.60f,ink,true)
        else {
            c.save();c.translate(density,mid-iconPx/2);c.scale(iconPx/48f,iconPx/48f)
            p.color=ink;p.style=Paint.Style.STROKE;p.strokeWidth=1.9f;p.strokeCap=Paint.Cap.ROUND;p.strokeJoin=Paint.Join.ROUND
            if(style==1) { c.translate(10f,0f);c.scale(.77f,.77f) }
            val thermometer=Path().apply { moveTo(5f,30f);lineTo(5f,9f);quadTo(5f,4f,10f,4f);quadTo(15f,4f,15f,9f);lineTo(15f,30f);cubicTo(24f,38f,15f,47f,10f,43f);cubicTo(0f,47f,-4f,36f,5f,30f);close() }
            c.translate(3f,0f);c.drawPath(thermometer,p)
            p.color=color;p.strokeWidth=3f;line(c,10f,15f,10f,36f);p.style=Paint.Style.FILL;c.drawCircle(10f,36f,4f,p)
            c.restore()
            if(style==1) {
                p.textSize=iconPx*.25f;p.typeface=Typeface.DEFAULT_BOLD
                text(c,kind.shortLabel,density+(iconPx-p.measureText(kind.shortLabel))/2,mid+iconPx*.37f,iconPx*.25f,ink,true)
            } else {
                c.save();c.translate(density+iconPx*.49f,mid-iconPx*.40f);c.scale(iconPx/48f,iconPx/48f)
                p.color=ink;p.style=Paint.Style.STROKE;p.strokeWidth=1.8f
                if(kind==TemperatureKind.OUTSIDE) {
                    c.drawCircle(21f,19f,8f,p)
                    for(i in 0..7) { val a=i*Math.PI/4; val x=kotlin.math.cos(a).toFloat();val y=kotlin.math.sin(a).toFloat();line(c,21+12*x,19+12*y,21+16*x,19+16*y) }
                } else {
                    val car=Path().apply {moveTo(4f,20f);lineTo(8f,8f);quadTo(9f,4f,15f,4f);lineTo(29f,4f);quadTo(35f,4f,36f,8f);lineTo(40f,20f);quadTo(43f,22f,43f,27f);lineTo(43f,35f);quadTo(43f,38f,40f,38f);lineTo(4f,38f);quadTo(1f,38f,1f,35f);lineTo(1f,27f);quadTo(1f,22f,4f,20f);close()}
                    c.drawPath(car,p);path(c,floatArrayOf(7f,19f,12f,9f,32f,9f,37f,19f),true)
                    line(c,4f,18f,0f,17f);line(c,40f,18f,44f,17f)
                    p.style=Paint.Style.FILL
                    path(c,floatArrayOf(6f,25f,15f,28f,6f,28f),true);path(c,floatArrayOf(38f,25f,29f,28f,38f,28f),true)
                    c.drawRoundRect(5f,38f,12f,42f,1.5f,1.5f,p);c.drawRoundRect(32f,38f,39f,42f,1.5f,1.5f,p)
                    p.style=Paint.Style.STROKE;line(c,18f,30f,26f,30f);line(c,17f,34f,27f,34f)
                }
                c.restore()
            }
        }
        text(c,TemperatureMath.label(reading),density+prefix+gap,mid,textPx,color)
    }
}
