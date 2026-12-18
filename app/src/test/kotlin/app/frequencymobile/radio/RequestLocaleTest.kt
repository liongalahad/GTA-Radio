package app.frequencymobile.radio

import com.metrolist.innertubex.models.YouTubeLocale
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class RequestLocaleTest {
    @Test fun stripsUnicodePreferencesAndPreservesCountry() {
        assertEquals(YouTubeLocale(gl = "US", hl = "en-US"),
            youtubeLocale(Locale.forLanguageTag("en-US-u-fw-mon-mu-celsius")))
    }

    @Test fun preservesScriptAndCountry() {
        assertEquals(YouTubeLocale(gl = "TW", hl = "zh-Hant-TW"),
            youtubeLocale(Locale.forLanguageTag("zh-Hant-TW-u-nu-hanidec")))
    }

    @Test fun keepsOrdinaryAndRegionlessLocales() {
        assertEquals(YouTubeLocale(gl = "CA", hl = "en-CA"), youtubeLocale(Locale.forLanguageTag("en-CA")))
        assertEquals(YouTubeLocale(gl = "", hl = "it"), youtubeLocale(Locale.ITALIAN))
    }
}
