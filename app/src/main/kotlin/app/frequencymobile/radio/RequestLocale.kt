package app.frequencymobile.radio

import com.metrolist.innertubex.models.YouTubeLocale
import java.util.Locale

// Regional English tags can fail in YouTube search and audio requests. Keep the country in gl.
internal fun youtubeLocale(deviceLocale: Locale): YouTubeLocale = YouTubeLocale(
    gl = deviceLocale.country.uppercase(Locale.ROOT),
    hl = if (deviceLocale.language == "en") "en" else deviceLocale.stripExtensions().toLanguageTag(),
)
