package app.frequencymobile.radio

import io.ktor.client.plugins.HttpRequestTimeoutException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException

/** Keep a verified preference only for the current network, never for a speculative retry. */
internal class Ipv4Preference<N : Any> {
    private var network: N? = null
    @Synchronized fun preferred(current: N?): Boolean = current != null && current == network
    @Synchronized fun confirm(current: N): Boolean {
        if (network == current) return false
        network = current
        return true
    }
    @Synchronized fun clear(current: N?): Boolean {
        if (current == null || network != current) return false
        network = null
        return true
    }
}

internal fun networkTimeout(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(8).any {
        it is SocketTimeoutException || it is HttpRequestTimeoutException ||
            it.javaClass.name == "io.ktor.client.network.sockets.ConnectTimeoutException" ||
            it.javaClass.name == "io.ktor.client.network.sockets.SocketTimeoutException"
    }

internal suspend fun <T> retryIpv4Once(initiallyIpv4: Boolean,
    shouldRetry: (Throwable) -> Boolean, succeeded: () -> Unit,
    failed: (Throwable) -> Unit, action: suspend (Boolean) -> T): T {
    try {
        return action(initiallyIpv4).also { if (initiallyIpv4) succeeded() }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        if (initiallyIpv4) {
            failed(error)
            throw error
        }
        if (!shouldRetry(error)) throw error
    }
    try {
        return action(true).also { succeeded() }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        failed(error)
        throw error
    }
}
