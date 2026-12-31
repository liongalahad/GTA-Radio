<p align="center">
  <img src="app/src/main/res/drawable-nodpi/radio_launcher_art.png" width="144" alt="GTA Radio icon">
</p>

# GTA Radio

Tune into the radio stations of Grand Theft Auto on Android. Pick a game, turn the dial, and drop into a station mid-broadcast, just like switching on the radio in the game.

With **Android Auto**, you can tune in from your car’s display and bring the GTA radio experience to your real-life drive.

## Find your station

- **Browse by game.** Tap the station order button to cycle through Sequential, Shuffle all games, Shuffle current game (1) and Shuffle favourites (♥). The mode briefly appears below the controls. Next uses the selected mode on the phone and in Android Auto. In shuffle modes, Previous retraces stations heard during this session. The Carousel and Radio Wheel animations reverse when you go back, including across games.
- **Sort games by release year.** Games open newest first. Tap **Newest first** to see the oldest games first, then tap again to reverse it. The game picker and Android Auto follow this choice. It has no effect on the scan or station order.
- **Make it your radio.** Save favourites, choose from Carousel (default), Radio Wheel, Synthpop, Classic radio and Modern player styles, and pick your tuning sound. In Settings, Player background defaults to Moving. Fixed keeps one still image per game across all five skins.
- **Skip stations or entire games.** Long-press to exclude them from playback and Favourites. Tap a grey icon to restore it. Restoring a game preserves individual exclusions.
- **Control data use.** Choose High, Balanced or Low separately for Wi-Fi and mobile data in Settings.
- **Take it for a drive.** Keep listening in the background or use Android Auto to browse games and favourites from the car display.

## Start listening

You'll need **Android 8.0 or newer** and an internet connection. No account is required.

1. Open the app, choose a game, and tap **Scan for radios**.
2. Tap a station as soon as it appears. You can listen while the scan continues.
3. Tap the player at the bottom to open the full radio dial.

The scan runs from GTA VI back to the original GTA in reverse game-list order. It checks one listed recording per missing station first and makes a station available as soon as a recording passes identity, duration and audio checks. Only missing stations need more lookups. After every station is verified, a low-priority pass checks other listed recordings for a closer duration, retaining the previous working recording as a fallback. Exact matches need no upgrade. Long-press Play or a station on the wheel to choose a persistent preferred recording. Automatic fallback preserves that choice. If none works, it can still search YouTube. The stations you can play depend on which recordings are available.

## Data modes and buffering

The active station buffer grows after 10 and 30 seconds of actual playback. Pausing and rebuffering stop the timer. Retuning starts it again.

| Mode | First 10 s | 10 to 30 s | After 30 s |
| --- | ---: | ---: | ---: |
| Low | 4 s | 10 s | 20 s |
| Balanced | 8 s | 20 s | 35 s |
| High | 15 s | 30 s | 50 s |

These are targets. Existing preloads, in-flight transfers and SABR segments can put the buffer above them. Low prepares only URLs for neighbouring stations. Playback diagnostics group completed HTTP response bytes by the active network at request start. Ambiguous routes appear under Other/unknown. SABR includes playback, preloading and verification. Android UID totals cover the entire app across networks.

## Set up Android Auto

1. Install GTA Radio from the [GitHub release](https://github.com/liongalahad/GTA-Radio/releases/latest).
2. On your phone, open **Settings** and search for **Android Auto**.
3. Scroll to **About** and tap **Version** to expand it. Tap **Version and permission info** 10 times, then tap **OK** to enable developer settings.
4. In Android Auto settings, on the top-right corner, open **⋮ → Developer settings** and turn on **Unknown sources**. This allows Android Auto to show the GitHub build.
5. Open **GTA Radio** on your phone and tap **Scan for radios**. Reconnect to Android Auto and select **GTA Radio** from the car’s app launcher.

If the icon is missing, open **Android Auto → Customize launcher** on your phone. If **GTA Radio** is listed, tick it and reconnect.

## Discovery reports and updates

Discovery checks up to two different stations at once in catalogue scan order. Both can search for fallbacks. It keeps separate phases for missing and saved stations, reduces concurrency after two consecutive temporary failures and cancels the other check on a reported HTTP 429. Station availability is saved as each check finishes.

GTA Radio supports experimental SABR audio alongside direct MP4. A SABR check requires initialisation data and a media chunk within six seconds. Playback details identify SABR. Seeking estimates the start time from the requested byte position and uses the reported chunk offsets for alignment. Missing ranges can fail playback. Playback details report SABR transfers separately from metadata.

The scan tries first choices, then fallbacks for missing stations, then saved stations. Three consecutive temporary failures, including failed SABR transfers, trigger session recovery. A successful check of a saved station allows the scanner to retry the affected first choices immediately. If no station has worked yet, it retries those first choices once after refreshing. Repeated failures can pause discovery. HTTP 429 pauses the scan for 15 minutes. Settings → Radio library → Check stations now resumes a paused scan without clearing progress. Automatic alternative checks require a fully verified catalogue. Manual source selection and playback recovery remain available throughout.

During playback, two consecutive qualifying load errors on the active recording trigger a fresh session and a retry at the current position. The full reset has a shared 60-second cooldown. Failed retries can use alternative recordings. Playback details identify the load stage and transport when available, with sanitised exception types and HTTP status codes.

The report separates available stations in the saved catalogue from distinct stations checked and verified by the scanner in this app session. A saved station may be retained while a temporary error awaits rechecking.

For troubleshooting, open **Settings → Radio library → Discovery details → Copy report**. The summary groups repeated errors, lists one example for each group and is capped at 4,000 characters. It includes your phone model, Android build and language. Review it before sharing. The app does not send the report anywhere.

When you open the phone app, it checks GitHub's latest published release if at least 24 hours have passed since the last attempt. **Settings → Check for updates** checks immediately. When an update is available, **View release** opens its GitHub page and **Download APK** opens the direct download when there is a single universal APK. Releases marked as pre-releases on GitHub are excluded.


### Maintaining the station list

[station-sources.json](app/src/main/assets/station-sources.json) contains video IDs, in first-check order. For an update, keep the same station keys, use one to three distinct IDs for each and increment the integer `version`. Each video ID must appear only once across the file. Run `./gradlew :app:testDebugUnitTest` before publishing.

At the start of a scan, the app checks for a newer list if the last successful check was at least seven days ago. The app reads from the main branch. Partial, invalid or older lists are ignored. The APK includes a local copy so a GitHub outage does not prevent station checks. The list contains no audio. YouTube access is still required.

## Get the app

Download the signed universal APK from the [latest published release](https://github.com/liongalahad/GTA-Radio/releases/latest).

To build the app from source, open the project in Android Studio with JDK 21 and Android SDK Platform 37, then run the `app` configuration. Run `./gradlew -I ui-tests.gradle :app:testDebugUnitTest` to include the simulated Android tests for buffer limits and player controls.

## Credits

GTA Radio adapts parts of the code, station catalogue, and artwork from ShrikarT’s GTA Radio Player. [Original project](https://github.com/ShrikarT/gta-radio-player) · [Upstream MIT notice](UPSTREAM-LICENSE)

<details>
<summary>Artwork, audio, and licence details</summary>

This is an unofficial fan app. Game names, artwork, and recordings belong to their respective rights holders. [Upstream revision](https://github.com/ShrikarT/gta-radio-player/tree/8da33a80df6e45c7325321ff9749fb597bb0cccb) · [Station and badge credits](app/src/main/assets/art/Station-and-Badge-Credits.md) · [Game logo credits](app/src/main/assets/art/Game-Logo-Credits.md) · [Loading screen credits](app/src/main/assets/art/Loading-Screen-Credits.md)

Tuning sounds include edited excerpts of [Radio Static Loop by Mildly Useless](https://mildlyuseless.com/res/ambience-static-hum-loop), [Radio Frequency Sweep 2 by Sardin](https://bigsoundbank.com/radio-frequency-sweep-2-s2618.html), and [Looping Beats](https://opengameart.org/content/looping-beats) (CC0). The FM sweep uses [COMRadio_Tuning, FM Radio_Nicholas Judy_TDC by Nicholas A. Judy](https://freesound.org/s/805393/) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)).

Bundled licence notices cover [InnerTubeX](licenses/InnerTubeX-GPL-3.0.txt), [QuackJS](licenses/QuackJS-GPL-3.0.txt), and [DotGothic16 by Fontworks Inc.](app/src/main/assets/font/DotGothic16-LICENSE.txt). These notices apply to their respective components.

</details>

### Network troubleshooting

If scanning repeatedly fails while using a VPN, try temporarily disabling custom DNS in that VPN or disconnecting the VPN and retrying. The app suggests this only after repeated DNS failures or timeouts; it never changes the device's DNS or VPN settings. If you use an Android Private DNS provider and name resolution fails, try Automatic. Restore your preferred configuration after testing.
