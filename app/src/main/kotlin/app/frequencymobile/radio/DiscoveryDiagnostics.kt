package app.frequencymobile.radio

import androidx.media3.datasource.HttpDataSource
import com.metrolist.innertubex.InnerTubeHttpException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException

// Only emit known descriptions and exception types. Exception messages can contain
// signed audio URLs, request headers or parts of the response body.
@androidx.media3.common.util.UnstableApi
internal fun failureDetail(stage: String, error: Exception): String {
    if (error is CancellationException) throw error
    if (error is TemporaryStationCheck) return error.detail
    val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
    val detail = causes.firstNotNullOfOrNull {
        when (it) {
            is InnerTubeHttpException -> "HTTP ${it.status.value}"
            is HttpDataSource.InvalidResponseCodeException -> "HTTP ${it.responseCode}"
            is UnknownHostException -> "DNS lookup failed"
            is SocketTimeoutException -> "Timed out"
            is ConnectException -> "Connection failed"
            is SSLException -> "TLS failure"
            else -> null
        }
    }
    val types = causes.map { it.javaClass.simpleName.take(64) }.distinct().joinToString(" / ")
    return "$stage · " + if (detail == null) types else "$detail ($types)"
}

internal fun compactDiagnostics(header: String, failures: List<Pair<String, String>>): String {
    val report = buildString {
        append(header)
        for ((reason, stations) in failures.groupBy({ it.second }, { it.first })
            .entries.sortedByDescending { it.value.size }) {
            appendLine("${stations.size} × $reason · e.g. ${stations.first()}")
        }
    }
    if (report.length <= 4000) return report
    return report.take(3998).trimEnd { it.isHighSurrogate() } + "\n…"
}
