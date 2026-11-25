package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import java.net.URL
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

/** Low duty-cycle, Wi-Fi-only, read-only HTTPS connectivity comparison. No custom DNS/VPN. */
internal class WhitelistMonitor(private val context: Context, private val changed: (Boolean) -> Unit) {
    companion object {
        const val ENABLED = "wifiWhitelistCheck"
        private const val NORMAL_MS = 180_000L
        private const val CONFIRM_MS = 30_000L
        private val LOCAL = listOf("https://yandex.ru/favicon.ico", "https://vk.com/favicon.ico")
        private val EXTERNAL = listOf("https://www.google.com/generate_204", "https://cp.cloudflare.com/generate_204")
    }
    private val main = Handler(Looper.getMainLooper())
    private val manager by lazy { context.getSystemService(ConnectivityManager::class.java) }
    private val evidence = WhitelistEvidence()
    private var network: Network? = null
    private var executor: ExecutorService? = null
    private var job: Round? = null
    private val next = Runnable { startRound() }
    var suspected = false
        private set

    /** Called on the existing overlay tick; no network queries when disabled. */
    fun update(enabled: Boolean) {
        if (!enabled) { if (network != null || executor != null || suspected) stop(); return }
        val current = selectedNetwork()
        if (current == network) return
        stop()
        if (current != null) {
            network = current
            executor = Executors.newSingleThreadExecutor { task -> Thread(task, "Cityray network check").apply { isDaemon = true } }
            main.post(next)
        }
    }
    private fun selectedNetwork(): Network? = runCatching {
            val cm = manager ?: return@runCatching null
            // A non-validated Wi-Fi network can exist without a default route on Android.
            // Do not probe through another route when mobile data or a VPN is the default.
            val n = cm.activeNetwork ?: cm.allNetworks.filter { candidate ->
                cm.getNetworkCapabilities(candidate)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }.singleOrNull() ?: return@runCatching null
            val caps = cm.getNetworkCapabilities(n) ?: return@runCatching null
            n.takeIf { caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) }
        }.getOrNull()
    private fun publish(value: Boolean) {
        if (suspected != value) { suspected = value; changed(value) }
    }
    fun stop() {
        main.removeCallbacks(next)
        job?.cancel()
        job = null
        network = null
        executor?.shutdownNow()
        executor = null
        evidence.reset()
        publish(false)
    }
    private fun startRound() {
        val current = network ?: return
        val pool = executor ?: return
        val round = Round(current)
        job = round
        pool.execute {
            val local = LOCAL.map { round.probe(it, false) }
            val external = EXTERNAL.map { round.probe(it, true) }
            main.post {
                if (job !== round || round.cancelled || network != current) return@post
                job = null
                // Do not publish evidence collected on a route that has changed
                // since the check began, even if the next overlay tick is pending.
                if (selectedNetwork() != current) { update(true); return@post }
                val matches = local.all { it == WhitelistEvidence.Probe.EXPECTED } &&
                    external.all { it == WhitelistEvidence.Probe.UNREACHABLE }
                val status = evidence.record(local, external)
                publish(status)
                main.postDelayed(next, if (matches && !status) CONFIRM_MS else NORMAL_MS)
            }
        }
    }
    private class Round(private val network: Network) {
        @Volatile var cancelled = false
            private set
        fun cancel() {
            cancelled = true
            // The worker observes cancellation between requests. Bound socket timeouts limit the
            // current request; do not perform any potentially blocking network I/O on the UI thread.
        }
        fun probe(address: String, external: Boolean): WhitelistEvidence.Probe {
            if (cancelled || Thread.currentThread().isInterrupted) return WhitelistEvidence.Probe.UNEXPECTED
            var http: HttpsURLConnection? = null
            return try {
                http = network.openConnection(URL(address)) as HttpsURLConnection
                if (cancelled) return WhitelistEvidence.Probe.UNEXPECTED
                http.connectTimeout = 3500
                http.readTimeout = 3500
                http.instanceFollowRedirects = false
                http.useCaches = false
                http.requestMethod = "GET"
                val code = http.responseCode
                WhitelistEvidence.classifyHttp(external, code, http.contentType)
            } catch (_: SSLException) {
                WhitelistEvidence.Probe.UNEXPECTED
            } catch (_: IOException) {
                WhitelistEvidence.Probe.UNREACHABLE
            } catch (_: RuntimeException) {
                WhitelistEvidence.Probe.UNEXPECTED
            } finally {
                http?.disconnect()
            }
        }
    }
}
