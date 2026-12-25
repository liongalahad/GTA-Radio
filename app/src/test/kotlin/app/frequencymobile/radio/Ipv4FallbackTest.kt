package app.frequencymobile.radio

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Ipv4FallbackTest {
    @Test fun normalSuccessNeverChangesPreference() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        val result = retryIpv4Once(false, ::networkTimeout,
            { fail("unexpected confirmation") }, { fail("unexpected failure") }) {
            attempts += it
            42
        }
        assertEquals(42, result)
        assertEquals(listOf(false), attempts)
    }

    @Test fun confirmsOnlyAfterSuccessfulRetry() = runBlocking {
        val preference = Ipv4Preference<String>()
        val attempts = mutableListOf<Boolean>()
        retryIpv4Once(false, ::networkTimeout, { preference.confirm("wifi") }, {}) {
            attempts += it
            assertFalse(preference.preferred("wifi"))
            if (!it) throw IOException(SocketTimeoutException())
        }
        assertEquals(listOf(false, true), attempts)
        assertTrue(preference.preferred("wifi"))
        assertFalse(preference.preferred("cellular"))
        assertFalse(preference.preferred("other wifi"))
    }

    @Test fun failedTrialDoesNotStick() = runBlocking {
        val preference = Ipv4Preference<String>()
        val attempts = mutableListOf<Boolean>()
        try {
            retryIpv4Once(false, ::networkTimeout, { preference.confirm("wifi") },
                { preference.clear("wifi") }) {
                attempts += it
                throw SocketTimeoutException()
            }
            fail("expected timeout")
        } catch (_: SocketTimeoutException) {}
        assertEquals(listOf(false, true), attempts)
        assertFalse(preference.preferred("wifi"))
    }

    @Test fun preferredTimeoutClearsOnlyItsNetwork() = runBlocking {
        val preference = Ipv4Preference<String>()
        preference.confirm("wifi")
        assertFalse(preference.clear("other wifi"))
        val attempts = mutableListOf<Boolean>()
        try {
            retryIpv4Once(true, ::networkTimeout, {}, { preference.clear("wifi") }) {
                attempts += it
                throw SocketTimeoutException()
            }
            fail("expected timeout")
        } catch (_: SocketTimeoutException) {}
        assertEquals(listOf(true), attempts)
        assertFalse(preference.preferred("wifi"))
    }

    @Test fun nonTimeoutAndCancellationNeverRetry() = runBlocking {
        for (failure in listOf(IOException("HTTP 403"), CancellationException())) {
            val attempts = mutableListOf<Boolean>()
            try {
                retryIpv4Once(false, ::networkTimeout, { fail() }, { fail() }) {
                    attempts += it
                    throw failure
                }
                fail("expected failure")
            } catch (actual: Exception) { assertSame(failure, actual) }
            assertEquals(listOf(false), attempts)
        }
    }

    @Test fun ineligibleNetworkNeverRetries() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        try {
            retryIpv4Once(false, { false }, { fail() }, { fail() }) {
                attempts += it
                throw SocketTimeoutException()
            }
            fail("expected timeout")
        } catch (_: SocketTimeoutException) {}
        assertEquals(listOf(false), attempts)
    }
}
