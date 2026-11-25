package ru.ecuev.cityrayfloatingclock

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RecoveryLog {
    fun record(context: Context, trigger: String) {
        val time = SimpleDateFormat("dd.MM HH:mm:ss", Locale("ru", "RU")).format(Date())
        Prefs.putString(context, "lastRecoveryEvent", "$time • $trigger")
        DiagnosticLog.record(context, "recovery", trigger)
    }
}
