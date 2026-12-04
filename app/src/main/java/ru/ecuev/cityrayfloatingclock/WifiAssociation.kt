package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager

/** Physical Wi-Fi association only. Internet reachability and default routes are irrelevant. */
@Suppress("DEPRECATION")
internal object WifiAssociation {
    fun resolve(enabled: Boolean, supplicantCompleted: Boolean?, frameworkConnected: Boolean?): SignalState =
        when {
            !enabled -> SignalState.OFF
            supplicantCompleted == true -> SignalState.CONNECTED
            supplicantCompleted == false -> SignalState.ON
            frameworkConnected == true -> SignalState.CONNECTED
            else -> SignalState.ON
        }

    fun read(context: Context): SignalState {
        val wifi = runCatching { context.applicationContext.getSystemService(WifiManager::class.java) }.getOrNull()
        val enabled = runCatching { wifi?.isWifiEnabled }.getOrNull() == true
        if (!enabled) return SignalState.OFF
        val supplicant = runCatching { wifi?.connectionInfo?.supplicantState }.getOrNull()
        // INVALID/UNINITIALIZED may indicate that the vendor does not expose supplicant state.
        val completed = when (supplicant) {
            null, SupplicantState.INVALID, SupplicantState.UNINITIALIZED -> null
            else -> supplicant == SupplicantState.COMPLETED
        }
        val framework = if (completed == null) runCatching {
            context.getSystemService(ConnectivityManager::class.java)
                ?.getNetworkInfo(ConnectivityManager.TYPE_WIFI)?.isConnected
        }.getOrNull() else null
        return resolve(enabled, completed, framework)
    }
}
