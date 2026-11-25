package ru.ecuev.cityrayfloatingclock

import android.app.Dialog
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

internal class JournalScreen(
    private val context: Context,
    private val presentDialog: (Dialog) -> Unit = { it.show() },
    private val scrollTo: ((View) -> Unit)? = null,
    private val redraw: () -> Unit
) {
    private val locale = Locale("ru", "RU")
    private val palette = AppPalette.read(context)
    private val dialogs = AppDialogs(context)
    private val white = palette.ink
    private val muted = palette.muted
    private val accent = palette.accent
    private var mileageValue: TextView? = null
    private var hoursValue: TextView? = null
    private var mileageCaption: TextView? = null
    private var hoursCaption: TextView? = null
    private var hoursCard: LinearLayout? = null
    private var timerCard: LinearLayout? = null
    private var timerStatus: TextView? = null
    private var timerClear: TextView? = null
    private var timerBell: android.widget.ImageView? = null
    private var reminderSummary: TextView? = null
    private data class ReminderRow(val reminder: MaintenanceReminder, val description: TextView, val bell: android.widget.ImageView)
    private val reminderRows = mutableListOf<ReminderRow>()
    private var reviewRow: View? = null
    private var reviewText: TextView? = null
    private var monitorStatus: TextView? = null
    private var pendingFocus: JournalDestination? = null

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    private fun date(value: Long): String = DateFormat.getDateInstance(DateFormat.LONG, locale).format(Date(value))
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun text(parent: LinearLayout, value: String, size: Float = 15f, color: Int = white): TextView =
        TextView(parent.context).apply {
            text = value
            textSize = size
            setTextColor(color)
            setPadding(0, dp(6), 0, dp(6))
            parent.addView(this)
        }

    private fun card(parent: LinearLayout, params: LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }): LinearLayout = column().apply {
        setPadding(dp(16), dp(10), dp(16), dp(12))
        background = GradientDrawable().apply {
            setColor(palette.surface)
            cornerRadius = dp(16).toFloat()
        }
        parent.addView(this, params)
    }

    private fun action(parent: LinearLayout, value: String, run: () -> Unit): TextView {
        val previous = parent.getChildAt(parent.childCount - 1)
        return text(parent, value, 16f, accent).apply {
            minHeight = dp(48)
            gravity = android.view.Gravity.CENTER_VERTICAL
            setTypeface(typeface, Typeface.BOLD)
            isFocusable = true
            setTag(R.id.action_control, true)
            if (previous?.getTag(R.id.action_control) == true) {
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                    if (parent.orientation == LinearLayout.VERTICAL) {
                        topMargin = resources.getDimensionPixelSize(R.dimen.action_spacing)
                    } else {
                        marginStart = resources.getDimensionPixelSize(R.dimen.action_spacing)
                    }
                }
            }
            setOnClickListener { run() }
        }
    }

    fun open(destination: JournalDestination) {
        pendingFocus = destination
    }

    private fun reveal(view: View) {
        if (scrollTo != null) scrollTo.invoke(view)
        else view.post {
            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height.coerceAtMost(dp(96))), false)
        }
    }

    private var odometerAction: TextView? = null

    private fun renderMonitorControl(parent: LinearLayout) {
        val box = card(parent)
        val wanted = JournalStore.monitorWanted(context)
        monitorStatus = text(box, "", 14f, muted)
        action(box, if (wanted) "Остановить учёт" else "Начать учёт") {
            if (!JournalStore.setMonitorWanted(context, !wanted)) {
                toast("Не удалось сохранить режим учёта")
                return@action
            }
            if (wanted) {
                context.stopService(Intent(context, JournalMonitor::class.java))
            } else if (!JournalMonitor.start(context)) {
                toast("Учёт запустится при следующем открытии приложения")
            }
            redraw()
            if (!wanted) calibrateKm(startingMonitor = true)
        }
    }

    fun render(parent: LinearLayout) {
        action(card(parent), "Добавить запись обслуживания") { editEntry(null) }
        val wide = context.resources.configuration.screenWidthDp >= 640
        fun row() = LinearLayout(context).also {
            it.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            parent.addView(it, LinearLayout.LayoutParams(-1, -2))
        }
        fun columnParams(first: Boolean) = if (wide) {
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (first) marginEnd = dp(12)
                bottomMargin = dp(12)
            }
        } else LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }

        val metrics = row()
        val mileage = card(metrics, columnParams(true))
        val hours = card(metrics, columnParams(false))
        hoursCard = hours
        metricHeading(mileage, R.drawable.ic_metric_odometer, "Пробег")
        mileageValue = text(mileage, "", 29f, white).apply { setTypeface(null, Typeface.BOLD) }
        mileageCaption = text(mileage, "", 14f, muted)
        val review = symbolRow(mileage, JournalSymbol.ODOMETER)
        reviewRow = review
        reviewText = text(review, "", 14f, muted)
        odometerAction = action(mileage, "Задать пробег") { calibrateKm() }
        metricHeading(hours, R.drawable.ic_metric_engine, "Моточасы")
        hoursValue = text(hours, "", 29f, white).apply { setTypeface(null, Typeface.BOLD) }
        hoursCaption = text(hours, "", 14f, muted)
        action(hours, "Задать моточасы") { calibrateHours() }
        renderMonitorControl(parent)

        val columns = row()
        val entries = card(columns, columnParams(true))
        text(entries, "Записи обслуживания", 18f).setTypeface(null, Typeface.BOLD)
        renderEntries(entries)

        val reminders = card(columns, columnParams(false))
        val reminderHeading = text(reminders, "Напоминания", 18f).apply { setTypeface(null, Typeface.BOLD) }
        action(reminders, "+ Напоминание") { editReminder(null) }
        renderReminders(reminders, ::reminderActions)
        reminderSummary = action(mileage, "") { reveal(reminderHeading) }
        renderEngineTimer(reminders)

        refresh()
        when (pendingFocus) {
            JournalDestination.REMINDERS -> reveal(reminderHeading)
            JournalDestination.ENGINE_TIMER -> timerCard?.let(::reveal)
            JournalDestination.ODOMETER -> odometerAction?.let(::reveal)
            else -> Unit
        }
        pendingFocus = null
    }

    private fun metricHeading(parent: LinearLayout, icon: Int, name: String) {
        val row = LinearLayout(context).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        row.addView(android.widget.ImageView(context).apply {
            setImageResource(icon)
            setColorFilter(accent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(9) })
        text(row, name, 17f, accent).setTypeface(null, Typeface.BOLD)
        parent.addView(row)
    }

    private fun renderEngineTimer(parent: LinearLayout) {
        val timer = JournalStore.engineTimer(context)
        val box = itemCard(parent)
        timerCard = box
        val title = symbolRow(box, JournalSymbol.REMINDERS)
        timerBell = title.getChildAt(0) as android.widget.ImageView
        text(title, "Таймер моточасов", 18f).setTypeface(null, Typeface.BOLD)
        timerStatus = text(box, "", 14f, muted)
        action(box, if (timer.active) "Запустить заново" else "Задать таймер") { editEngineTimer() }
        timerClear = if (timer.active) {
            action(box, "") {
                if (persisted(JournalStore.clearEngineTimer(context))) redraw()
            }
        } else null
    }

    private fun editEngineTimer() = form("Таймер моточасов") { body ->
        text(body, "Отсчёт наработки начнётся с момента запуска таймера.", 14f,
            android.widget.TextView(context).currentTextColor)
        val timer = JournalStore.engineTimer(context)
        val value = input(body, "Наработка до срабатывания, ЧЧ:ММ",
            if (timer.active) JournalStore.formatHoursMinutes(timer.limitMs) else "",
            InputType.TYPE_CLASS_TEXT)
        val save: () -> Boolean = save@{
            val millis = JournalStore.parseReminderHours(value.text.toString())?.takeIf { it > 0L }
                ?: return@save invalid(value, "Укажите часы и минуты больше нуля")
            if (!persisted(JournalStore.startEngineTimer(context, millis))) return@save false
            if (!JournalMonitor.running && !JournalMonitor.start(context)) {
                toast("Таймер сохранён. Учёт запустится при следующем открытии приложения")
            }
            true
        }
        save
    }

    fun renderEntries(parent: LinearLayout, onSelect: ((MaintenanceEntry) -> Unit)? = ::entryActions) {
        val entries = JournalStore.entries(context)
        if (entries.isEmpty()) text(parent, "Записей пока нет", color = muted)
        entries.forEach { entry ->
            val item = itemCard(parent)
            if (onSelect != null) action(item, entry.title) { onSelect(entry) }
            else text(item, entry.title, 16f).setTypeface(null, Typeface.BOLD)
            val values = listOfNotNull(entry.km?.let { "$it км" },
                entry.hoursMs?.let { "${JournalStore.formatHours(it)} моточасов" })
            text(item, (listOf(date(entry.dateMs)) + values).joinToString(" · "), 14f, muted)
            if (entry.notes.isNotBlank()) text(item, entry.notes)
        }
    }

    private fun itemCard(parent: LinearLayout) = card(parent).apply {
        (background as GradientDrawable).setColor(palette.surfaceAlt)
    }

    private fun symbolRow(parent: LinearLayout, symbol: JournalSymbol) = LinearLayout(context).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(symbol.view(context), LinearLayout.LayoutParams(dp(19), dp(19)).apply { marginEnd = dp(8) })
        parent.addView(this)
    }

    fun renderReminders(parent: LinearLayout, onSelect: (MaintenanceReminder) -> Unit) {
        reminderRows.clear()
        val reminders = JournalStore.reminders(context)
        if (reminders.isEmpty()) text(parent, "Напоминаний пока нет", color = muted)
        reminders.sortedBy { it.completed }.forEach { reminder ->
            val item = itemCard(parent)
            val heading = symbolRow(item, JournalSymbol.REMINDERS)
            action(heading, reminder.title) { onSelect(reminder) }
            reminderRows += ReminderRow(reminder, text(item, "", 14f, muted), heading.getChildAt(0) as android.widget.ImageView)
        }
        refresh()
    }

    fun refresh() {
        val readings = JournalStore.readings(context)
        monitorStatus?.text = when {
            !JournalStore.monitorWanted(context) -> "Учёт пробега и моточасов остановлен"
            JournalMonitor.running -> "Учёт пробега и моточасов запущен"
            else -> "Учёт включён · ожидание запуска"
        }
        val today = ReminderDate.today()
        val km = readings.km?.let { "$it км" } ?: "не задан"
        val hours = readings.hoursMs?.let(JournalStore::formatHours) ?: "не заданы"
        mileageValue?.text = km
        hoursValue?.text = hours
        mileageCaption?.text = readings.distanceStatus
        val timer = if (timerCard != null) JournalStore.engineTimer(context) else null
        val expired = timer?.due == true
        hoursCaption?.text = if (expired) "${readings.engineStatus}\nТаймер сработал" else readings.engineStatus
        hoursCaption?.setTextColor(if (expired) accent else muted)
        hoursCard?.let { emphasize(it, expired) }
        timerCard?.let { emphasize(it, expired, palette.surfaceAlt) }
        timerBell?.visibility = if (expired) View.VISIBLE else View.GONE
        timerClear?.text = if (expired) "Снять напоминание" else "Отключить таймер"
        timerStatus?.apply {
            text = when {
                timer == null || !timer.active -> "Таймер выключен"
                timer.due -> "Таймер сработал · ${JournalStore.formatHoursMinutes(timer.limitMs)} моточасов"
                else -> {
                    val remaining = JournalStore.formatHours((timer.remainingMs + 999L) / 1000L * 1000L)
                    val limit = JournalStore.formatHoursMinutes(timer.limitMs)
                    val status = if (JournalMonitor.running) "Осталось $remaining" else "Учёт приостановлен · осталось $remaining"
                    "$status из $limit"
                }
            }
            setTextColor(if (expired) accent else muted)
        }
        reviewRow?.visibility = if (readings.review == null) View.GONE else View.VISIBLE
        reviewText?.text = readings.review?.let { "Проверьте пробег по приборной панели. $it" }
        val dueCount = reminderRows.count { it.reminder.due(readings, today) }
        reminderSummary?.apply {
            visibility = if (dueCount > 0) View.VISIBLE else View.GONE
            text = "Напоминаний к выполнению: $dueCount"
        }
        reminderRows.forEach { (item, label, bell) ->
            val due = item.due(readings, today)
            val status = when {
                item.completed -> "Выполнено"
                due -> "К выполнению"
                else -> "Запланировано"
            }
            label.text = if (item.match == ReminderMatch.SINGLE) {
                "$status · ${conditionSummary(item.conditions.single())}"
            } else {
                "$status · ${item.match.label}\n" + item.conditions.joinToString("\n") { conditionSummary(it) }
            }
            label.setTextColor(if (due) accent else muted)
            bell.visibility = if (due) View.VISIBLE else View.GONE
            bell.setColorFilter(JournalSymbol.REMINDERS.color(context))
        }
    }

    private fun emphasize(card: LinearLayout, active: Boolean, normal: Int = palette.surface) {
        (card.background as GradientDrawable).apply {
            setColor(if (active) palette.heroStart else normal)
            setStroke(if (active) dp(2) else 0, accent)
        }
    }

    private fun conditionSummary(condition: ReminderCondition): String {
        val target = when (condition.unit) {
            ReminderUnit.KM -> "${condition.target} км"
            ReminderUnit.HOURS -> "${JournalStore.formatHoursMinutes(condition.target)} моточасов"
            ReminderUnit.DATE -> reminderDate(condition.target)
        }
        if (condition.advance == 0L) return target
        val advance = when (condition.unit) {
            ReminderUnit.KM -> "${condition.advance} км"
            ReminderUnit.HOURS -> "${JournalStore.formatHoursMinutes(condition.advance)} моточасов"
            ReminderUnit.DATE -> "${condition.advance} дн."
        }
        return "$target · заранее за $advance"
    }

    private fun reminderDate(day: Long): String = DateFormat.getDateInstance(DateFormat.LONG, locale).apply {
        timeZone = ReminderDate.calendar(day).timeZone
    }.format(ReminderDate.calendar(day).time)

    private fun input(parent: LinearLayout, label: String, value: String, type: Int): EditText {
        parent.addView(TextView(parent.context).apply {
            text = label
            setTextColor(white)
            setPadding(0, dp(8), 0, 0)
        })
        return EditText(parent.context).apply {
            inputType = type
            if (type and InputType.TYPE_TEXT_FLAG_MULTI_LINE == 0) setSingleLine(true)
            setText(value)
            parent.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun form(title: String, fill: (LinearLayout) -> (() -> Boolean)) {
        val body = LinearLayout(dialogs.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(12))
        }
        val submit = fill(body)
        val scroll = ScrollView(body.context).apply { addView(body) }
        val dialog = dialogs.builder().setTitle(title).setView(scroll)
            .setNegativeButton("Отмена", null).setPositiveButton("Сохранить", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (submit()) { dialog.dismiss(); redraw() }
            }
        }
        dialog.show()
    }

    private fun calibrateKm(startingMonitor: Boolean = false) {
        val body = LinearLayout(dialogs.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(12))
        }
        val value = input(body, "Текущий пробег, км", JournalStore.readings(context).km?.toString().orEmpty(),
            InputType.TYPE_CLASS_NUMBER).apply {
            if (startingMonitor) setSelectAllOnFocus(true)
        }
        val status = TextView(body.context).apply {
            setTextColor(muted)
            text = "Введите пробег с приборной панели. При сохранении приложение считает остаток до ТО с ГУ."
            body.addView(this)
        }
        val dialog = dialogs.builder().setTitle("Пробег по приборной панели")
            .setView(ScrollView(body.context).apply { addView(body) })
            .setNegativeButton(if (startingMonitor) "Позже" else "Отмена", null)
            .setPositiveButton("Сохранить", null).create()
        dialog.show()
        if (startingMonitor) value.requestFocus()
        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
        save.setOnClickListener {
            val km = JournalStore.parseKm(value.text.toString())
            if (km == null) {
                value.error = "Введите пробег в километрах"
                return@setOnClickListener
            }
            save.isEnabled = false
            cancel.isEnabled = false
            value.isEnabled = false
            dialog.setCancelable(false)
            status.text = "Считываем остаток до ТО…"
            JournalMonitor.calibrate(context, km) { problem ->
                if (dialog.isShowing) {
                    if (problem == null) {
                        dialog.dismiss()
                        refresh()
                        toast("Пробег сохранён")
                    } else {
                        status.text = problem
                        dialog.setCancelable(true)
                        value.isEnabled = true
                        cancel.isEnabled = true
                        save.isEnabled = true
                    }
                }
            }
        }
    }

    private fun calibrateHours() = form("Начальные моточасы") { body ->
        val value = input(body, "Часы или ЧЧ:ММ:СС",
            JournalStore.readings(context).hoursMs?.let(JournalStore::formatHours).orEmpty(), InputType.TYPE_CLASS_TEXT)
        val save: () -> Boolean = {
            val hours = JournalStore.parseHours(value.text.toString())
            if (hours == null) {
                value.error = "Введите часы или ЧЧ:ММ:СС"
                false
            } else persisted(JournalStore.setEngineHours(context, hours))
        }
        save
    }

    private fun editEntry(entry: MaintenanceEntry?) =
        form(if (entry == null) "Новая запись" else "Изменить запись") { body -> entryForm(body, entry) }

    fun entryForm(body: LinearLayout, entry: MaintenanceEntry? = null): () -> Boolean {
        val readings = JournalStore.readings(context)
        val title = input(body, "Что сделано", entry?.title.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val day = Calendar.getInstance().apply { timeInMillis = entry?.dateMs ?: System.currentTimeMillis() }
        val dateButton = Button(body.context).apply {
            text = date(day.timeInMillis)
            setOnClickListener {
                presentDialog(dialogs.date({ _, year, month, dayOfMonth ->
                    day.set(year, month, dayOfMonth)
                    text = date(day.timeInMillis)
                }, day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH)))
            }
        }
        body.addView(dateButton)
        val initialKm = if (entry == null) readings.km else entry.km
        val initialHours = if (entry == null) readings.hoursMs else entry.hoursMs
        val km = input(body, "Пробег, км", initialKm?.toString().orEmpty(), InputType.TYPE_CLASS_NUMBER)
        val hours = input(body, "Моточасы", initialHours?.let(JournalStore::formatHours).orEmpty(), InputType.TYPE_CLASS_TEXT)
        val notes = input(body, "Заметка", entry?.notes.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val save: () -> Boolean = {
            val name = title.text.toString().trim()
            val distance = JournalStore.parseKm(km.text.toString())
            val duration = JournalStore.parseHours(hours.text.toString())
            when {
                name.isEmpty() -> invalid(title, "Укажите название работы")
                distance == null && km.text.isNotBlank() -> invalid(km, "Введите пробег в километрах")
                duration == null && hours.text.isNotBlank() -> invalid(hours, "Введите часы или ЧЧ:ММ:СС")
                else -> persisted(JournalStore.putEntry(context, MaintenanceEntry(
                    entry?.id ?: UUID.randomUUID().toString(), name, day.timeInMillis, distance, duration, notes.text.toString().trim()
                )))
            }
        }
        return save
    }

    private fun editReminder(reminder: MaintenanceReminder?) =
        form("Напоминание") { body -> reminderForm(body, reminder) }

    fun reminderForm(body: LinearLayout, reminder: MaintenanceReminder? = null): () -> Boolean {
        val title = input(body, "Что нужно сделать", reminder?.title.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val modes = ReminderMatch.entries
        val units = ReminderUnit.entries
        fun selector(labels: List<String>) = Spinner(body.context, Spinner.MODE_DROPDOWN).apply {
            adapter = ArrayAdapter(body.context, android.R.layout.simple_spinner_dropdown_item, labels)
            dropDownWidth = LinearLayout.LayoutParams.MATCH_PARENT
            body.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        text(body, "Когда напомнить", 14f, title.currentTextColor)
        val mode = selector(modes.map { it.label })
        val singleUnit = selector(units.map { it.label })
        val multi = LinearLayout(body.context).apply { orientation = LinearLayout.VERTICAL; body.addView(this) }
        val checks = units.associateWith { unit ->
            android.widget.CheckBox(body.context).apply {
                text = unit.label
                isChecked = reminder?.conditions?.any { it.unit == unit } ?: (unit == ReminderUnit.KM)
                multi.addView(this)
            }
        }
        val hint = text(multi, "Выберите не менее двух условий", 13f, title.currentTextColor)
        val groups = units.associateWith { unit ->
            LinearLayout(body.context).apply { orientation = LinearLayout.VERTICAL; body.addView(this) }
        }
        val editors = units.associateWith { unit ->
            val previous = reminder?.conditions?.find { it.unit == unit }
            conditionEditor(groups.getValue(unit), unit, previous, title.currentTextColor)
        }
        mode.setSelection(reminder?.match?.ordinal ?: 0)
        singleUnit.setSelection(reminder?.conditions?.firstOrNull()?.unit?.ordinal ?: 0)
        fun selectedMode() = modes[mode.selectedItemPosition.coerceAtLeast(0)]
        fun selectedUnits() = if (selectedMode() == ReminderMatch.SINGLE) {
            listOf(units[singleUnit.selectedItemPosition.coerceAtLeast(0)])
        } else units.filter { checks.getValue(it).isChecked }
        fun update() {
            val single = selectedMode() == ReminderMatch.SINGLE
            singleUnit.visibility = if (single) View.VISIBLE else View.GONE
            multi.visibility = if (single) View.GONE else View.VISIBLE
            val selected = selectedUnits()
            groups.forEach { (unit, group) ->
                group.visibility = if (unit in selected) View.VISIBLE else View.GONE
            }
            hint.visibility = if (selected.size < 2) View.VISIBLE else View.GONE
        }
        val selectionListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = update()
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        mode.onItemSelectedListener = selectionListener
        singleUnit.onItemSelectedListener = selectionListener
        checks.values.forEach { it.setOnCheckedChangeListener { _, _ -> update() } }
        update()

        return save@{
            val name = title.text.toString().trim()
            if (name.isEmpty()) return@save invalid(title, "Укажите название")
            val selected = selectedUnits()
            if (selectedMode() != ReminderMatch.SINGLE && selected.size < 2) {
                toast("Выберите два или три условия")
                return@save false
            }
            val conditions = selected.map { editors.getValue(it).invoke() ?: return@save false }
            persisted(JournalStore.putReminder(context, MaintenanceReminder(
                reminder?.id ?: UUID.randomUUID().toString(), name, selectedMode(), conditions, reminder?.completed ?: false
            )))
        }
    }

    private fun conditionEditor(body: LinearLayout, unit: ReminderUnit, previous: ReminderCondition?,
                                headingColor: Int): () -> ReminderCondition? {
        text(body, unit.label, 16f, headingColor).setTypeface(null, Typeface.BOLD)
        if (unit == ReminderUnit.DATE) {
            var day = previous?.target
            body.addView(Button(body.context).apply {
                text = day?.let(::reminderDate) ?: "Выбрать дату"
                isAllCaps = false
                setOnClickListener {
                    val picked = ReminderDate.calendar(day ?: ReminderDate.today())
                    presentDialog(dialogs.date({ _, year, month, date ->
                        val newDay = ReminderDate.fromParts(year, month, date)
                        day = newDay
                        text = reminderDate(newDay)
                    }, picked.get(Calendar.YEAR), picked.get(Calendar.MONTH), picked.get(Calendar.DAY_OF_MONTH)))
                }
            })
            val days = input(body, "Предупредить заранее, дней",
                previous?.advance?.toString() ?: "0", InputType.TYPE_CLASS_NUMBER)
            return read@{
                val target = day ?: run { toast("Выберите дату в календаре"); return@read null }
                val lead = days.text.toString().trim().toIntOrNull()?.takeIf { it >= 0 }?.toLong()
                if (lead == null) {
                    invalid(days, "Введите число дней от нуля")
                    return@read null
                }
                ReminderCondition(unit, target, lead)
            }
        }

        val hours = unit == ReminderUnit.HOURS
        fun format(value: Long) = if (hours) JournalStore.formatHoursMinutes(value) else value.toString()
        val type = if (hours) InputType.TYPE_CLASS_TEXT else InputType.TYPE_CLASS_NUMBER
        val target = input(body, if (hours) "Порог, ЧЧ:ММ" else "Порог, км",
            previous?.target?.let(::format).orEmpty(), type)
        val advance = input(body, if (hours) "Предупредить заранее, ЧЧ:ММ" else "Предупредить заранее, км",
            previous?.advance?.let(::format) ?: "0", type)
        fun parse(field: EditText, saved: Long?): Long? {
            val entered = field.text.toString().trim()
            if (!hours) return JournalStore.parseKm(entered)
            if (saved != null && entered == format(saved)) return saved
            return JournalStore.parseReminderHours(entered)
        }
        return read@{
            val threshold = parse(target, previous?.target)
            if (threshold == null) {
                invalid(target, "Проверьте показание")
                return@read null
            }
            val lead = parse(advance, previous?.advance)
            if (lead == null || lead > threshold) {
                invalid(advance, "Укажите значение от нуля до порога")
                return@read null
            }
            ReminderCondition(unit, threshold, lead)
        }
    }

    private fun entryActions(entry: MaintenanceEntry) {
        dialogs.builder().setTitle(entry.title).setItems(arrayOf("Изменить", "Удалить")) { _, index ->
            if (index == 0) editEntry(entry) else confirmDelete { JournalStore.deleteEntry(context, entry.id) }
        }.show()
    }

    private fun reminderActions(reminder: MaintenanceReminder) {
        val toggle = if (reminder.completed) "Вернуть в активные" else "Отметить выполненным"
        dialogs.builder().setTitle(reminder.title).setItems(arrayOf("Изменить", toggle, "Удалить")) { _, index ->
            when (index) {
                0 -> editReminder(reminder)
                1 -> if (persisted(JournalStore.putReminder(context, reminder.copy(completed = !reminder.completed)))) redraw()
                2 -> confirmDelete { JournalStore.deleteReminder(context, reminder.id) }
            }
        }.show()
    }

    private fun confirmDelete(delete: () -> Boolean) {
        dialogs.builder().setTitle("Удалить?")
            .setNegativeButton("Отмена", null).setPositiveButton("Удалить") { _, _ ->
                if (persisted(delete())) redraw()
            }.show()
    }

    private fun persisted(ok: Boolean): Boolean {
        if (!ok) toast("Не удалось сохранить изменения")
        return ok
    }

    private fun invalid(field: EditText, message: String): Boolean {
        field.error = message
        return false
    }

    private fun toast(value: String) = Toast.makeText(context, value, Toast.LENGTH_LONG).show()
}
