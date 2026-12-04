# The publik edition of Tubeless

This repository, **fjenn/tubeless-publik**, is exactly [fjenn/tubeless](https://github.com/fjenn/tubeless)
plus a small layer that publik ([publikhq.com](https://publikhq.com)) needs to list the app. It is the
desktop app (Mac, Windows, Linux), the Android app and the iPhone app; the browser version is in fjenn/tubeless.

- **Sign in with publik.** At launch the app window shows "Sign in with publik" instead of the app
  until the person has signed in; there is no way past it, as publik's own module does it
  (`desktop/src/main/kotlin/app/tubeless/desktop/publik/PublikGate.kt`). The sign-in runs inside the
  app, as publik's current module does it: publik's `embed_url` page in a small window over the app
  (`publik/webview`, the `publik-webview` helper: WKWebView, WebView2 or WebKitGTK, a store that keeps
  nothing, no new windows), which closes at `/embed/done`; then the gate reads `GET /wallet` again.
  Only when the helper is missing does the sign-in open in the browser (checked every 3 seconds, for
  at most 10 minutes). publik's requests are in `Publik.kt`: the same endpoints, files, bodies and
  words as publik's module (publikhq.com/sdk/publik.rs.md).
- **Usage counting.** After sign-in, `app_opened`, then `active_session` every 30 minutes while the
  app runs (`POST /api/v1/telemetry`). `DO_NOT_TRACK`, `PUBLIK_TELEMETRY=0` or publik's
  `consent.json` turn it off.
- **publik's release self test.** `PUBLIK_SELF_TEST=1` on a built app prints
  `publik self-test: ok tubeless <version>` (or why not) and exits (Windows: also into the file
  `PUBLIK_SELF_TEST_OUT` names, as the app has no console).
- **Its own updates.** `Brand.REPO` is this repository, so a publik copy only ever updates to the
  publik edition.

The app uses no AI, so signed-in people never see a plan screen (`USES_AI = false`).
`desktop/src/main/resources/publik-app-token.txt` is publik's app token, committed as publik's guide
says: a `pat_` token only mints capped keys for this app.

- **Android.** The same gate on the phone (`android/.../publik/Publik.kt`, `PublikGate.kt`): Kotlin copies of
  publik's phone module (publikhq.com/sdk/publik.rn.md). The key is kept encrypted under an Android Keystore
  key; the sign-in is publik's page in a full-screen web view inside the app that keeps no publik cookie,
  opens no other app and closes at `/embed/done`; usage counts go out with `"os": "android"` only while the
  app is in the foreground (`publik/consent.json` with `{"usage": false}` in the app's files turns them off).
  The APK has its own app id, `dev.tubeless.app.publik`, so it installs beside Tubeless, and updates from
  this repository's releases. A phone app has no `PUBLIK_SELF_TEST`: `adb shell am start -n
  dev.tubeless.app.publik/app.tubeless.android.MainActivity --ez publik_self_test true` logs the line
  (logcat tag `publik`). `publik/release.sh` builds and signs it with the Android release key on the Mac
  (`~/.android-keys/tubeless-release.properties`) and adds it to the release.

- **iPhone.** The same gate (`ios/src/app/tubeless/ios/publik/{Publik,PublikGate}.kt`): publik's page in a
  WKWebView in its own window (a store that keeps nothing), closing at `/embed/done`, then "Signing you in…"
  while `GET /wallet` confirms it. App id `dev.tubeless.app.publik` (`ios/app/project.yml`), usage counts with
  `"os": "ios"`. The release carries the unsigned `Tubeless-<v>-ios.ipa`, `Tubeless-ios.ipa` (stable name) and
  `altstore.json` (AltStore / SideStore source), made by `publik-release.yml` from release.yml's `ios` build.
- **Nothing before the gate.** No platform lets anyone in from a stored "signed in" flag: when publik does not
  answer, the gate shows Retry. Links and shares (Android VIEW/SEND), launch switches (iPhone `-open` etc.) and
  `TUBELESS_AUTOPLAY` (desktop) wait for the gate. Android Auto, Assistant and other media browsers
  (`Car.kt`) get nothing and play nothing until publik says "claimed" (`Gate.confirm()`, a live `GET /wallet`,
  at most once a minute).
- **Publik-only versions update too.** `Brand.PUBLIK_VERSION` (set at start from `publik-version.txt`) is the
  version the update check compares against, and versions compare in four parts (`Remote.kt`), so an app on
  1.0.8 is offered 1.0.8.1, and an app on 1.0.8.1 is not offered it again. The Mac update check accepts a
  1.0.8.1 release that carries the 1.0.8 bundle (`AutoUpdate.kt`).

## The layer

Every file that differs from fjenn/tubeless is listed in `publik/layer-files.txt`. Outside `publik/`
and the three Kotlin files there are only one-line hooks, each marked "publik edition": the
`publik-webview` build in `release.yml`'s three "Sign-in helper" steps, `Publik.init`, the self-test extra and
`PublikGate { App(state) }` in `android/.../MainActivity.kt`, the app id suffix and two `resValue`s in
`android/build.gradle.kts`,
`Publik.start()` at the top of `main()` and `PublikGate { App(state) }` around the window content in
`desktop/.../Main.kt`, `Brand.REPO` in `common/src/app/tubeless/Brand.kt`, the token and version
files, two workflows, AGENTS.md and the README banner.

## Keeping the two in step

`publik/sync.sh` (hourly in `.github/workflows/publik-sync.yml`, or by hand) merges fjenn/tubeless's
`main` into this `main`. It refuses to push when the result differs from fjenn/tubeless anywhere
outside the layer, and a conflict stops it with an issue opened here. When fjenn/tubeless changes a
workflow file, GitHub does not let the Actions token push it: run `publik/sync.sh` from a clone then.
Every other change is made in fjenn/tubeless and arrives by the sync. Of the inherited workflows only
`ci.yml` and `release.yml` are enabled in this repository's Actions settings.

## Releasing

From a Mac with the Developer ID, after fjenn/tubeless releases vX (and the sync brought it in):
`publik/release.sh vX`. GitHub builds every file with fjenn/tubeless's own `release.yml` (a dry run),
the Mac app is signed and notarized on the Mac, and `publik-release.yml` runs the self test of the
Mac, Windows and Linux apps before it publishes the release as latest. publik reads each version
once, so a fix that only the publik edition needs ships as `vX.N` (`publik/release.sh v1.0.7.1`):
the app keeps fjenn/tubeless's version, and `publik-version.txt` holds the one publik is told.
Windows is not code signed yet.

`publik/list.sh` listed the app on publik (once) and committed the app token.
