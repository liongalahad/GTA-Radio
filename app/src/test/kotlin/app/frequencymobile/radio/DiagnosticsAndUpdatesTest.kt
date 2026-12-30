package app.frequencymobile.radio

import com.metrolist.innertubex.InnerTubeHttpException
import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DiagnosticsAndUpdatesTest {
    @Test fun versionsRespectNumericOrderAndBetaTags() {
        assertTrue(isNewer("v0.10.0-beta", "0.9.7 beta"))
        assertTrue(isNewer("v0.9.7", "0.9.7 beta"))
        assertTrue(isNewer("v0.9.7-beta.10", "0.9.7 beta 2"))
        assertFalse(isNewer("v0.9.7-beta", "0.9.7 beta-debug"))
        assertFalse(isNewer("v0.9.6-beta", "0.9.7 beta"))
        assertFalse(isNewer("v0.9.7-beta", "0.9.7"))
        assertFalse(isNewer("latest", "0.9.7 beta"))
    }

    @Test fun beta11UpgradesBeta10AndRecognisesItsUniversalApk() {
        val tag = "v0.9.11-beta"
        val apk = "GTA-Radio-0.9.11-beta-universal.apk"
        assertTrue(isNewer(tag, "0.9.10 beta"))
        assertFalse(isNewer(tag, "0.9.11 beta"))
        assertEquals("https://github.com/liongalahad/GTA-Radio/releases/download/$tag/$apk",
            releaseLink(tag, listOf(apk, "SHA256SUMS.txt")))
    }

    @Test fun onlyLinkToUnambiguousUniversalApk() {
        val base = "https://github.com/liongalahad/GTA-Radio/releases"
        val tag = "v0.9.6-beta"
        val asset = "GTA-Radio-0.9.6-beta-universal.apk"
        assertEquals("$base/download/$tag/$asset", releaseLink(tag, listOf(asset, "notes.txt")))
        for (assets in listOf(emptyList(), listOf("../$asset"), listOf(asset, "other-universal.apk"))) {
            assertEquals("$base/tag/$tag", releaseLink(tag, assets))
        }
        assertThrows(IllegalArgumentException::class.java) { releaseLink("../redirect", listOf(asset)) }
    }

    @Test fun automaticUpdateChecksAreSpacedByAtLeast24Hours() {
        val lastAttempt = 1_800_000_000_000L
        val day = 24L * 60 * 60 * 1_000
        assertTrue(automaticUpdateCheckDue(lastAttempt, 0))
        assertFalse(automaticUpdateCheckDue(lastAttempt, lastAttempt))
        assertFalse(automaticUpdateCheckDue(lastAttempt + day - 1, lastAttempt))
        assertTrue(automaticUpdateCheckDue(lastAttempt + day, lastAttempt))
        assertFalse(automaticUpdateCheckDue(lastAttempt - 1, lastAttempt))
    }

    @Test fun compactGroupsExamplesAndLimitsOutput() {
        val grouped = compactDiagnostics("Header\n", List(170) { "Station $it" to "Search · HTTP 429" })
        assertEquals("Header\n170 × Search · HTTP 429 · e.g. Station 0\n", grouped)
        val large = compactDiagnostics("Header\n", List(300) { "Station $it" to "Reason $it" })
        assertTrue(large.length <= 4000 && large.endsWith("…"))
    }

    @Test fun diagnosticsKeepCauseWithoutPrivateData() {
        val error = IOException("https://example.com?token=secret", UnknownHostException("private"))
        val detail = failureDetail("Search request", error)
        assertTrue(detail.contains("DNS") && detail.contains("UnknownHostException"))
        assertFalse(detail.contains("secret") || detail.contains("private"))
        assertThrows(CancellationException::class.java) { failureDetail("Search", CancellationException()) }
    }

    @Test fun parsingAndHttpErrorsRemainDistinct() {
        val failure = assertThrows(TemporaryStationCheck::class.java) {
            searchCandidates(Json.parseToJsonElement("{}") as kotlinx.serialization.json.JsonObject)
        }
        assertEquals("Search parsing · missing result page", failure.detail)
        assertEquals("Search · HTTP 403", failureDetail("Station check", TemporaryStationCheck("Search · HTTP 403")))
        assertEquals("Search request · HTTP 400 (InnerTubeHttpException)",
            failureDetail("Search request", InnerTubeHttpException("private request detail", HttpStatusCode.BadRequest)))
    }
}
