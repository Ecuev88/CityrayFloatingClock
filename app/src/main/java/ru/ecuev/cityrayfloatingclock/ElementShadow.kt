package ru.ecuev.cityrayfloatingclock
import android.content.Context
import kotlin.math.abs
import kotlin.math.ceil
internal data class ElementShadow(val width: Int, val blur: Int, val x: Int, val y: Int, val color: Int) {
    val padding: Int get() = if (android.graphics.Color.alpha(color)==0) 0 else ceil(width + blur*1.5 + maxOf(abs(x),abs(y))).toInt()
    companion object {
        const val DATE = "date.shadow."
        const val MEDIA = "mediaStrip.shadow."
        const val INDICATOR = "indicator.shadow."
        const val WIDGET = "widget.shadow."
        val fields = listOf("width","blur","x","y","color")
        val keys = (listOf(DATE,MEDIA,INDICATOR,WIDGET) + TemperatureKind.entries.map { it.shadowPrefix }).flatMap { prefix -> fields.map { prefix+it } }
        fun clock(c: Context) = ElementShadow(Prefs.integer(c,SHADOW_WIDTH,0),Prefs.integer(c,"shadowRadius",4),Prefs.integer(c,"shadowX",1),Prefs.integer(c,"shadowY",1),Prefs.integer(c,"shadowColor",0x99000000.toInt()))
        fun defaults(c: Context,prefix: String) = if(prefix==WIDGET || prefix==DATE) clock(c) else ElementShadow(0,0,0,0,0)
        fun read(c: Context,prefix: String): ElementShadow {
            val a=defaults(c,prefix)
            return ElementShadow(Prefs.integer(c,prefix+"width",a.width).coerceIn(0,12),Prefs.integer(c,prefix+"blur",a.blur).coerceIn(0,30),Prefs.integer(c,prefix+"x",a.x).coerceIn(-15,15),Prefs.integer(c,prefix+"y",a.y).coerceIn(-15,15),Prefs.integer(c,prefix+"color",a.color))
        }
        fun write(c: Context,prefix: String,s: ElementShadow) {
            val edit=Prefs.storage(c).edit()
            fields.zip(listOf(s.width,s.blur,s.x,s.y,s.color)).forEach { (k,v) -> edit.putInt(prefix+k,v) }
            edit.apply()
        }
        // Preserve the formerly shared shadow, including partially populated older backups.
        fun migrateDate(c: Context) {
            val p = Prefs.storage(c)
            val a = clock(c)
            val edit = p.edit()
            fields.zip(listOf(a.width,a.blur,a.x,a.y,a.color)).forEach { (k,v) ->
                if (!p.contains(DATE+k)) edit.putInt(DATE+k,v)
            }
            edit.apply()
        }
        fun migrateWidget(c: Context) {
            if (!Prefs.storage(c).contains(WIDGET+"color")) write(c,WIDGET,read(c,WIDGET))
        }
    }
}
