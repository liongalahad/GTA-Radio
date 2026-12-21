package app.frequencymobile.radio

import com.metrolist.innertubex.models.YouTubeLocale
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class RequestLocaleTest {
    @Test fun usesPlainEnglishAndPreservesCountry() {
        val examples = mapOf("en-CA-u-ms-metric" to "CA", "en-NZ" to "NZ", "en-IE" to "IE",
            "en-US-u-fw-mon-mu-celsius" to "US", "en" to "")
        for ((tag, country) in examples) {
            assertEquals(tag, YouTubeLocale(gl = country, hl = "en"),
                youtubeLocale(Locale.forLanguageTag(tag)))
        }
    }

    @Test fun preservesScriptAndCountry() {
        assertEquals(YouTubeLocale(gl = "TW", hl = "zh-Hant-TW"),
            youtubeLocale(Locale.forLanguageTag("zh-Hant-TW-u-nu-hanidec")))
    }

    @Test fun keepsOrdinaryAndRegionlessLocales() {
        assertEquals(YouTubeLocale(gl = "CA", hl = "fr-CA"), youtubeLocale(Locale.forLanguageTag("fr-CA")))
        assertEquals(YouTubeLocale(gl = "", hl = "it"), youtubeLocale(Locale.ITALIAN))
    }
}
