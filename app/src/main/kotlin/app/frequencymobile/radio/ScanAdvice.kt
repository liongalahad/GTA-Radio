package app.frequencymobile.radio

internal data class ScanAdviceContext<N : Any>(
    val network: N, val vpn: Boolean, val wifi: Boolean, val privateDns: Boolean
)

internal enum class ScanAdvice(val message: String) {
    VPN("Try switching off custom DNS in your VPN settings, or briefly disconnect the VPN and let the scan retry."),
    PRIVATE_DNS("Try switching Private DNS to Automatic temporarily, then let the scan retry."),
    WIFI("Try another Wi-Fi network or mobile data, then let the scan retry."),
    RATE_LIMIT("YouTube is limiting requests. Scanning will retry automatically while the app is in use.")
}

internal fun scanFailureAdvice(reason: String, vpn: Boolean, wifi: Boolean, privateDns: Boolean): ScanAdvice? {
    val detail = reason.lowercase(java.util.Locale.ROOT)
    if ("http 429" in detail) return ScanAdvice.RATE_LIMIT
    val dns = "dns lookup failed" in detail || "unknownhostexception" in detail
    val timeout = "timed out" in detail || "timeout" in detail
    if (vpn && (dns || timeout || "sabr" in detail || "http 400" in detail)) return ScanAdvice.VPN
    if (privateDns && dns) return ScanAdvice.PRIVATE_DNS
    if (wifi && timeout) return ScanAdvice.WIFI
    return null
}

/** Count station checks, not HTTP requests. Never carry a streak between networks. */
internal class ScanAdviceTracker<N : Any> {
    private var context: ScanAdviceContext<N>? = null
    private var kind: ScanAdvice? = null
    private var count = 0

    @Synchronized fun observe(current: ScanAdviceContext<N>?, reason: String?) {
        if (current != context) {
            context = current
            kind = null
            count = 0
        }
        val next = if (reason == null || current == null) null
            else scanFailureAdvice(reason, current.vpn, current.wifi, current.privateDns)
        count = when {
            next == null -> 0
            next == kind -> (count + 1).coerceAtMost(3)
            else -> 1
        }
        kind = next
    }

    @Synchronized fun hint(current: ScanAdviceContext<N>?): ScanAdvice? =
        if (current != null && current == context && (count >= 3 || kind == ScanAdvice.RATE_LIMIT)) kind else null
}
