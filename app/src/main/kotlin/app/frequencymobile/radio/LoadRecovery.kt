package app.frequencymobile.radio

import androidx.media3.datasource.HttpDataSource
import com.metrolist.innertubex.InnerTubeHttpException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException

// Metadata on the original IOException preserves Media3's HTTP and range handling.
// Retain no signed URL, request headers or raw exception text.
internal class LoadContext(val video: String, val transport: String, val stage: String,
    val foreground: Boolean) : Exception(null, null, false, false) {
    @Volatile var retryOriginal = false
}

internal object LoadRecovery {
    private fun chain(error: Throwable) = generateSequence(error) { it.cause }.take(10)
    private fun context(error: Throwable) = chain(error).flatMap { it.suppressed.asSequence() }
        .filterIsInstance<LoadContext>().firstOrNull()

    private fun status(t: Throwable): Int? = when (t) {
        is HttpDataSource.InvalidResponseCodeException -> t.responseCode
        is InnerTubeHttpException -> t.status.value
        else -> null
    }

    fun handOff(error: IOException, count: Int, active: (String) -> Boolean): Boolean {
        if (count < 2) return false
        val tag = context(error) ?: return false
        if (!tag.foreground || !active(tag.video)) return false
        if (chain(error).any { it is CancellationException || it is InterruptedException ||
                it is java.io.InterruptedIOException && it !is SocketTimeoutException ||
                it is SourceUnavailable && it.permanent || status(it) in setOf(401,404,429) }) return false
        tag.retryOriginal = true
        return true
    }

    fun matches(error: Throwable?, video: String): Boolean {
        val tag = error?.let(::context) ?: return false
        return tag.retryOriginal && tag.video == video
    }

    fun describe(error: IOException): String {
        val tag = context(error)
        val path = tag?.let { "${it.transport} · ${it.stage}" } ?: "Media3"
        val causes = chain(error).toList()
        val http = causes.firstNotNullOfOrNull(::status)
        val reason = causes.firstNotNullOfOrNull {
            when (it) {
                is java.net.UnknownHostException -> "DNS lookup failed"
                is SocketTimeoutException -> "Timed out"
                is java.net.ConnectException -> "Connection failed"
                is javax.net.ssl.SSLException -> "TLS failure"
                is java.io.EOFException -> "Unexpected end of stream"
                is SourceUnavailable -> if (it.permanent) "Source unavailable" else "Extraction failed"
                else -> when (it.message) {
                    "Gap in SABR audio" -> "Missing SABR byte range"
                    "Short SABR audio" -> "Truncated SABR audio"
                    "Invalid audio position" -> "Invalid seek position"
                    else -> null
                }
            }
        }
        val types = causes.map { it.javaClass.simpleName.take(56) }.distinct().joinToString(" → ")
        return listOfNotNull(path, http?.let { "HTTP $it" }, reason, types).joinToString(" · ")
    }
}
