package app.frequencymobile.radio

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.Protocol
import okhttp3.Response

/** Bounded passive observations. No URL, address, DNS name, headers or exception messages retained. */
internal class ScanNetworkDiagnostics {
    private val counts = linkedMapOf<String, Long>()
    private val recent = ArrayDeque<String>()
    @Synchronized fun count(label: String) {
        val key = if (label in counts || counts.size < 48) label else "Other events"
        counts[key] = (counts[key] ?: 0) + 1
    }

    @Synchronized fun failure(label: String) {
        count(label)
        if (recent.size == 6) recent.removeFirst()
        recent.addLast(label.take(96))
    }

    @Synchronized fun report(): String = buildString {
        if (counts.isEmpty()) {
            appendLine("Network trace: no YouTube requests observed yet")
            return@buildString
        }
        appendLine("Network trace (app session, incl. playback):")
        val groups = listOf("DNS", "Connect", "HTTP", "Call", "IPv4", "Check")
        for (group in groups) {
            val entries = counts.entries.filter { it.key.startsWith("$group ") }
                .sortedByDescending { it.value }
            if (entries.isNotEmpty()) {
                appendLine(entries.take(5).joinToString(" · ") { "${it.key} ×${it.value}" }.take(250))
            }
        }
        if (recent.isNotEmpty()) appendLine("Recent errors: " + recent.joinToString(" | ").take(460))
    }.trimEnd()

    fun listener(label: TrafficLabel? = null): EventListener = TraceListener(this, label)

    private class TraceListener(private val trace: ScanNetworkDiagnostics, private val label: TrafficLabel?) : EventListener() {
        private var status = 0
        override fun responseBodyEnd(call: Call, byteCount: Long) {
            label?.let { DataUsage.totals.received(it, byteCount, status >= 400) }
        }
        private fun family(address: InetAddress?) = when (address) {
            is Inet4Address -> "v4"
            is Inet6Address -> "v6"
            else -> "?"
        }

        override fun dnsStart(call: Call, domainName: String) {
            trace.count("DNS ${endpoint(call.request().url)} lookup")
        }

        override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
            val v4 = inetAddressList.any { it is Inet4Address }
            val v6 = inetAddressList.any { it is Inet6Address }
            trace.count("DNS ${endpoint(call.request().url)} ${if (v4 && v6) "v4+v6" else if (v4) "v4" else if (v6) "v6" else "empty"}")
        }

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            trace.count("Connect ${family(inetSocketAddress.address)} attempt")
        }

        override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
            trace.count("Connect ${family(inetSocketAddress.address)} OK")
        }

        override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?, ioe: IOException) {
            trace.failure("Connect ${family(inetSocketAddress.address)} ${networkError(ioe)}")
        }

        override fun responseHeadersEnd(call: Call, response: Response) {
            status = response.code
            if (status >= 400 && label != null) DataUsage.totals.failed()
            val label = "HTTP ${endpoint(response.request.url)} ${response.code}"
            if (response.code >= 400) trace.failure(label) else trace.count(label)
        }

        override fun callFailed(call: Call, ioe: IOException) {
            val error = networkError(ioe)
            if (!call.isCanceled() && label != null) DataUsage.totals.failed()
            if (call.isCanceled() && error == "I/O") return
            val prefix = if (error == "DNS") "DNS" else "Call"
            trace.failure("$prefix ${endpoint(call.request().url)} $error")
        }
    }
}

internal fun endpoint(url: HttpUrl): String {
    val host = url.host
    val path = url.encodedPath
    return when {
        host == "googlevideo.com" || host.endsWith(".googlevideo.com") -> "audio"
        host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtubei.googleapis.com" -> when {
            path.startsWith("/youtubei/") && path.endsWith("/search") -> "search"
            path.startsWith("/youtubei/") && path.endsWith("/player") -> "player"
            path.startsWith("/s/player/") -> "script"
            path == "/watch" -> "watch"
            else -> "YouTube"
        }
        else -> "other"
    }
}

internal fun networkError(error: Throwable): String {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    return when {
        causes.any { it is UnknownHostException } -> "DNS"
        networkTimeout(error) -> "timeout"
        causes.any { it is SSLException } -> "TLS"
        causes.any { it is java.net.ConnectException } -> "connection"
        else -> "I/O"
    }
}

internal fun networkSnapshot(manager: ConnectivityManager?): String {
    if (manager == null) return "Network: unavailable"
    val network = manager.activeNetwork ?: return "Network: offline"
    val caps = manager.getNetworkCapabilities(network)
    val links = manager.getLinkProperties(network)
    val transports = listOf(NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi",
        NetworkCapabilities.TRANSPORT_CELLULAR to "cellular", NetworkCapabilities.TRANSPORT_VPN to "VPN",
        NetworkCapabilities.TRANSPORT_ETHERNET to "Ethernet", NetworkCapabilities.TRANSPORT_BLUETOOTH to "Bluetooth")
        .filter { caps?.hasTransport(it.first) == true }.joinToString("+") { it.second }.ifEmpty { "unknown" }
    val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    val internet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val v4 = links?.routes?.any { it.isDefaultRoute && it.destination.address is Inet4Address }
    val v6 = links?.routes?.any { it.isDefaultRoute && it.destination.address is Inet6Address }
    val dns = links?.dnsServers
    val privateDns = if (Build.VERSION.SDK_INT >= 28 && links != null) {
        if (links.isPrivateDnsActive) (if (links.privateDnsServerName != null) "active (provider)" else "active (automatic)")
        else if (links.privateDnsServerName != null) "configured, inactive" else "inactive"
    } else "unknown"
    return "Network: $transports · validated $validated · internet $internet\n" +
        "Default routes: IPv4 $v4 · IPv6 $v6 · proxy ${manager.defaultProxy != null}\n" +
        "DNS servers: IPv4 ${dns?.count { it is Inet4Address } ?: "?"} · IPv6 ${dns?.count { it is Inet6Address } ?: "?"} · Private DNS $privateDns"
}
