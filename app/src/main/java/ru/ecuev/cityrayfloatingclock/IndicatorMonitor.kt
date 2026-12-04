package ru.ecuev.cityrayfloatingclock

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.util.Log

@Suppress("DEPRECATION")
internal class IndicatorMonitor(
    private val context: Context,
    private val onChange: (Map<Indicator, SignalState>) -> Unit
) {
    private val bluetooth by lazy { context.getSystemService(BluetoothManager::class.java) }
    private val location by lazy { context.getSystemService(LocationManager::class.java) }
    private var wifiRegistered = false
    private var bluetoothLink = false
    private var bluetoothRegistered = false
    private var gpsListening = false
    private var lastFix: Long? = null
    private var lastGpsAttempt: Long? = null
    private var active = false
    private var gpsBackoff = 30_000L
    private var lastGpsState: SignalState? = null
    private var lastGpsReason = ""
    private fun gpsLog(event: String, detail: String) = DiagnosticLog.record(context,"gps",event,detail)
    private fun freshFix(fix: Location): Long? {
        val t = fix.elapsedRealtimeNanos / 1_000_000L
        return t.takeIf { fix.provider == LocationManager.GPS_PROVIDER && SystemClock.elapsedRealtime()-it in 0..12_000L }
    }

    var states: Map<Indicator, SignalState> = emptyMap()
        private set

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (wifiRegistered) refresh(active)
        }
    }

    private fun setWifiObserver(enabled: Boolean) {
        if (enabled == wifiRegistered) return
        if (enabled) {
            wifiRegistered = readSignal {
                val filter = IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION)
                filter.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
                filter.addAction(WifiManager.SUPPLICANT_STATE_CHANGED_ACTION)
                context.registerReceiver(wifiReceiver, filter)
                true
            } == true
        } else {
            wifiRegistered = false
            readSignal { context.unregisterReceiver(wifiReceiver) }
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED -> {
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_CONNECTION_STATE, -1)) {
                        BluetoothAdapter.STATE_CONNECTED -> bluetoothLink = true
                        BluetoothAdapter.STATE_DISCONNECTED -> bluetoothLink = false
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) != BluetoothAdapter.STATE_ON) {
                        bluetoothLink = false
                    }
                }
            }
            refresh(active)
        }
    }

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(fix: Location) {
            if (!gpsListening) return
            val t = freshFix(fix) ?: return
            lastFix = t
            gpsBackoff = 30_000L
            refresh(active)
        }

        override fun onProviderDisabled(provider: String) {
            lastFix = null
            refresh(active)
        }
    }

    fun refresh(interactive: Boolean, retryGps: Boolean = false) {
        active = interactive
        setWifiObserver(Indicator.WIFI.isEnabled(context))
        setBluetoothObserver(Indicator.BLUETOOTH.isEnabled(context))
        val gpsEnabled = Indicator.GPS.isEnabled(context) &&
            readSignal { location?.isProviderEnabled(LocationManager.GPS_PROVIDER) } == true
        val allowed = canUseGps(context)
        val reason = "interactive=$interactive provider=$gpsEnabled fine=$allowed background="+
            (android.os.Build.VERSION.SDK_INT < 29 || context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)==PackageManager.PERMISSION_GRANTED)
        if(reason!=lastGpsReason){lastGpsReason=reason;gpsLog("conditions",reason)}
        updateGps(interactive && gpsEnabled && allowed, retryGps)
        if (!gpsEnabled) lastFix = null

        val next = buildMap {
            if (Indicator.WIFI.isEnabled(context)) put(Indicator.WIFI, wifiState())
            if (Indicator.BLUETOOTH.isEnabled(context)) put(Indicator.BLUETOOTH, bluetoothState())
            if (Indicator.GPS.isEnabled(context)) {
                val fresh = lastFix?.let { SystemClock.elapsedRealtime() - it in 0..12_000L } == true
                put(Indicator.GPS, when {
                    !gpsEnabled -> SignalState.OFF
                    fresh -> SignalState.CONNECTED
                    else -> SignalState.ON
                })
            }
        }
        val gpsState = next[Indicator.GPS]
        if (gpsState != lastGpsState) {
            lastGpsState = gpsState
            gpsLog("state", "state=$gpsState listening=$gpsListening ageMs="+(lastFix?.let { SystemClock.elapsedRealtime()-it } ?: -1))
        }
        if (next != states) {
            states = next
            onChange(next)
        }
    }

    private fun wifiState(): SignalState = WifiAssociation.read(context)

    private fun bluetoothState(): SignalState {
        val adapter = readSignal { bluetooth?.adapter } ?: return SignalState.OFF
        if (readSignal { adapter.isEnabled } != true) return SignalState.OFF
        val profileConnected = profiles.any { profile ->
            readSignal { adapter.getProfileConnectionState(profile) } == BluetoothProfile.STATE_CONNECTED
        }
        val gattConnected = readSignal { bluetooth?.getConnectedDevices(BluetoothProfile.GATT)?.isNotEmpty() } == true
        return if (bluetoothLink || profileConnected || gattConnected) SignalState.CONNECTED else SignalState.ON
    }

    private fun setBluetoothObserver(enabled: Boolean) {
        if (enabled == bluetoothRegistered) return
        if (enabled) {
            bluetoothRegistered = readSignal {
                val filter = IntentFilter(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                context.registerReceiver(bluetoothReceiver, filter)
                true
            } == true
        } else {
            context.unregisterReceiver(bluetoothReceiver)
            bluetoothRegistered = false
            bluetoothLink = false
        }
    }

    private fun updateGps(enabled: Boolean, retry: Boolean) {
        if (!enabled) {
            if (gpsListening) { readSignal { location?.removeUpdates(gpsListener) };gpsLog("unsubscribe","inactive") }
            gpsListening = false
            lastFix = null
            lastGpsAttempt = null
            gpsBackoff = 30_000L
            return
        }
        val now = SystemClock.elapsedRealtime()
        val previous = lastGpsAttempt
        if(gpsListening) {
            val cached = readSignal { location?.getLastKnownLocation(LocationManager.GPS_PROVIDER) }?.let(::freshFix)
            if(cached != null && cached > (lastFix ?: -1L)) lastFix = cached
            val reference = maxOf(lastFix ?: 0L, previous ?: 0L)
            if(now-reference < gpsBackoff) return
            gpsLog("resubscribe","no fresh fix ageMs="+(now-reference)+" backoffMs=$gpsBackoff")
            readSignal { location?.removeUpdates(gpsListener) }
            gpsListening = false
            gpsBackoff = (gpsBackoff*2).coerceAtMost(120_000L)
        } else if (previous != null && now - previous < 10_000L) return
        lastGpsAttempt = now
        gpsListening = readSignal {
            val manager = location ?: return@readSignal false
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, gpsListener)
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let(::freshFix)?.let { lastFix = it }
            true
        } == true
        gpsLog("subscribe","success=$gpsListening retry=$retry backoffMs=$gpsBackoff")
    }

    fun close() {
        updateGps(false, false)
        setBluetoothObserver(false)
        setWifiObserver(false)
    }

    private inline fun <T> readSignal(block: () -> T): T? = try {
        block()
    } catch (error: SecurityException) {
        Log.d("CityrayIndicators", "Indicator data unavailable", error)
        DiagnosticLog.error(context,"indicator","permission_denied",error)
        null
    } catch (error: IllegalArgumentException) {
        Log.d("CityrayIndicators", "Indicator source unavailable", error)
        null
    } catch (error: IllegalStateException) {
        Log.d("CityrayIndicators", "Indicator source not ready", error)
        null
    }

    companion object {
        // Android 11 Bluetooth profile IDs for the head unit's receiver roles.
        private const val A2DP_SINK = 11
        private const val HEADSET_CLIENT = 16
        private val profiles = intArrayOf(
            BluetoothProfile.HEADSET, BluetoothProfile.A2DP, A2DP_SINK, HEADSET_CLIENT
        )

        fun canUseGps(context: Context) =
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}
