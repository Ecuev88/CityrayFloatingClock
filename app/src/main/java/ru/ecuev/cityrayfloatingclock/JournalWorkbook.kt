package ru.ecuev.cityrayfloatingclock

import java.io.OutputStream
import java.io.Writer
import java.util.Calendar
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Streams an Excel workbook using only the ZIP and XML formats built into Android. */
internal object JournalWorkbook {
    const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PACKAGE = "http://schemas.openxmlformats.org/package/2006"
    private const val MIME_PREFIX = "application/vnd.openxmlformats-officedocument.spreadsheetml."
    private val march1900 = ReminderDate.fromParts(1900, Calendar.MARCH, 1)

    private data class Column(val label: String, val width: Int)
    private data class Cell(val value: Any, val style: Int = 0)

    fun write(destination: OutputStream, entries: List<MaintenanceEntry>, reminders: List<MaintenanceReminder>) {
        ZipOutputStream(destination).use { zip ->
            zip.xml("[Content_Types].xml") {
                append("""
                    <Types xmlns="$PACKAGE/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="${MIME_PREFIX}sheet.main+xml"/>
                      <Override PartName="/xl/styles.xml" ContentType="${MIME_PREFIX}styles+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="${MIME_PREFIX}worksheet+xml"/>
                      <Override PartName="/xl/worksheets/sheet2.xml" ContentType="${MIME_PREFIX}worksheet+xml"/>
                    </Types>
                """.trimIndent())
            }
            zip.xml("_rels/.rels") {
                append("""
                    <Relationships xmlns="$PACKAGE/relationships">
                      <Relationship Id="rId1" Type="$OFFICE/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                """.trimIndent())
            }
            zip.xml("xl/workbook.xml") {
                append("""
                    <workbook xmlns="$MAIN" xmlns:r="$OFFICE">
                      <bookViews><workbookView activeTab="0"/></bookViews>
                      <sheets>
                        <sheet name="Записи ТО" sheetId="1" r:id="rId1"/>
                        <sheet name="Напоминания" sheetId="2" r:id="rId2"/>
                      </sheets>
                    </workbook>
                """.trimIndent())
            }
            zip.xml("xl/_rels/workbook.xml.rels") {
                append("""
                    <Relationships xmlns="$PACKAGE/relationships">
                      <Relationship Id="rId1" Type="$OFFICE/worksheet" Target="worksheets/sheet1.xml"/>
                      <Relationship Id="rId2" Type="$OFFICE/worksheet" Target="worksheets/sheet2.xml"/>
                      <Relationship Id="rId3" Type="$OFFICE/styles" Target="styles.xml"/>
                    </Relationships>
                """.trimIndent())
            }
            zip.xml("xl/styles.xml") {
                append("""
                    <styleSheet xmlns="$MAIN">
                      <numFmts count="2">
                        <numFmt numFmtId="164" formatCode="dd.mm.yyyy"/>
                        <numFmt numFmtId="165" formatCode="[h]:mm:ss"/>
                      </numFmts>
                      <fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="Calibri"/></font></fonts>
                      <fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF244B69"/><bgColor indexed="64"/></patternFill></fill></fills>
                      <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                      <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                      <cellXfs count="5">
                        <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                        <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
                        <xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
                        <xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
                        <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment wrapText="1" vertical="top"/></xf>
                      </cellXfs>
                      <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
                    </styleSheet>
                """.trimIndent())
            }

            val calendar = Calendar.getInstance()
            zip.sheet(1, listOf(
                Column("Дата", 14), Column("Работа", 34), Column("Пробег, км", 15),
                Column("Моточасы", 16), Column("Примечание", 60)
            ), entries.asSequence().map { entry ->
                calendar.timeInMillis = entry.dateMs
                listOf(date(ReminderDate.today(calendar)), Cell(entry.title, 4), entry.km?.let { Cell(it) },
                    entry.hoursMs?.let(::duration), Cell(entry.notes, 4))
            })
            zip.sheet(2, listOf(
                Column("Напоминание", 34), Column("Состояние", 17), Column("Сочетание условий", 26),
                Column("Условие", 18), Column("Порог", 17), Column("Заранее (км, ч или дни)", 27)
            ), reminders.asSequence().flatMap { reminder ->
                reminder.conditions.asSequence().map { condition ->
                    val threshold = when (condition.unit) {
                        ReminderUnit.DATE -> date(condition.target)
                        ReminderUnit.HOURS -> duration(condition.target)
                        ReminderUnit.KM -> Cell(condition.target)
                    }
                    val advance = if (condition.unit == ReminderUnit.HOURS) duration(condition.advance)
                        else Cell(condition.advance)
                    listOf(Cell(reminder.title, 4), Cell(if (reminder.completed) "Выполнено" else "Активно"),
                        Cell(reminder.match.label), Cell(condition.unit.label), threshold, advance)
                }
            })
        }
    }

    private fun date(unixDay: Long) = Cell(unixDay + if (unixDay < march1900) 25_568L else 25_569L, 2)
    private fun duration(ms: Long) = Cell(ms / 86_400_000.0, 3)

    private fun ZipOutputStream.xml(path: String, content: Writer.() -> Unit) {
        putNextEntry(ZipEntry(path))
        val writer = bufferedWriter(Charsets.UTF_8)
        writer.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        writer.content()
        writer.flush()
        closeEntry()
    }

    private fun ZipOutputStream.sheet(index: Int, columns: List<Column>, rows: Sequence<List<Cell?>>) {
        xml("xl/worksheets/sheet$index.xml") {
            append("<worksheet xmlns=\"$MAIN\"><sheetViews><sheetView workbookViewId=\"0\">")
            append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>")
            append("</sheetView></sheetViews><cols>")
            columns.forEachIndexed { offset, column ->
                val number = offset + 1
                append("<col min=\"$number\" max=\"$number\" width=\"${column.width}\" customWidth=\"1\"/>")
            }
            append("</cols><sheetData>")
            row(1, columns.map { Cell(it.label, 1) })
            var rowNumber = 1
            for (cells in rows) row(++rowNumber, cells)
            append("</sheetData><autoFilter ref=\"A1:${'A' + columns.lastIndex}$rowNumber\"/></worksheet>")
        }
    }

    private fun Writer.row(number: Int, cells: List<Cell?>) {
        append("<row r=\"$number\">")
        cells.forEachIndexed { index, cell ->
            if (cell == null) return@forEachIndexed
            append("<c r=\"${'A' + index}$number\" s=\"${cell.style}\"")
            if (cell.value is String) {
                append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                writeText(cell.value)
                append("</t></is></c>")
            } else append("><v>${cell.value}</v></c>")
        }
        append("</row>")
    }

    private fun Writer.writeText(value: String) {
        for (ch in value.take(32_767)) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '\r' -> append("&#13;")
            '\n', '\t' -> append(ch)
            in '\u0020'..'\uFFFD' -> append(ch)
        }
    }
}
