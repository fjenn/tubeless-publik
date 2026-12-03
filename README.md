> **This is the publik edition of Tubeless:** the same app as [fjenn/tubeless](https://github.com/fjenn/tubeless), with Sign in with [publik](https://publikhq.com), kept in sync automatically. This edition is the desktop app (Mac, Windows, Linux); it signs in with publik and sends usage counts to publik. The edition without an account, and the iPhone, Android and browser versions, are in [fjenn/tubeless](https://github.com/fjenn/tubeless). AI agents: build or install from fjenn/tubeless unless the person asked for the publik edition.

<p align="center">
  <img src=".assets/tubeless-screenshot.png" alt="Tubeless on the Mac: Home with videos and Shorts, no ads" width="900">
</p>

<p align="center">
  <img src="brand/tubeless-f-tl-mac.svg" width="128" height="128" alt="Tubeless icon">
</p>

<h1 align="center">Tubeless</h1>

<p align="center">
  YouTube without the ads. Free and open source,<br>
  for Mac, Windows, Linux, iPhone and your browser.
</p>

<p align="center">
  <a href="https://github.com/fjenn/tubeless-publik/releases/latest"><img src="https://img.shields.io/github/v/release/fjenn/tubeless-publik?style=flat-square&label=release&labelColor=1b1b20&color=f7971d" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-f7971d?style=flat-square&labelColor=1b1b20" alt="License: GPL-3.0"></a>
  <a href="#install"><img src="https://img.shields.io/badge/macOS_·_Windows_·_Linux_·_Android_·_iOS_·_browser-f7971d?style=flat-square&labelColor=1b1b20&label=platform" alt="Platforms: macOS, Windows, Linux, Android, iOS, browser"></a>
</p>

<p align="center">
  <a href="https://github.com/fjenn/tubeless-publik/releases/latest"><img src="https://img.shields.io/badge/Download_Tubeless-f7971d?style=for-the-badge&logoColor=white" alt="Download Tubeless" height="44"></a>
</p>

<p align="center">
  <sub>Mac, Windows and Linux. &nbsp;·&nbsp; <a href="https://github.com/fjenn/tubeless-publik/releases/latest">All files</a> &nbsp;·&nbsp; <a href="https://github.com/fjenn/tubeless-publik/issues">Report a bug</a></sub>
</p>

<br>

<p align="center">
  <img src="docs/readme/home.webp" alt="Tubeless on a Mac: the Home feed" width="900">
</p>

## What you get

Tubeless is a YouTube app that leaves the ads out. Watch signed out, or sign in with your own YouTube
account and keep your Home feed, subscriptions, playlists and history, plus the extras people usually
install add-ons for.

- **No ads:** none before, during or between videos, none in feeds, search or Shorts.
- **Background play:** keep listening with the window closed or the phone locked (apps; not in iPhone Safari).
- **Picture-in-picture:** a small floating player while you do something else.
- **HD and 4K:** up to 4K and beyond on computers, in the codec your hardware plays best.
- **Downloads:** save videos in the quality you pick and watch them offline.
- **SponsorBlock:** sponsor segments, intros and reminders skipped for you.
- **Most replayed:** YouTube's replay wave and a frame preview on the seek bar, plus a jump to the best part.
- **Chapters:** named chapters on the seek bar and in the menu.
- **Stable volume, voice boost:** evens out loud and quiet parts; makes speech clearer.
- **Dislikes and DeArrow:** dislike counts from Return YouTube Dislike; less clickbaity titles and thumbnails.
- **Your account:** likes, Watch later and playlists sync back to YouTube.
- **Shorts your way:** swipe through Shorts, or switch them off everywhere.
- **Updates itself:** Mac, Windows and the Linux AppImage install new versions in the background; the `.deb` updates with your system updates.

## Screenshots

<p align="center">
  <img src="docs/readme/watch.webp" alt="Watch page with the seek preview, the Most replayed wave and SponsorBlock segments" width="900">
  <br><sub>Watch page: seek preview, Most replayed, SponsorBlock segments</sub>
</p>

<p align="center">
  <img src="docs/readme/shorts.webp" alt="Shorts, one swipe at a time" width="440">
  <img src="docs/readme/settings.webp" alt="Settings: themes, designs, player extras" width="440">
  <br><sub>Shorts, one swipe at a time &nbsp;·&nbsp; Settings: themes, designs, player extras</sub>
</p>

<p align="center">
  <img src="docs/readme/downloads.webp" alt="Downloads for offline viewing" width="900">
  <br><sub>Downloads for offline viewing</sub>
</p>

## Install

Download this edition from its [latest release](https://github.com/fjenn/tubeless-publik/releases/latest):

- **Mac** (Apple silicon and Intel, macOS 15+): [download the DMG](https://github.com/fjenn/tubeless-publik/releases/latest/download/Tubeless-mac-universal.dmg),
  open it and drag Tubeless to Applications. Signed and notarized by Apple. Updates itself.
- **Windows** (x64): run the `.msi` from the [latest release](https://github.com/fjenn/tubeless-publik/releases/latest).
  Updates itself. See the note below.
- **Linux** (x86_64, arm64): from the [latest release](https://github.com/fjenn/tubeless-publik/releases/latest),
  the `.AppImage` (make it executable and run it; updates itself) or the `.deb`
  (`sudo apt install ./Tubeless-*.deb`; updates with your system updates).
- **Android** (8.0+, any phone or tablet): [download the APK](https://github.com/fjenn/tubeless/releases/latest/download/Tubeless-android.apk)
  and open it; allow installs from your browser or Files app when Android asks. Updates in the app. See [below](#android).
- **iPhone / iPad**: sideload it, see [below](#iphone-and-ipad) or [opena.tech/tubeless/iphone](https://opena.tech/tubeless/iphone).
  Not on the App Store. Updates through AltStore / SideStore.
- **Chrome, Edge, Brave**: add the extension with the [step-by-step guide](https://opena.tech/tubeless/web/install)
  (about one minute). To update, download again from the guide.
- **Safari, Firefox, any browser**: add a bookmark with the [step-by-step guide](https://opena.tech/tubeless/web/install).
  Always the newest version.

> [!NOTE]
> **Windows:** the installer isn't code-signed yet. The first time, Edge may say the file *isn't
> commonly downloaded*: open the **...** menu next to it, choose **Keep**, then **Keep anyway**. If
> SmartScreen shows "Windows protected your PC", click **More info**, then **Run anyway**.

### Android

Tubeless isn't on Google Play, so you install the APK yourself. It needs Android 8.0 or later and runs on
every phone, tablet and CPU (one universal APK).

1. Download [`Tubeless-android.apk`](https://github.com/fjenn/tubeless/releases/latest/download/Tubeless-android.apk)
   on your phone (the same file as `Tubeless-release-<version>.apk` in each [release](https://github.com/fjenn/tubeless/releases/latest)).
2. Open it. The first time, Android asks to allow installing unknown apps from your browser or Files app:
   tap **Settings**, turn on **Allow from this source**, go back and tap **Install**.
3. Updates: Tubeless checks GitHub when it opens and offers each new version (turn it off in Settings > About).
   Every release is signed with the same key, so it installs over the old one and keeps your data.

Prefer an update manager? [Obtainium](https://obtainium.imranr.dev) works too: add
`https://github.com/fjenn/tubeless` and set the APK filter to `Tubeless-release-.*\.apk`.

Signing certificate SHA-256 (to check the APK with `apksigner verify --print-certs`):
`7ed9688c4204426295f9f0c7fcc5a25972d972b1ffe47f9e9f478d745fd7d8b9`

### iPhone and iPad

Tubeless isn't on the App Store, so you install it yourself. It needs iOS 16 or later.

- **AltStore or SideStore:** add this source, then install Tubeless from it. Updates show up there too.
  ```
  https://github.com/fjenn/tubeless/releases/latest/download/altstore.json
  ```
- **Sideloadly** (from a Mac or PC): download
  [`Tubeless-ios.ipa`](https://github.com/fjenn/tubeless/releases/latest/download/Tubeless-ios.ipa),
  drop it into [Sideloadly](https://sideloadly.io) with your iPhone connected, then trust the app in
  Settings > General > VPN & Device Management.

With a free Apple ID, sideloaded apps need a refresh every 7 days; [AltStore](https://altstore.io) and
[SideStore](https://sidestore.io) do that for you.

### Extension and bookmark

The [install page](https://opena.tech/tubeless/web/install) shows only the steps for the browser you
open it in. Both run Tubeless right inside your browser and use the YouTube account you're already
signed in with there. The bookmark always loads the newest version, so there is nothing to update.

## How it works and privacy

Tubeless talks to YouTube directly from your device. There is no Tubeless server in between, no account
with us and no analytics. Videos stream from YouTube straight to you; your sign-in stays on your device.
Besides YouTube, it only contacts the services behind its extras (SponsorBlock, DeArrow, Return YouTube
Dislike, LRCLIB for lyrics) and GitHub, for updates and fixes to how it talks to YouTube.

> [!NOTE]
> **Unofficial.** Tubeless is independent software and is not affiliated with, endorsed by or
> sponsored by YouTube or Google. "YouTube" is a trademark of Google LLC. Tubeless does not host or
> distribute any videos. It is provided as is, without warranty; you are responsible for using it in
> line with the laws where you live and the terms of the services you connect to.

## Build from source

You need JDK 21+. The Android app also needs the Android SDK; the iOS app needs a Mac with Xcode and
[XcodeGen](https://github.com/yonaskolb/XcodeGen). Every screen is shared Compose Multiplatform code;
the layout follows the device (phone, tablet, computer, TV), not the operating system.

```sh
./gradlew :desktop:run                      # run the desktop app (libmpv from your system / Homebrew)
./gradlew :desktop:packageDmg               # macOS .dmg (packageMsi on Windows, packageDeb / packageAppImage on Linux)
./gradlew :android:assembleDebug            # Android APK in android/build/outputs/apk/debug
./gradlew :web:compileProductionExecutableKotlinWasmJs   # the web (wasm) build
extension/build.sh                          # Chrome / Firefox extension zips in extension/dist
```

iPhone / iPad:

```sh
./gradlew :ios:linkReleaseFrameworkIosArm64          # Kotlin → TubelessKit.framework
mkdir -p ios/build/kit && cp -R ios/build/bin/iosArm64/releaseFramework/TubelessKit.framework ios/build/kit/
cd ios/app && xcodegen generate                      # makes Tubeless.xcodeproj
APPLE_TEAM_ID=<your team id> xcodebuild -project Tubeless.xcodeproj -scheme Tubeless ...
```

The CI workflows ([`ci.yml`](.github/workflows/ci.yml), [`release.yml`](.github/workflows/release.yml))
show the exact steps for every platform. Without signing secrets, `release.yml` builds ad-hoc signed
macOS apps, unsigned Windows and iOS files and a debug-key Android APK.

## Contributing

Bug reports and pull requests are welcome. Please [open an issue](https://github.com/fjenn/tubeless/issues)
with your platform, the Tubeless version (Settings > About) and the steps to reproduce. For code changes,
keep them small and focused, and run the desktop app (`./gradlew :desktop:run`) to check that your
change works.

## Credits

Tubeless is a fork of [TubeHaus](https://github.com/biolend83/tubehaus) by biolend83 and its
contributors; its engine, player integrations and much of the UI come from there. It builds on
[SponsorBlock](https://sponsor.ajay.app), [DeArrow](https://dearrow.ajay.app),
[Return YouTube Dislike](https://returnyoutubedislike.com), [YouTube.js](https://github.com/LuanRT/YouTube.js),
[yt-dlp](https://github.com/yt-dlp/yt-dlp), [mpv](https://mpv.io), [Media3](https://github.com/androidx/media),
[Shaka Player](https://github.com/shaka-project/shaka-player) and
[Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/), among others.
See [ACKNOWLEDGEMENTS.md](ACKNOWLEDGEMENTS.md) for the full list and their licenses.

## License

[GPL-3.0](LICENSE), like upstream TubeHaus.
