package app.frequencymobile.radio

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

class LoadRecoveryTest {
    private val video = "Fixture0001"
    private fun failure(cause: Throwable = IOException("private"), foreground: Boolean = true,
        transport: String = "SABR") = IOException("secret?url=example",cause).apply {
        addSuppressed(LoadContext(video,transport,"read",foreground))
    }

    @Test fun secondErrorHandsBackOriginalThroughPlayerWrapper() {
        for (transport in listOf("SABR","Direct MP4","Source lookup")) {
            val first=failure(transport=transport)
            assertFalse(LoadRecovery.handOff(first,1){true})
            assertFalse(LoadRecovery.matches(first,video))
            val second=failure(transport=transport)
            assertTrue(LoadRecovery.handOff(second,2){it==video})
            assertTrue(LoadRecovery.matches(Exception(second),video))
            assertFalse(LoadRecovery.matches(second,"Fixture0002"))
        }
    }

    @Test fun backgroundStaleAndUntaggedLoadsCannotTriggerReset() {
        assertFalse(LoadRecovery.handOff(failure(foreground=false),2){true})
        assertFalse(LoadRecovery.handOff(failure(),2){false})
        assertFalse(LoadRecovery.handOff(IOException(),2){true})
        assertFalse(LoadRecovery.matches(null,video))
    }

    @Test fun cancellationsAndPermanentErrorsAreExcludedButTimeoutsRecover() {
        assertFalse(LoadRecovery.handOff(failure(InterruptedIOException()),2){true})
        assertFalse(LoadRecovery.handOff(failure(SourceUnavailable("restricted",true)),2){true})
        assertTrue(LoadRecovery.handOff(failure(SocketTimeoutException()),2){true})
    }

    @Test fun sessionCooldownIsSharedWithCrossStationRecovery() {
        val gate=StationFailures()
        assertTrue(gate.retryOriginal(100))
        gate.playing()
        assertFalse(gate.retryOriginal(101))
        assertFalse(gate.needsReset("A",300))
        assertFalse(gate.needsReset("B",400))
        assertFalse(gate.retryOriginal(60099))
        assertTrue(gate.retryOriginal(60100))
        val second=StationFailures()
        assertFalse(second.needsReset("A",100))
        assertTrue(second.needsReset("B",200))
        assertFalse(second.retryOriginal(500))
    }

    @Test fun diagnosticsIdentifyNestedCauseWithoutRawText() {
        val error=failure(IOException("hidden",SocketTimeoutException("token=private")))
        val detail=LoadRecovery.describe(error)
        assertTrue(detail.contains("SABR · read"))
        assertTrue(detail.contains("Timed out"))
        assertTrue(detail.contains("SocketTimeoutException"))
        assertFalse(detail.contains("hidden"))
        assertFalse(detail.contains("private"))
        assertFalse(detail.contains("secret"))
        assertFalse(detail.contains(video))
        assertTrue(LoadRecovery.describe(failure(IOException("Gap in SABR audio"))).contains("Missing SABR byte range"))
        assertTrue(LoadRecovery.describe(failure(transport="Direct MP4")).contains("Direct MP4"))
    }
}
