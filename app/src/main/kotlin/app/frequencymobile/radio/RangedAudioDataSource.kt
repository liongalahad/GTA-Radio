package app.frequencymobile.radio

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.EOFException
import java.io.IOException

internal data class AudioRangePlan(val length: Long, val chunkSize: Long, val required: Boolean = false) {
    fun requestSize(targetSeconds: Int): Long = minOf(chunkSize, when {
        targetSeconds <= 4 -> 64 * 1024L
        targetSeconds <= 10 -> 128 * 1024L
        else -> chunkSize
    })

    fun bytesToRead(position: Long, requested: Long): Long =
        (length - position).let { if (requested < 0) it else minOf(it, requested) }

    fun responseLength(header: String?, position: Long, requested: Long): Long? {
        val fields = header?.trim()?.let(CONTENT_RANGE::matchEntire)?.groupValues ?: return null
        val start = fields[1].toLongOrNull() ?: return null
        val end = fields[2].toLongOrNull() ?: return null
        if (start != position || end !in start until length || end - start >= requested) return null
        if (fields[3] != "*" && fields[3].toLongOrNull() != length) return null
        return end - start + 1
    }

    private companion object {
        val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
    }
}

/** Exposes the requested byte span as one input while fetching consecutive HTTP ranges. */
@UnstableApi
internal class RangedAudioDataSource(private val http: HttpDataSource,
    private val targetSeconds: () -> Int = { 50 }) : DataSource by http {
    private var request: DataSpec? = null
    private var plan: AudioRangePlan? = null
    private var delivered = 0L
    private var remaining = 0L
    private var inRange = 0L

    override fun open(spec: DataSpec): Long {
        val ranges = spec.customData as? AudioRangePlan ?: return http.open(spec)
        remaining = ranges.bytesToRead(spec.position, spec.length)
        if (remaining < 0) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        val headers = spec.httpRequestHeaders.filterKeys {
            !it.equals("Range", ignoreCase = true) && !it.equals("Accept-Encoding", ignoreCase = true)
        }
        request = spec.buildUpon().setHttpRequestHeaders(headers)
            .setFlags(spec.flags and DataSpec.FLAG_ALLOW_GZIP.inv()).build()
        plan = ranges
        if (remaining > 0 && !openRange()) {
            if (ranges.required) throw IOException("Audio server returned an unexpected byte range.")
            close()
            return http.open(spec)
        }
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (plan == null) return http.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        if (inRange == 0L) {
            http.close()
            if (!openRange()) throw IOException("Audio server returned an unexpected byte range.")
        }
        val count = http.read(buffer, offset, minOf(length.toLong(), inRange).toInt())
        if (count == C.RESULT_END_OF_INPUT) throw EOFException("Audio range ended early.")
        delivered += count
        remaining -= count
        inRange -= count
        return count
    }

    private fun openRange(): Boolean {
        val ranges = checkNotNull(plan)
        val spec = checkNotNull(request).subrange(delivered, minOf(remaining, ranges.requestSize(targetSeconds())))
        http.open(spec)
        val header = http.responseHeaders.entries.firstOrNull {
            it.key.equals("Content-Range", ignoreCase = true)
        }?.value?.firstOrNull()
        inRange = ranges.responseLength(header, spec.position, spec.length)
            ?.takeIf { http.responseCode == 206 } ?: return false
        return true
    }

    override fun close() {
        request = null
        plan = null
        delivered = 0
        remaining = 0
        inRange = 0
        http.close()
    }
}
