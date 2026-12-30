package app.frequencymobile.radio

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull

internal data class AudioBlock(val bytes: ByteArray, val start: Long, val init: Boolean)

internal suspend fun Flow<AudioBlock>.verifyMedia() {
    var initialized = false
    val media = firstOrNull {
        if (it.init && it.start == 0L && it.bytes.isNotEmpty()) initialized = true
        initialized && !it.init && it.bytes.isNotEmpty()
    }
    if (media == null) throw EOFException("SABR audio missing")
}

// Media3 seeks by byte. Estimate a time just before the requested byte, then align
// from absolute block offsets. Never concatenate across a missing range.
internal class ChunkReader(private var position: Long, private var remaining: Long,
    private val size: Long, private val duration: Long, private val stream: (Long) -> Flow<AudioBlock>) {
    private val queue = Channel<AudioBlock>(1)
    private var current: AudioBlock? = null
    private val producer = CoroutineScope(Dispatchers.IO).launch {
        try {
            var startMs = if (size > 0 && duration > 0)
                ((position.toDouble() / size * duration).toLong() - 5000L).coerceAtLeast(0) else 0L
            val target = position
            var first = true
            var cursor = target
            for (attempt in 0..2) {
                try {
                    stream(startMs).collect { block ->
                        if (block.start < 0 || block.bytes.isEmpty()) return@collect
                        val end = block.start + block.bytes.size
                        if (end <= cursor) return@collect
                        if (block.start > cursor) {
                            if (first && startMs > 0 && attempt < 2) throw Overshoot()
                            throw IOException("Gap in SABR audio")
                        }
                        first = false
                        queue.send(block)
                        cursor = end
                    }
                    break
                } catch (_: Overshoot) {
                    startMs = (startMs - if (attempt == 0) 30000L else 120000L).coerceAtLeast(0)
                }
            }
            queue.close()
        } catch (e: Exception) {
            queue.close(IOException("SABR audio interrupted", e))
        }
    }

    private class Overshoot : IOException()
    fun read(dest: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return -1
        val block = current ?: try {
            val result = runBlocking { withTimeoutOrNull(12_000) { queue.receiveCatching() } }
                ?: throw SocketTimeoutException("SABR read timed out")
            result.exceptionOrNull()?.let { throw IOException("SABR transfer failed", it) }
            result.getOrNull() ?: if (remaining > 0) throw EOFException("Short SABR audio") else return -1
        } catch (_: InterruptedException) {
            close()
            throw InterruptedIOException("SABR read interrupted")
        }
        val index = (position - block.start).toInt()
        val count = minOf(length, block.bytes.size - index,
            if (remaining < 0) Int.MAX_VALUE else remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        block.bytes.copyInto(dest,offset,index,index+count)
        position += count
        if (remaining >= 0) remaining -= count
        current = if (index+count == block.bytes.size) null else block
        if (remaining == 0L) producer.cancel()
        return count
    }

    fun close() {
        producer.cancel()
        queue.cancel()
        current = null
    }
}
