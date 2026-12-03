# Android parity with the iPhone app (2026-12-02)

All screens are shared (`common/src`), so the look already matched: Home, watch page, player sheet,
speed page, You, Settings, Downloads and Shorts were compared on a Pixel-sized emulator (API 37) and the
iPhone 17 simulator and differ only where `PLATFORM-DIFFS.md` allows (AirPlay vs Cast icon, iOS's
H.264-only quality list). The gaps were in the Android player layer and the JVM downloader.

| Gap (iOS had it, Android didn't) | Fix | Status |
|---|---|---|
| Shorts: next/previous Short buffered ahead, first Short buffered while Home shows (`VideoPlayer.preload`/`trimPreloads`, `PlayOptions.standby`) were no-ops | `AndroidPlayer`: media3 `DefaultPreloadManager` (built with the player, shares its load control/bandwidth meter); 3 s of each Short preloaded with the player's height cap and sound; a swipe plays the preloaded source; standby kept until played. Off on TVs and low-RAM devices | done: swipe to first frame 200-800 ms on the emulator (`short_first_frame`), all swipes `preloaded:true` |
| No stale frame / new video's thumbnail while it loads (`PlayerState.awaitingPicture`) | set on `load()` of another video, cleared at ExoPlayer's `onRenderedFirstFrame` (or once the picture clearly moved) | done |
| Quality menu "Auto (1080p)" and Stats for nerds: `nowHeight/nowFps/nowItag/nowCodec/nowKbps/dropped` never set | read from `exo.videoFormat` (Dash names representations by itag) and `onDroppedVideoFrames` | done (menu shows "Auto (1080p) · H.264") |
| Downloads: sound chosen by YouTube's "default" flag, not the shared audio-language rule; a dub not named | `OfflineJvm.download`: track from `AudioPick.track(…, Playback.audioLangFor(s))` unless one was picked; `audioName` set whenever the saved sound isn't the original (same as iOS) | done (shared with desktop) |
| E2E log: no `audio_pick`, `player_item`, `download_formats` lines | logged from `AndroidPlayer` / `OfflineJvm` with iOS's fields (+ `player_load`, `preload`) | done |
| Simulator launch switches (`-go`, `-open`, `-search`, `-shorts`, `-shortswipe`) | same as intent extras on debuggable builds (`MainActivity.handle`) | done |

Already equal, nothing to do:
- Downloads as one local .mp4 (iOS): Android keeps YouTube's two files and plays them offline through the same
  DASH path it streams with (verified with Wi-Fi and data off: plays, seeks); "Save to device" muxes one file.
  The one-file form on iOS exists because AVPlayer's HLS packages didn't play offline: an OS difference.
- Natural speed-up: ExoPlayer's Sonic keeps the pitch (time-stretch) at every speed; iOS needed `timeDomain`.
- iPhone UX sweep (Continue watching picture, topic chips, sheets below the status bar, ambient glow, tab bar
  hidden with the keyboard): all in `common/src`, seen on Android.
- Rotate to full screen, background play + media notification, PiP on Home: checked on the emulator.

Remaining (OS reasons, already in PLATFORM-DIFFS): comment Translate and its language check
(`Platform.textLanguage`) use Apple's Translation/NaturalLanguage frameworks; Android has no on-device
translator without Google Play services, so the link stays hidden there.
