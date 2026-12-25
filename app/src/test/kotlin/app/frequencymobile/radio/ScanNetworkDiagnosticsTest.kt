package app.frequencymobile.radio

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class ScanNetworkDiagnosticsTest {
    @Test fun endpointLabelsNeverExposeHostQueryOrVideoId() {
        assertEquals("search", endpoint("https://www.youtube.com/youtubei/v1/search?key=private".toHttpUrl()))
        assertEquals("player", endpoint("https://youtubei.googleapis.com/youtubei/v1/player".toHttpUrl()))
        assertEquals("audio", endpoint("https://private.googlevideo.com/videoplayback?sig=secret".toHttpUrl()))
        assertEquals("other", endpoint("https://youtube.com.attacker.example/watch".toHttpUrl()))
    }
    @Test fun classifyWrappedFailures() {
        assertEquals("DNS", networkError(IOException("secret", UnknownHostException("private"))))
        assertEquals("timeout", networkError(IOException(SocketTimeoutException())))
        assertEquals("TLS", networkError(SSLException("private")))
        assertEquals("I/O", networkError(IOException("unknown")))
    }
    @Test fun traceCollectsCountsAndBoundsRecentFailures() {
        val trace = ScanNetworkDiagnostics()
        assertTrue(trace.report().contains("no YouTube requests"))
        repeat(165) { trace.count("HTTP player 200") }
        repeat(8) { trace.failure("Connect v6 timeout $it") }
        val report = trace.report()
        assertTrue(report.contains("HTTP player 200 ×165"))
        val recent = report.substringAfter("Recent errors: ")
        assertFalse(recent.contains("timeout 0"))
        assertTrue(recent.contains("timeout 7"))
        repeat(500) { trace.failure("HTTP audio $it") }
        assertTrue(trace.report().length < 2200)
    }
    @Test fun listenerReportsDnsAndHttpWithoutSensitiveData() {
        val trace = ScanNetworkDiagnostics()
        val listener = trace.listener()
        val request = okhttp3.Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?key=secret").build()
        val call = okhttp3.OkHttpClient().newCall(request)
        listener.dnsStart(call, "private.example")
        listener.dnsEnd(call, "private.example",
            listOf(java.net.InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4))))
        listener.callFailed(call, UnknownHostException("private.example"))
        listener.responseHeadersEnd(call, okhttp3.Response.Builder().request(request)
            .protocol(okhttp3.Protocol.HTTP_2).code(400).message("private").build())
        val report = trace.report()
        assertTrue(report.contains("DNS search v4"))
        assertTrue(report.contains("DNS search DNS"))
        assertTrue(report.contains("HTTP search 400"))
        assertFalse(report.contains("private"))
        assertFalse(report.contains("secret"))
        assertFalse(report.contains("1.2.3.4"))
    }

}
