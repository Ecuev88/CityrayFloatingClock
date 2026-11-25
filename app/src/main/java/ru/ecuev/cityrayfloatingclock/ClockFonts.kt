package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.UUID

internal object ClockFonts {
    const val KEY = "font"
    private const val DEFAULT = "thin"
    private const val CUSTOM = "custom:"
    private const val MAX_BYTES = 32 * 1024 * 1024

    data class Choice(val id: String, val name: String) {
        val imported get() = id.startsWith(CUSTOM)
    }

    private val builtIns = listOf(
        Choice(DEFAULT, "Тонкий"), Choice("regular", "Обычный"), Choice("bold", "Полужирный"),
        Choice("mono", "Моноширинный"), Choice("serif", "С засечками"),
        Choice("oxanium", "Oxanium SemiBold"), Choice("exo2", "Exo 2 Light")
    )
    private val cache = linkedMapOf<String, Typeface>()
    private val customId = Regex("custom:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    private fun files(context: Context) = File(context.filesDir, "clock-fonts")
    private fun index(context: Context) = context.getSharedPreferences("clock_fonts", Context.MODE_PRIVATE)
    private fun file(context: Context, id: String) = File(files(context), id.removePrefix(CUSTOM) + ".font")

    fun choices(context: Context): List<Choice> = builtIns + index(context).all.mapNotNull { (id, name) ->
        if (name is String && customId.matches(id) && file(context, id).isFile) Choice(id, name) else null
    }.sortedBy { it.name.lowercase() }

    fun selectedId(context: Context) = Prefs.string(context, KEY, DEFAULT)

    @Synchronized
    fun typeface(context: Context): Typeface {
        val id = selectedId(context)
        cache[id]?.let { return it }
        val font = when (id) {
            DEFAULT -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "bold" -> Typeface.DEFAULT_BOLD
            "mono" -> Typeface.MONOSPACE
            "serif" -> Typeface.SERIF
            "regular" -> Typeface.DEFAULT
            "oxanium" -> Typeface.createFromAsset(context.assets, "fonts/oxanium-semibold.ttf")
            "exo2" -> Typeface.createFromAsset(context.assets, "fonts/exo2-light.ttf")
            else -> if (customId.matches(id)) runCatching { readTypeface(file(context, id)) }.getOrNull()
                else null
        }
        if (font != null) {
            if (cache.size >= 8) cache.remove(cache.keys.first())
            cache[id] = font
        }
        return font ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
    }

    fun import(context: Context, uri: Uri): Choice {
        val id = CUSTOM + UUID.randomUUID().toString()
        val destination = file(context, id)
        val folder = files(context)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Не удалось создать папку шрифтов")
        val temporary = File.createTempFile("import-", ".tmp", folder)
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Не удалось открыть файл шрифта")
            input.use { stream ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val size = stream.read(buffer)
                        if (size < 0) break
                        total += size
                        if (total > MAX_BYTES) throw IOException("Файл шрифта превышает 32 МБ")
                        output.write(buffer, 0, size)
                    }
                }
            }
            if (!isSfnt(temporary) || runCatching { readTypeface(temporary) }.getOrNull() == null)
                throw IOException("Выбери корректный файл шрифта TTF или OTF")
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull().orEmpty().filterNot(Char::isISOControl).trim().take(100).ifEmpty { "Мой шрифт" }
            if (!temporary.renameTo(destination)) throw IOException("Не удалось сохранить шрифт")
            if (!index(context).edit().putString(id, name).commit()) {
                index(context).edit().remove(id).apply()
                destination.delete()
                throw IOException("Не удалось добавить шрифт в список")
            }
            return Choice(id, name)
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun delete(context: Context, choice: Choice): Boolean {
        if (!customId.matches(choice.id)) return false
        val font = file(context, choice.id)
        if (font.exists() && !font.delete()) return false
        cache.remove(choice.id)
        index(context).edit().remove(choice.id).apply()
        if (selectedId(context) == choice.id) Prefs.putString(context, KEY, DEFAULT)
        return true
    }

    private fun readTypeface(file: File): Typeface? {
        if (!file.isFile) return null
        return if (Build.VERSION.SDK_INT >= 26) Typeface.Builder(file).build()
        else Typeface.createFromFile(file)
    }

    private fun isSfnt(file: File): Boolean = java.io.RandomAccessFile(file, "r").use {
        if (it.length() < 12) return@use false
        val signature = it.readInt()
        val count = it.readUnsignedShort()
        signature in listOf(0x00010000, 0x4F54544F, 0x74727565) && count > 0 && 12L + 16L * count <= it.length()
    }
}
