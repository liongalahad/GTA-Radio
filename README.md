<p align="center">
  <img src="app/src/main/res/drawable-nodpi/radio_launcher_art.png" width="144" alt="GTA Radio icon">
</p>

# GTA Radio

Listen to GTA radio on your Android phone or through **Android Auto**. Pick a game and tune in mid-broadcast. The catalogue lists **165 stations across 12 games**, from the original GTA to GTA VI.

**[Download the latest APK](https://github.com/liongalahad/GTA-Radio/releases/latest)** · [What’s new in 0.9.11 beta](release/BETA-RELEASE-NOTES.md) · [Android Auto setup](#set-up-android-auto)

## Install and listen

You’ll need **Android 8.0 or newer** and an internet connection. No account is required.

1. Download the file ending in `-universal.apk` from the release page and open it on your phone. If you’re updating an official beta, install it over your existing copy to keep your favourites and settings.
2. Choose a game and tap **Scan for radios**. You can start listening as soon as the first station appears.
3. Tap a station to tune in. Tap the mini-player at the bottom to open the full player.

The app does not bundle station recordings. Which stations you can play depends on the recordings available to you on YouTube.

## Choose your player

Open **Settings → Now Playing skin** to switch between Carousel, Radio Wheel, Synthpop, Classic radio and Modern. **Carousel** is the default when you haven’t selected a skin. Swipe through the station logos in Carousel. In **Radio Wheel**, tap a station around the dial.

**Settings → Player background** defaults to **Moving**. Choose **Fixed** to keep one still image per game. This works with all five skins. Updating preserves your saved skin and background choices.

## Browse and tune

- **Sort games.** The Games screen lists titles newest first, starting with GTA VI. Tap **Newest first** next to Settings to put the original GTA first. Tap **Oldest first** to reverse it. The app remembers your choice and uses it in the game picker and Android Auto. On smaller screens, look for the sort arrow. Sorting doesn’t change playback order.
- **Change what Next does.** Tap the station order button to cycle through Sequential, Shuffle all games, Shuffle current game and Shuffle favourites. The current mode appears below the controls. The favourites option appears once you have favourites.
- **Go back.** In shuffle modes, Previous returns to stations you’ve heard in this session. Both Carousel and Radio Wheel run their animations in reverse, even across games.
- **Choose a recording.** Long-press Play or a station to see available recordings. Your preference is saved for that station, even when the player temporarily needs another source.
- **Exclude a station or game.** Long-press a game to exclude it or use the station’s long-press menu. Tap a greyed-out entry to restore it. Restoring a game keeps any stations you excluded individually.

## Set up Android Auto

1. Install the signed GitHub APK on your phone and scan for stations.
2. On your phone, open **Settings** and search for **Android Auto**.
3. Scroll to **About** and tap **Version** to expand it. Tap **Version and permission info** 10 times, then tap **OK** to enable developer settings.
4. In Android Auto settings, open **⋮ → Developer settings** and turn on **Unknown sources**. This allows Android Auto to show the GitHub build.
5. Reconnect your phone, then select **GTA Radio** from the car’s app launcher.

If the icon is missing, open **Android Auto → Customize launcher** on your phone. If **GTA Radio** is listed, tick it and reconnect.

Use the station order button on the car player or under **More** to change modes. **Next** on the steering wheel follows that mode. In shuffle modes, **Previous** retraces your listening history.

## Station discovery

The scanner starts at GTA VI and works back to the original GTA, regardless of how you sort the Games screen. It checks up to two stations at once, tries one listed recording per missing station first, then looks for alternatives for the gaps. It saves progress as each check finishes.

Once every station has a verified recording, the app checks additional recordings in the background. It favours the verified match closest to the expected duration and keeps the previous working recording as a fallback. A recording you choose takes priority.

If a scan pauses, use **Settings → Radio library → Check stations now** to resume without clearing progress. For a report, open **Settings → Radio library → Discovery details → Copy report**. Review it before sharing. It includes your phone model, Android build and language. The app does not send the report anywhere.

<details>
<summary>How retries, alternative recordings and playback recovery work</summary>

The scanner reduces concurrency after two consecutive temporary failures. An HTTP 429 response cancels the other check and pauses scanning for 15 minutes.

GTA Radio supports experimental SABR audio alongside direct MP4. A SABR check requires initialisation data and a media chunk within six seconds. Playback details identify SABR. Seeking estimates the start time from the requested byte position and uses the reported chunk offsets for alignment. Missing ranges can fail playback. Playback details report SABR transfers separately from metadata.

Three consecutive temporary failures, including failed SABR transfers, trigger session recovery. A successful check of a saved station allows the scanner to retry the affected first choices immediately. If no station has worked yet, it retries those first choices once after refreshing. Repeated failures can pause discovery. Manual source selection and playback recovery remain available throughout the scan.

During playback, two consecutive qualifying load errors on the active recording trigger a fresh session and a retry at the current position. The full reset has a shared 60-second cooldown. Failed retries can use alternative recordings. Playback details identify the load stage and transport when available, with sanitised exception types and HTTP status codes.

The report separates available stations in the saved catalogue from distinct stations checked and verified by the scanner in this app session. A saved station may be retained while a temporary error awaits rechecking.

</details>

### Network troubleshooting

If scanning repeatedly fails while using a VPN, try temporarily disabling custom DNS in that VPN or disconnecting the VPN and retrying. The app suggests this only after repeated DNS failures or timeouts; it never changes the device's DNS or VPN settings. If you use an Android Private DNS provider and name resolution fails, try Automatic. Restore your preferred configuration after testing.

## Data modes and buffering

Choose a mode for Wi-Fi and another for mobile or metered connections. The defaults are **High** for Wi-Fi and **Balanced** for metered connections.

The active station buffer grows after 10 and 30 seconds of actual playback. Pausing and rebuffering stop the timer. Retuning starts it again.

| Mode | First 10 s | 10 to 30 s | After 30 s |
| --- | ---: | ---: | ---: |
| Low | 4 s | 10 s | 20 s |
| Balanced | 8 s | 20 s | 35 s |
| High | 15 s | 30 s | 50 s |

These are targets. Existing preloads, in-flight transfers and SABR segments can put the buffer above them. In sequential mode, **High** preloads the next two stations and the previous one. **Balanced** preloads the next station and prepares the previous URL. **Low** prepares only the next and previous URLs. Shuffle prepares stations according to the selected mode.

Playback diagnostics group completed HTTP response bytes by the active network at request start. Ambiguous routes appear under Other/unknown. SABR includes playback, preloading and verification. Android UID totals cover the entire app across networks.

## Updates

When you open the phone app, it checks GitHub's latest published release if at least 24 hours have passed since the last attempt. **Settings → Check for updates** checks immediately. When an update is available, **View release** opens its GitHub page and **Download APK** opens the direct download when there is a single universal APK. Releases marked as pre-releases on GitHub are excluded.

## Build and test

To build the app from source, open the project in Android Studio with JDK 21 and Android SDK Platform 37, then run the `app` configuration. Run `./gradlew -I ui-tests.gradle :app:testDebugUnitTest` to include the simulated Android tests for buffer limits, game sorting and player controls.

### Maintaining the station list

[station-sources.json](app/src/main/assets/station-sources.json) contains video IDs, in first-check order. For an update, keep the same station keys, use one to three distinct IDs for each and increment the integer `version`. Each video ID must appear only once across the file. Run `./gradlew :app:testDebugUnitTest` before publishing.

At the start of a scan, the app checks for a newer list if the last successful check was at least seven days ago. The app reads from the main branch. Partial, invalid or older lists are ignored. The APK includes a local copy so a GitHub outage does not prevent station checks. The list contains no audio. YouTube access is still required.

## Credits

GTA Radio adapts parts of the code, station catalogue, and artwork from ShrikarT’s GTA Radio Player. [Original project](https://github.com/ShrikarT/gta-radio-player) · [Upstream MIT notice](UPSTREAM-LICENSE)

<details>
<summary>Artwork, audio, and licence details</summary>

This is an unofficial fan app. Game names, artwork, and recordings belong to their respective rights holders. [Upstream revision](https://github.com/ShrikarT/gta-radio-player/tree/8da33a80df6e45c7325321ff9749fb597bb0cccb) · [Station and badge credits](app/src/main/assets/art/Station-and-Badge-Credits.md) · [Game logo credits](app/src/main/assets/art/Game-Logo-Credits.md) · [Loading screen credits](app/src/main/assets/art/Loading-Screen-Credits.md)

Tuning sounds include edited excerpts of [Radio Static Loop by Mildly Useless](https://mildlyuseless.com/res/ambience-static-hum-loop), [Radio Frequency Sweep 2 by Sardin](https://bigsoundbank.com/radio-frequency-sweep-2-s2618.html), and [Looping Beats](https://opengameart.org/content/looping-beats) (CC0). The FM sweep uses [COMRadio_Tuning, FM Radio_Nicholas Judy_TDC by Nicholas A. Judy](https://freesound.org/s/805393/) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)).

Bundled licence notices cover [InnerTubeX](licenses/InnerTubeX-GPL-3.0.txt), [QuackJS](licenses/QuackJS-GPL-3.0.txt), and [DotGothic16 by Fontworks Inc.](app/src/main/assets/font/DotGothic16-LICENSE.txt). These notices apply to their respective components.

</details>
