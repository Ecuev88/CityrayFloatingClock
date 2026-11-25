package ru.ecuev.cityrayfloatingclock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        DiagnosticLog.record(context, "boot", action.substringAfterLast('.'))
        if (JournalStore.monitorWanted(context)) JournalMonitor.start(context)
        if (!Prefs.boolean(context, "autoStart", true) ||
            !Prefs.boolean(context, "overlayEnabled", true) ||
            !Settings.canDrawOverlays(context)) return

        RecoveryLog.record(context, if (action == Intent.ACTION_BOOT_COMPLETED) "BOOT_COMPLETED" else "MY_PACKAGE_REPLACED")
        try {
            val service = Intent(context, OverlayService::class.java)
                .setAction(OverlayService.ACTION_SHOW)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service)
            else context.startService(service)
        } catch (ex: Exception) {
            DiagnosticLog.record(context, "boot", "overlay_start_failed", ex.javaClass.simpleName)
            Log.w("CityrayClock", "Boot-triggered start failed", ex)
        }
    }
}
