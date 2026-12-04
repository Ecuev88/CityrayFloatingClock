package ru.ecuev.cityrayfloatingclock

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.net.URL
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

internal enum class WhitelistMode(val label: String) {
    NORMAL("Обычный"), SENSITIVE("Чувствительный");
    companion object {
        const val KEY = "wifiWhitelistMode"
        fun read(context: Context) = entries.firstOrNull {
            it.name == Prefs.string(context, KEY, NORMAL.name)
        } ?: NORMAL
    }
}

internal object WhitelistCheck {
    private val lock = ReentrantLock()
    // Only use the application's ordinary route: never bind sockets to an
    // alternative network to bypass a VPN, nor use Android's validation as a gate.
    internal data class Route(val network: Network?, val cellular: Boolean, val validated: Boolean,
        val captive: Boolean, val internet: Boolean, val kind: String, val fallbackKey: String = "") {
        fun same(other: Route?) = other != null && network == other.network &&
            fallbackKey == other.fallbackKey && cellular == other.cellular
        fun describe() = kind + " (обычный маршрут приложения)" +
            " INTERNET=" + internet + " VALIDATED=" + validated + " CAPTIVE_PORTAL=" + captive
    }
    internal data class Selection(val route: Route?, val reason: String, val inventory: String = "")
    private fun transport(c: NetworkCapabilities?): String {
        if (c == null) return "Тип не сообщён Android"
        val types = mutableListOf<String>()
        if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) types.add("VPN")
        if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) types.add("Wi-Fi")
        if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) types.add("Мобильная сеть")
        if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) types.add("Ethernet")
        if (c.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) types.add("Bluetooth")
        return types.joinToString("+").ifEmpty { "Другой транспорт" }
    }
    internal fun select(context: Context, detailed: Boolean = true): Selection {
        val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
        if (cm == null) return Selection(Route(null,false,false,false,false,"Неизвестный тип"),
            "Системная служба сети недоступна; проверяем стандартный маршрут")
        val active = runCatching { cm.activeNetwork }.getOrNull()
        val bound = runCatching { cm.boundNetworkForProcess }.getOrNull()
        val selected = bound ?: active
        // Inventory only for reports, or when Android exposes no default network.
        val networks = if (detailed || selected == null)
            runCatching { cm.allNetworks.toList() }.getOrDefault(emptyList()) else emptyList()
        val caps = selected?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
        val fallbackCaps = if (selected == null && networks.size == 1)
            runCatching { cm.getNetworkCapabilities(networks.first()) }.getOrNull() else null
        val visualCaps = caps ?: fallbackCaps
        val vpn = visualCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val cellular = !vpn && visualCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
            visualCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true
        val route = Route(selected,cellular,
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true,
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            transport(visualCaps),
            if (selected == null) networks.map { it.toString() }.sorted().joinToString(",") else "")
        val reason = when {
            bound != null -> "Маршрут, назначенный процессу Android"
            active != null -> "Активный маршрут Android; системные признаки не блокируют проверку"
            else -> "Android не указал активную сеть; пробуем стандартное сетевое подключение приложения"
        }
        val inventory = if (!detailed) "" else buildString {
            appendLine("Активная сеть: " + (active?.toString() ?: "не указана"))
            appendLine("Сеть процесса: " + (bound?.toString() ?: "не назначена"))
            val list = (networks + listOfNotNull(active,bound)).distinct()
            appendLine("Обнаружено сетей: " + list.size)
            for (n in list) {
                val c = runCatching { cm.getNetworkCapabilities(n) }.getOrNull()
                val link = runCatching { cm.getLinkProperties(n) }.getOrNull()
                val tag = when (n) { selected -> " [маршрут приложения]"; else -> "" }
                appendLine("Сеть " + n + tag + ": " + transport(c) +
                    "; интерфейс=" + (link?.interfaceName ?: "?"))
                appendLine("  INTERNET=" + (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: "?") +
                    " VALIDATED=" + (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: "?") +
                    " CAPTIVE_PORTAL=" + (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) ?: "?") +
                    " NOT_VPN=" + (c?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ?: "?") +
                    " defaultRoute=" + (link?.routes?.any { it.isDefaultRoute } ?: "?") +
                    " DNS=" + (link?.dnsServers?.size ?: 0))
            }
            appendLine("VPN и системные маршруты не изменяются. Адреса IP/DNS и SSID не сохраняются.")
        }.trimEnd()
        return Selection(route, reason, inventory)
    }

    private enum class Kind { LOCAL, NO_CONTENT, MICROSOFT, APPLE }
    private data class Endpoint(val name: String, val url: String, val kind: Kind, val domain: String = "")
    private val quickGoogle = Endpoint("Google (204)", "http://connectivitycheck.gstatic.com/generate_204", Kind.NO_CONTENT)
    private val quickYandex = Endpoint("Яндекс (204)", "http://api.browser.yandex.ru/generate_204", Kind.NO_CONTENT)
    private val local = listOf(
        quickYandex,
        Endpoint("VK", "https://vk.com/", Kind.LOCAL, "vk.com"),
        Endpoint("Mail.ru", "https://mail.ru/", Kind.LOCAL, "mail.ru"),
        Endpoint("Ozon", "https://www.ozon.ru/", Kind.LOCAL, "ozon.ru")
    )
    private val external = listOf(
        quickGoogle,
        Endpoint("Cloudflare", "https://cp.cloudflare.com/generate_204", Kind.NO_CONTENT),
        Endpoint("Microsoft", "https://www.msftconnecttest.com/connecttest.txt", Kind.MICROSOFT),
        Endpoint("Apple", "https://captive.apple.com/hotspot-detect.html", Kind.APPLE)
    )
    internal data class Result(val label: String, val url: String, val probe: WhitelistEvidence.Probe, val detail: String, val ms: Long) {
        fun line() = label + " " + url + " | " + probe.name + " | " + detail + " | " + ms + " ms"
    }
    internal data class Report(val route: Route?, val reason: String, val results: List<Result>, val raw: WhitelistEvidence.Status, val inventory: String = "", val mode: WhitelistMode = WhitelistMode.SENSITIVE, val elapsedMs: Long = 0) {
        fun text(stable: WhitelistEvidence.Status? = null): String = buildString {
            appendLine("Cityray Floating Clock — диагностика сети")
            appendLine(java.util.Date().toString())
            appendLine("Маршрут: " + (route?.describe() ?: "не выбран") + "; " + reason)
            if (inventory.isNotBlank()) { appendLine(); appendLine(inventory) }
            appendLine()
            appendLine("Режим: " + mode.label)
            appendLine("Проверок адресов: " + results.size + "; длительность: " + elapsedMs + " мс")
            results.forEach { appendLine(it.line()) }
            appendLine()
            appendLine("Результат цикла: " + raw.label)
            if (stable != null) appendLine("Состояние индикатора: " + stable.label)
            else appendLine(if (mode == WhitelistMode.SENSITIVE) "Ручная проверка — один цикл; автоматическое подтверждение требует повторения." else "Ручная проверка — один цикл.")
            appendLine("HTTP разрешён только для двух контрольных доменов. Ответ HTTP может быть подменён сетью.")
            appendLine("Не является доказательством политики оператора. TLS-проверка не отключается.")
        }
    }

    internal class Round(private val context: Context, private val selection: Selection) {
        @Volatile var cancelled = false
            private set
        fun cancel() { cancelled = true }
        private fun interrupted() = cancelled || Thread.currentThread().isInterrupted
        private var associationLost = false
        private fun canProbe(): Boolean {
            if (interrupted() || associationLost) return false
            if (WifiAssociation.read(context) != SignalState.CONNECTED) associationLost = true
            return !associationLost
        }
        fun run(mode: WhitelistMode, full: Boolean = false): Report {
            val started = SystemClock.elapsedRealtime()
            if (!canProbe()) return Report(selection.route, "Проверка не выполняется: Wi-Fi выключен или нет подключения к точке доступа", emptyList(),
                WhitelistEvidence.Status.UNKNOWN, selection.inventory, mode)
            val route = selection.route ?: return Report(null, selection.reason, emptyList(), WhitelistEvidence.Status.UNKNOWN, selection.inventory)
            val results = mutableListOf<Result>()
            val l = mutableListOf<WhitelistEvidence.Probe>()
            val e = mutableListOf<WhitelistEvidence.Probe>()
            fun check(endpoint: Endpoint, list: MutableList<WhitelistEvidence.Probe>) {
                if (!canProbe()) return
                val result = probe(endpoint)
                list.add(result.probe)
                results.add(result)
            }
            try {
                lock.lockInterruptibly()
                try {
                    if (mode == WhitelistMode.NORMAL) {
                        check(quickGoogle,e)
                        if (e.firstOrNull() != WhitelistEvidence.Probe.EXPECTED) check(quickYandex,l)
                    } else {
                        check(quickGoogle,e)
                        check(quickYandex,l)
                        local.drop(1).take(1).forEach { check(it,l) }
                        external.drop(1).take(1).forEach { check(it,e) }
                        if (full || l.any { it != WhitelistEvidence.Probe.EXPECTED } ||
                            e.any { it != WhitelistEvidence.Probe.EXPECTED }) {
                            local.drop(2).forEach { check(it,l) }
                            external.drop(2).forEach { check(it,e) }
                        }
                    }
                } finally { lock.unlock() }
            } catch (_: InterruptedException) { cancel(); Thread.currentThread().interrupt() }
            val now = select(context, false).route
            val raw = if (!canProbe() || !route.same(now)) WhitelistEvidence.Status.UNKNOWN
                else if (mode == WhitelistMode.NORMAL) WhitelistEvidence.classifyQuick(e.firstOrNull(), l.firstOrNull())
                else WhitelistEvidence.classify(l,e, now?.captive == true)
            val reason = selection.reason + when {
                associationLost -> "; Wi-Fi отключён во время проверки; результат не принят"
                !route.same(now) -> "; маршрут изменился во время проверки"
                else -> ""
            }
            return Report(route, reason, results, raw, selection.inventory, mode, SystemClock.elapsedRealtime() - started)
        }

        private fun probe(ep: Endpoint): Result {
            val start = SystemClock.elapsedRealtime()
            var http: java.net.HttpURLConnection? = null
            var address = URL(ep.url)
            var redirects = 0
            fun result(p: WhitelistEvidence.Probe, detail: String) =
                Result(ep.name, ep.url, p, detail, SystemClock.elapsedRealtime() - start)
            val ok = WhitelistEvidence.Probe.EXPECTED
            val blocked = WhitelistEvidence.Probe.UNREACHABLE
            val unknown = WhitelistEvidence.Probe.UNEXPECTED
            return try {
                while (true) {
                    if (!canProbe()) return result(unknown, "cancelled or Wi-Fi disconnected")
                    http = address.openConnection() as java.net.HttpURLConnection
                    val timeout = if (address.protocol == "http") 2000 else 3500
                    http.connectTimeout = timeout
                    http.readTimeout = timeout
                    http.instanceFollowRedirects = false
                    http.useCaches = false
                    http.requestMethod = "GET"
                    http.setRequestProperty("User-Agent", "CityrayClock/1.2.4")
                    val code = http.responseCode
                    val mime = http.contentType.orEmpty().substringBefore(';').trim().lowercase(java.util.Locale.ROOT)
                    if (code in listOf(301,302,303,307,308) && ep.kind == Kind.LOCAL && redirects < 2) {
                        val location = http.getHeaderField("Location") ?: return result(unknown, "HTTP " + code + " no Location")
                        val next = URL(address,location)
                        val host = next.host.lowercase(java.util.Locale.ROOT)
                        if (next.protocol != "https" || !(host == ep.domain || host.endsWith("." + ep.domain)))
                            return result(unknown, "HTTP " + code + " redirect outside control domain")
                        http.disconnect(); http = null
                        redirects++; address = next
                        continue
                    }
                    val detail = "HTTP " + code + " " + mime + " redirects=" + redirects
                    if (code == 451) return result(blocked, detail)
                    if (ep.kind == Kind.NO_CONTENT) return result(if (code == 204) ok else unknown, detail)
                    if (ep.kind == Kind.LOCAL) {
                        val expectedMime = mime.startsWith("image/") || mime == "text/html" ||
                            mime == "application/xhtml+xml" || mime == "application/octet-stream"
                        return result(if (code in 200..299 && expectedMime) ok else unknown, detail)
                    }
                    if (code != 200) return result(unknown, detail)
                    val buffer = ByteArray(1024)
                    val body = http.inputStream.use { input ->
                        val n = input.read(buffer)
                        if (n > 0) String(buffer, 0, n, Charsets.UTF_8).trim() else ""
                    }
                    val expected = when (ep.kind) {
                        Kind.MICROSOFT -> body == "Microsoft Connect Test"
                        Kind.APPLE -> body.contains("<TITLE>Success</TITLE>", ignoreCase = true) &&
                            body.contains("<BODY>Success</BODY>", ignoreCase = true)
                        else -> false
                    }
                    return result(if (expected) ok else unknown, detail + if (expected) " expected body" else " unexpected body")
                }
                @Suppress("UNREACHABLE_CODE")
                result(unknown, "unexpected loop exit")
            } catch (ex: SSLException) {
                // A local certificate/clock problem must not masquerade as blocked traffic.
                var cause: Throwable? = ex
                var certificate = ex is SSLPeerUnverifiedException
                repeat(6) { if (cause is CertificateException) certificate = true; cause = cause?.cause }
                result(if (certificate) unknown else blocked, "TLS " + ex.javaClass.simpleName + if (certificate) " certificate/hostname" else "")
            } catch (ex: SocketTimeoutException) {
                result(blocked, "TIMEOUT")
            } catch (ex: IOException) {
                result(blocked, ex.javaClass.simpleName)
            } catch (ex: RuntimeException) {
                result(unknown, ex.javaClass.simpleName)
            } finally { http?.disconnect() }
        }
    }

    @Volatile var latestAutomatic: String? = null
}

internal class WhitelistMonitor(private val context: Context,
    private val changed: (WhitelistEvidence.Status?, Boolean) -> Unit) {
    companion object { const val ENABLED = "wifiWhitelistCheck" }
    private val main = Handler(Looper.getMainLooper())
    private val evidence = WhitelistEvidence()
    private var route: WhitelistCheck.Route? = null
    private var executor: ExecutorService? = null
    private var job: WhitelistCheck.Round? = null
    private var skip: String? = null
    private var mode = WhitelistMode.NORMAL
    private var offlineSince: Long? = null
    private val next = Runnable { startRound() }
    var status: WhitelistEvidence.Status? = null
        private set
    val cellular get() = route?.cellular == true

    fun update(enabled: Boolean) {
        if (!enabled || WifiAssociation.read(context) != SignalState.CONNECTED) { if (route != null || executor != null || skip != null) stop(); return }
        val selection = WhitelistCheck.select(context, false)
        val current = selection.route
        val configured = WhitelistMode.read(context)
        if (current != null && current.same(route) && mode == configured) return
        if (current == null && route == null && skip == selection.reason) return
        stop()
        if (current == null) {
            skip = selection.reason
            WhitelistCheck.latestAutomatic = WhitelistCheck.Report(null, selection.reason, emptyList(),
                WhitelistEvidence.Status.UNKNOWN).text()
            if (DiagnosticLog.enabled(context)) {
                val app = context.applicationContext
                Thread({ DiagnosticLog.record(app,"whitelist","skipped",selection.reason) },"Cityray-network-log").start()
            }
            return
        }
        route = current
        mode = configured
        WhitelistCheck.latestAutomatic = null
        executor = Executors.newSingleThreadExecutor { task -> Thread(task,"Cityray network check").apply { isDaemon = true } }
        publish(WhitelistEvidence.Status.UNKNOWN)
        main.post(next)
    }
    private fun publish(value: WhitelistEvidence.Status?) {
        status = value
        changed(value, cellular)
    }
    fun stop() {
        main.removeCallbacks(next)
        job?.cancel()
        job = null
        route = null
        skip = null
        executor?.shutdownNow()
        executor = null
        evidence.reset()
        offlineSince = null
        WhitelistCheck.latestAutomatic = null
        if (status != null) publish(null)
    }
    private fun startRound() {
        if (WifiAssociation.read(context) != SignalState.CONNECTED) { stop(); return }
        val current = route ?: return
        val pool = executor ?: return
        val selected = WhitelistCheck.select(context)
        if (!current.same(selected.route)) { update(true); return }
        val round = WhitelistCheck.Round(context.applicationContext, selected)
        job = round
        val selectedMode = mode
        pool.execute {
            val report = round.run(selectedMode)
            main.post {
                if (job !== round || round.cancelled || !current.same(route)) return@post
                job = null
                if (WifiAssociation.read(context) != SignalState.CONNECTED) { stop(); return@post }
                if (!current.same(WhitelistCheck.select(context, false).route)) { update(true); return@post }
                val stable = if (selectedMode == WhitelistMode.NORMAL) report.raw else evidence.record(report.raw)
                val now = SystemClock.elapsedRealtime()
                if (report.raw == WhitelistEvidence.Status.OFFLINE) {
                    if (offlineSince == null) offlineSince = now
                } else offlineSince = null
                val offlineMs = offlineSince?.let { now - it } ?: 0L
                val reportText = report.text(stable)
                WhitelistCheck.latestAutomatic = reportText
                // Save diagnostic lines on the worker, not the overlay/UI thread.
                if (DiagnosticLog.enabled(context)) pool.execute {
                    DiagnosticLog.record(context,"whitelist","cycle",
                        selectedMode.name + " " + report.reason + " " + current.describe() + " raw=" + report.raw.name +
                        " stable=" + stable.name + " | " + report.results.joinToString(" | ") { it.line() })
                }
                if (stable != status) publish(stable)
                val delay = when {
                    report.raw == WhitelistEvidence.Status.FILTERED && stable != report.raw -> 10_000L
                    report.raw == WhitelistEvidence.Status.OFFLINE -> WhitelistEvidence.offlineDelay(offlineMs)
                    report.raw == WhitelistEvidence.Status.UNKNOWN -> 15_000L
                    stable == WhitelistEvidence.Status.FILTERED -> 30_000L
                    else -> 60_000L
                }
                main.postDelayed(next,delay)
            }
        }
    }
}
