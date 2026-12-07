# GTA Radio Live Scan

A native Android radio player that discovers and streams GTA station recordings from YouTube. The bundled master catalogue has 165 station entries across 12 game entries; only recordings that pass discovery and audio verification become playable. Both debug and release builds use this same YouTube source.

Requires Android 8.0 or later and an internet connection. There is no listener sign-in, Google Data API key, or app-operated server. Playback uses a recording's duration and the current clock to simulate tuning into a continuous broadcast. Availability depends on YouTube and the recordings accessible on the device.

## First scan and weekly checks

Tap **Scan for radios** in Stations on first launch. Discovery prioritises favourites and the selected game, saves progress station by station, and makes verified recordings playable while the scan continues. Matching checks the game, edition, station name, and duration, then checks that the audio endpoint returns data. Verification and successful playback are tracked separately.

Seven days after a completed pass, using the phone app, playing audio, or browsing in Android Auto can start another check. Checks resume while the app is in use; this is not an exact scheduled background task. Temporary connectivity failures retain previously verified recordings. Confirmed unavailable sources are searched for again. Replacement recordings apply on the next tune, and favourite IDs remain saved independently of availability.

Use **Settings → Radio library** to request a check and inspect discovery status. Video IDs, match evidence, durations, and timestamps are saved locally. Expiring media URLs are cached only in memory. Discovery uses anonymous InnerTubeX search results, which are ranked and incomplete.

## Phone and Android Auto

Browse games and stations using Gallery or Original layout, save favourites, and tap the bottom player to open full-screen Now Playing. Android Back closes it. Retro radio, Modern, and Synthpop skins share the same playback controls and animated game artwork. The centre dial shuffles; Previous and Next tune within the current game. Settings also offers Static, Radio dial, FM sweep, or Off for tuning sounds.

Shuffle, Next, and Previous allow each station up to eight seconds to start, moving on after a timeout or playback failure. Each station is tried once per action. Pausing or selecting a station cancels that search. Adjacent stations and upcoming shuffle choices can preload audio in memory; preloading yields when the active station has less than eight seconds buffered. A prepared switch can start up to 20 seconds behind the simulated live position. Unbuffered stations open at the current position.

Android media controls support background playback, pause/resume, and station switching. Android Auto provides Games and Favourites browsing, voice search, and its own playback screen. Phone and car share the same playback session, favourites, and last station. Open the app and run a scan on the phone before using it in the car. Sideloaded testing may require Android Auto's developer **Unknown sources** option.

**Settings → Playback details** shows recent buffering, stream errors, and audio-output underruns, with a copy option. The player uses bounded HTTP ranges when recording size is known. Station recordings retain their original audio; reference skip ranges in the master catalogue inform duration matching and are not applied to playback.

## Build

Install JDK 21 and Android SDK Platform 37, then open this directory in Android Studio or run:

```sh
sh gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. On Windows, use `gradlew.bat` in place of `sh gradlew`.

```sh
sh gradlew :app:assembleRelease
```

Release builds use YouTube discovery as well. Release signing is not configured; set it up outside committed source before distributing a signed APK. Keep signing keys and passwords out of the repository.

The application ID remains `app.frequencymobile.radio.youtubelivescan`, with version code 30 and version name 0.9.4 (`-debug` on debug builds). This preserves the previous GTA Radio Live Scan installation's identity. An in-place update also requires the same signing certificate. The source does not contain the previous signing key. Preference names and station IDs remain unchanged.

## Tests and verification

The 28 JVM tests are in `app/src/test` and cover discovery matching, weekly check scheduling, source replacement, persistence, station fallback order, shuffle choices, preload-failure cooldowns, byte-range validation, and tuning mix rotation.

The device smoke test verifies the complete master catalogue, all 177 game/station browse artwork images, verified-source browsing, preference defaults, and no autoplay on connection. Its default mode does not initiate discovery or live playback. Run it on a stopped, dedicated test installation:

```sh
sh gradlew :app:installDebug :app:installDebugAndroidTest
adb shell am instrument -w app.frequencymobile.radio.youtubelivescan.test/app.frequencymobile.radio.RadioSmokeTest
```

For live playback checks, first open the app, complete a scan, then stop playback and close the app. The following mode opens the phone app to restore saved sources and checks selection, Previous/Next, media commands, pause/resume, voice-style search, invalid station handling, and stopping. It needs internet access and working verified recordings:

```sh
adb shell am instrument -w -e playback true app.frequencymobile.radio.youtubelivescan.test/app.frequencymobile.radio.RadioSmokeTest
```

After the source consolidation, catalogue/artwork references, XML, and source structure were checked statically. Builds, JVM tests, and device tests have not been rerun in the Android editing environment because Java is unavailable. Android Auto still needs end-to-end verification on a device/car setup.

## Source layout

- `app/src/main/java`: phone UI, media service, catalogue model, artwork, tuning sounds, and preloading.
- `app/src/main/kotlin`: YouTube extraction, discovery, matching, scan scheduling, and ranged audio transfer.
- `app/src/main/assets/catalog.json`: the single master catalogue, including reference durations and matching aliases.
- `app/src/test`: JVM tests.
- `app/src/androidTest`: device smoke test.

## Credits and dependency licences

Catalogue references and artwork were adapted from [ShrikarT/gta-radio-player](https://github.com/ShrikarT/gta-radio-player/tree/8da33a80df6e45c7325321ff9749fb597bb0cccb). Its MIT notice is preserved in [UPSTREAM-LICENSE](UPSTREAM-LICENSE). See the [station and badge credits](app/src/main/assets/art/Station-and-Badge-Credits.md), [game logo credits](app/src/main/assets/art/Game-Logo-Credits.md), and [loading-screen credits](app/src/main/assets/art/Loading-Screen-Credits.md). These credit documents also contain upstream asset paths. Recordings, game names, and artwork belong to their respective rights holders.

The app includes [InnerTubeX 0.13.2](https://github.com/MetrolistGroup/innertubex/tree/23514283ce75ee77d3a383bfe8c897cdd70c2a1d) and its QuackJS dependency. The existing GPLv3 licence texts are in [licenses/InnerTubeX-GPL-3.0.txt](licenses/InnerTubeX-GPL-3.0.txt) and [licenses/QuackJS-GPL-3.0.txt](licenses/QuackJS-GPL-3.0.txt). These dependency and upstream notices do not establish a project-wide licence or permission to redistribute third-party artwork; complete those decisions before public distribution.

Tuning audio uses edited excerpts of [Radio Static Loop by Mildly Useless](https://mildlyuseless.com/res/ambience-static-hum-loop), [Radio Frequency Sweep 2 by Sardin](https://bigsoundbank.com/radio-frequency-sweep-2-s2618.html), and [Looping Beats](https://opengameart.org/content/looping-beats), all CC0, plus original synthesised speech. FM sweep uses [COMRadio_Tuning, FM Radio_Nicholas Judy_TDC by Nicholas A. Judy](https://freesound.org/s/805393/) under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

[DotGothic16 by Fontworks Inc.](https://github.com/fontworks-fonts/DotGothic16) uses the bundled [SIL Open Font License](app/src/main/assets/font/DotGothic16-LICENSE.txt). The Retro metal texture and Synthpop sunset backdrop are generated artwork.
