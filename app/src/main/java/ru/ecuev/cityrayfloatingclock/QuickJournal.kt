package ru.ecuev.cityrayfloatingclock

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal class QuickJournal(
    context: Context,
    private val activityWindow: Boolean = false,
    private val onClose: () -> Unit = {},
    private val openFullJournal: () -> Unit
) {
    private val theme = ContextThemeWrapper(context, android.R.style.Theme_Material)
    private var window: Dialog? = null
    private var calendar: Dialog? = null
    private var hoursLabel: TextView? = null
    private var visibleJournal: JournalScreen? = null
    private val palette get() = AppPalette.read(theme)

    private fun dp(value: Int) = (value * theme.resources.displayMetrics.density + 0.5f).toInt()

    fun toggle(anchor: View) {
        if (window != null) {
            dismiss()
            return
        }
        val position = IntArray(2)
        anchor.getLocationOnScreen(position)
        open(anchor, Rect(position[0], position[1], position[0] + anchor.width, position[1] + anchor.height),
            JournalDestination.OVERVIEW)
    }

    fun open(visibleView: View, anchor: Rect?, destination: JournalDestination): Boolean {
        val display = visibleView.display ?: return false
        val bounds = Rect()
        visibleView.getWindowVisibleDisplayFrame(bounds)
        val screen = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(screen)
        if (!bounds.intersect(0, 0, screen.x, screen.y)) return false

        val source = anchor?.takeIf { !it.isEmpty && Rect.intersects(it, bounds) }
        val gap = dp(6)
        val below = ((source?.bottom ?: bounds.top) + gap).coerceAtLeast(bounds.top + gap)
        val above = ((source?.top ?: bounds.bottom) - gap).coerceAtMost(bounds.bottom - gap)
        val openBelow = bounds.bottom - below >= dp(250) || bounds.bottom - below >= above - bounds.top
        val room = if (source == null) bounds.height() else if (openBelow) bounds.bottom - below else above - bounds.top
        val maxHeight = (room - gap).coerceAtMost(dp(520))
        val width = bounds.width()
        if (maxHeight <= 0 || width <= 0) return false

        val panel = object : LinearLayout(theme) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val available = if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) {
                    maxHeight
                } else {
                    MeasureSpec.getSize(heightSpec).coerceAtMost(maxHeight)
                }
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST))
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = shape(palette.base, 20, palette.outline)
            isFocusableInTouchMode = true
        }

        val header = LinearLayout(theme).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(4), dp(4))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(palette.heroStart, palette.surface)).apply { cornerRadius = dp(16).toFloat() }
        }
        val title = TextView(theme).apply {
            textSize = 20f
            setTextColor(palette.ink)
            setTypeface(typeface, Typeface.BOLD)
        }
        val headings = LinearLayout(theme).apply { orientation = LinearLayout.VERTICAL }
        headings.addView(title)
        hoursLabel = TextView(theme).apply {
            textSize = 13f
            setTextColor(palette.muted)
            setPadding(0, 0, dp(6), dp(3))
        }.also { headings.addView(it) }
        refreshHours()
        header.addView(headings, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("×") { dismiss() }.apply {
            minWidth = dp(48)
            contentDescription = "Закрыть журнал ТО"
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        panel.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val content = LinearLayout(theme).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(theme).apply { addView(content); isFillViewport = false }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))

        val journal = JournalScreen(theme, presentDialog = ::openCalendar) {}
        var showReminders = destination == JournalDestination.REMINDERS || destination == JournalDestination.ENGINE_TIMER

        fun renderList() {
            visibleJournal = if (showReminders) journal else null
            title.text = "Журнал ТО"
            content.removeAllViews()
            val tabs = LinearLayout(theme)
            content.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            fun tab(label: String, reminders: Boolean) {
                val selected = showReminders == reminders
                tabs.addView(button(label, selected) {
                    if (!selected) {
                        showReminders = reminders
                        renderList()
                    }
                }.apply { isSelected = selected }, rowItem(first = !reminders))
            }
            tab("Записи", false)
            tab("Напоминания", true)
            if (destination == JournalDestination.ODOMETER && !showReminders) {
                JournalStore.readings(theme).review?.let {
                    content.addView(TextView(theme).apply {
                        text = "Проверьте пробег по приборной панели"
                        textSize = 14f
                        setTextColor(palette.ink)
                        setPadding(dp(10), 0, dp(10), dp(10))
                    })
                }
            }
            if (destination == JournalDestination.ENGINE_TIMER && showReminders && JournalStore.engineTimer(theme).due) {
                content.addView(TextView(theme).apply {
                    text = "Таймер моточасов сработал"
                    textSize = 14f
                    setTextColor(palette.ink)
                    setPadding(dp(10), 0, dp(10), dp(10))
                })
            }

            fun renderForm(reminder: MaintenanceReminder? = null) {
                visibleJournal = null
                title.text = if (showReminders) "Напоминание" else "Новая запись"
                content.removeAllViews()
                val editor = LinearLayout(AppDialogs(theme).context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = shape(palette.surface, 16, palette.outline)
                    setPadding(dp(14), dp(10), dp(14), dp(12))
                }
                content.addView(editor, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                val submit = if (showReminders) journal.reminderForm(editor, reminder) else journal.entryForm(editor)
                val controls = LinearLayout(theme)
                content.addView(controls)
                controls.addView(button("Отмена") { hideKeyboard(panel); renderList() }, rowItem(first = true))
                controls.addView(button("Сохранить", true) {
                    if (submit()) {
                        hideKeyboard(panel)
                        renderList()
                    }
                }, rowItem())
                if (reminder != null) {
                    content.addView(button(if (reminder.completed) "Вернуть в активные" else "Отметить выполненным") {
                        if (JournalStore.putReminder(theme, reminder.copy(completed = !reminder.completed))) {
                            hideKeyboard(panel)
                            renderList()
                        } else {
                            android.widget.Toast.makeText(theme, "Не удалось сохранить изменения",
                                android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }, LinearLayout.LayoutParams(-1, -2).apply {
                        topMargin = theme.resources.getDimensionPixelSize(R.dimen.action_spacing)
                    })
                }
                scroll.scrollTo(0, 0)
            }

            val actions = LinearLayout(theme)
            content.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            actions.addView(button(if (showReminders) "+ Напоминание" else "+ Запись", true) {
                renderForm()
            }, rowItem(first = true))
            actions.addView(button("Полный журнал") {
                dismiss()
                openFullJournal()
            }, rowItem())
            if (showReminders) journal.renderReminders(content) { renderForm(it) }
            else journal.renderEntries(content, onSelect = null)
            scroll.scrollTo(0, 0)
            panel.requestFocus()
        }
        renderList()

        val dialog = Dialog(theme, android.R.style.Theme_Material_Dialog_NoActionBar)
        dialog.setContentView(panel)
        dialog.setCanceledOnTouchOutside(activityWindow)
        dialog.setOnDismissListener {
            if (window === dialog) {
                window = null
                visibleJournal = null
                hoursLabel = null
                calendar?.dismiss()
                calendar = null
                onClose()
            }
        }
        val popupWindow = requireNotNull(dialog.window)
        if (!activityWindow) popupWindow.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        popupWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        if (activityWindow) popupWindow.clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        else popupWindow.addFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        popupWindow.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popupWindow.setWindowAnimations(0)
        @Suppress("DEPRECATION")
        val resizeForKeyboard = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        popupWindow.setSoftInputMode(resizeForKeyboard or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        popupWindow.attributes = popupWindow.attributes.apply {
            if (source == null) {
                gravity = Gravity.CENTER
                x = 0
                y = 0
            } else {
                gravity = Gravity.LEFT or if (openBelow) Gravity.TOP else Gravity.BOTTOM
                x = bounds.left
                y = if (openBelow) below else screen.y - above
            }
        }
        popupWindow.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        window = dialog
        try {
            dialog.show()
            panel.alpha = 0f
            panel.scaleY = 0.92f
            panel.post {
                panel.pivotY = if (openBelow) 0f else panel.height.toFloat()
                panel.animate().alpha(1f).scaleY(1f).setDuration(160L).start()
            }
            return true
        } catch (error: RuntimeException) {
            window = null
            visibleJournal = null
            hoursLabel = null
            DiagnosticLog.record(theme, "journal", "quick_window_failed", error.javaClass.simpleName)
            android.util.Log.w("CityrayJournal", "Could not show quick journal", error)
            if (!activityWindow) openFullJournal()
            return false
        }
    }

    fun refresh() {
        refreshHours()
        visibleJournal?.refresh()
    }

    private fun refreshHours() {
        val label = hoursLabel ?: return
        val time = JournalStore.readings(theme).hoursMs?.let(JournalStore::formatHours) ?: "—"
        val text = "Моточасы · $time"
        if (label.text != text) label.text = text
    }

    fun dismiss(notify: Boolean = true) {
        visibleJournal = null
        hoursLabel = null
        calendar?.dismiss()
        calendar = null
        val closing = window ?: return
        window = null
        closing.dismiss()
        if (notify) onClose()
    }

    private fun shape(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun rowItem(first: Boolean = false) = LinearLayout.LayoutParams(0, -2, 1f).apply {
        if (first) marginEnd = theme.resources.getDimensionPixelSize(R.dimen.action_spacing)
    }

    private fun button(label: String, highlight: Boolean = false, onTap: () -> Unit) = TextView(theme).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (highlight) palette.onAccent else palette.ink)
        minHeight = dp(48)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        background = shape(if (highlight) palette.accent else palette.surfaceAlt, 12, if (highlight) null else palette.outline)
        isFocusable = true
        setOnClickListener { onTap() }
    }

    private fun hideKeyboard(panel: View) {
        theme.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(panel.windowToken, 0)
    }

    private fun openCalendar(dialog: Dialog) {
        calendar?.dismiss()
        if (!activityWindow) dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.setOnDismissListener { if (calendar === dialog) calendar = null }
        calendar = dialog
        try {
            dialog.show()
        } catch (error: WindowManager.BadTokenException) {
            DiagnosticLog.record(theme, "journal", "calendar_window_failed", error.javaClass.simpleName)
            calendar = null
            android.widget.Toast.makeText(theme, "Не удалось открыть календарь", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
