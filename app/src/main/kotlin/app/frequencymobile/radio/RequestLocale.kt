package app.frequencymobile.radio

import com.metrolist.innertubex.models.YouTubeLocale
import java.util.Locale

// YouTube rejects Unicode preferences such as calendar and temperature units in context.client.hl.
internal fun youtubeLocale(deviceLocale: Locale): YouTubeLocale = YouTubeLocale(
    gl = deviceLocale.country.uppercase(Locale.ROOT),
    hl = deviceLocale.stripExtensions().toLanguageTag(),
)
