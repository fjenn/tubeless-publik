#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Releases the publik edition (Mac, Windows, Linux, Android), from a Mac that holds the Developer ID and
# the Android release key:
#
#   publik/release.sh v1.0.8            after fjenn/tubeless released 1.0.8 (and the sync brought it in)
#   publik/release.sh v1.0.7.1          a publik-only version of 1.0.7 (publik reads each version once)
#   publik/release.sh v1.0.8 --run ID   go on from an earlier Release run that built this main
#
# 1. puts the version in desktop/src/main/resources/publik-version.txt (what publik is told) and pushes;
# 2. GitHub builds every file with fjenn/tubeless's own Release workflow (release.yml, a dry run: it
#    builds and keeps the files as artifacts, it publishes nothing);
# 3. here: the universal Mac app is signed with the Developer ID, notarized and stapled
#    (packaging/macos/sign-dmg.sh), and its self test runs; a draft release gets the DMG;
# 4. GitHub (publik-release.yml) runs the publik self test of the built Mac, Windows and Linux apps,
#    adds the Windows and Linux files and SHA256SUMS.txt, then publishes the release as latest.
#
# Notary key: NOTARY_KEY_PATH, NOTARY_KEY_ID, NOTARY_ISSUER (or NOTARY_PROFILE) in the environment or in
# ~/.config/tubeless/publik-notary.env (kept out of the repository).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
REPO="fjenn/tubeless-publik"
TAG="${1:-}"; RUN=""
[[ "${2:-}" == --run ]] && RUN="${3:?--run needs a run id}"
die() { echo "release.sh: $*" >&2; exit 1; }
say() { echo "== $*"; }
[[ "$TAG" =~ ^v[0-9]+\.[0-9]+\.[0-9]+(\.[0-9]+)?$ ]] || die "usage: publik/release.sh v<version> [--run ID]"
VERSION="${TAG#v}"
APPV="$(sed -n 's/^app.version=//p' gradle.properties)"
[[ "$VERSION" == "$APPV" || "$VERSION" == "$APPV".* ]] || die "main is at ${APPV}; ${TAG} is not that version or a publik-only version of it"
[[ "$(git rev-parse --abbrev-ref HEAD)" == main ]] || die "check out main first"
[[ -z "$(git status --porcelain --untracked-files=no)" ]] || die "uncommitted changes"
git fetch -q origin main --tags
[[ "$(git rev-parse HEAD)" == "$(git rev-parse origin/main)" ]] || die "main is not origin/main; pull or push first"
git rev-parse -q --verify "refs/tags/${TAG}" >/dev/null && die "${TAG} exists already"
gh release view "$TAG" -R "$REPO" --json isDraft --jq .isDraft 2>/dev/null | grep -q false && die "${TAG} is released already"

if [[ -f "$HOME/.config/tubeless/publik-notary.env" ]]; then set -a; . "$HOME/.config/tubeless/publik-notary.env"; set +a; fi
[[ -n "${NOTARY_PROFILE:-}" || ( -n "${NOTARY_KEY_PATH:-}" && -n "${NOTARY_KEY_ID:-}" && -n "${NOTARY_ISSUER:-}" ) ]] || die "no notary key (see the top of this file)"
SIGN_IDENTITY="$(security find-identity -v -p codesigning | sed -n 's/.*"\(Developer ID Application: .*\)"/\1/p' | head -1)"
[[ -n "$SIGN_IDENTITY" ]] || die "no Developer ID Application identity in the keychain"
export SIGN_IDENTITY

# 1. the version publik is told
VFILE=desktop/src/main/resources/publik-version.txt
if [[ "$(cat "$VFILE" 2>/dev/null)" != "$VERSION" ]]; then
  printf '%s\n' "$VERSION" > "$VFILE"
  git add "$VFILE"
  git commit -q -m "release: publik edition ${VERSION}"
  git push -q origin HEAD:main
  RUN=""
fi
SHA="$(git rev-parse HEAD)"

# 2. GitHub builds it
if [[ -z "$RUN" ]]; then
  say "GitHub builds ${SHA:0:8} (Release, dry run)"
  before="$(gh run list -R "$REPO" --workflow release.yml --limit 1 --json databaseId --jq '.[0].databaseId // 0')"
  gh workflow run release.yml -R "$REPO" --ref main >/dev/null
  for _ in $(seq 1 60); do
    sleep 5
    RUN="$(gh run list -R "$REPO" --workflow release.yml --limit 5 --json databaseId,headSha \
      --jq "[.[] | select(.headSha == \"$SHA\" and .databaseId > $before)][0].databaseId // empty")"
    [[ -n "$RUN" ]] && break
  done
  [[ -n "$RUN" ]] || die "the Release run did not start"
fi
echo "   https://github.com/${REPO}/actions/runs/${RUN}"
wait_run() { until [[ "$(gh run view "$1" -R "$REPO" --json status --jq .status 2>/dev/null)" == completed ]]; do sleep 60; done; }
wait_run "$RUN"
BUILT="$(gh run view "$RUN" -R "$REPO" --json headSha --jq .headSha)"
# the run may have built an earlier main that differs only in publik/ (these scripts)
git diff --quiet "$BUILT" "$SHA" -- . ':!publik/' ':!.github/workflows/publik-*' || die "run ${RUN} built ${BUILT:0:8}, whose app differs from main"
have="$(gh api "repos/${REPO}/actions/runs/${RUN}/artifacts?per_page=100" --jq '.artifacts[].name')"
for a in mac-universal-app windows-x64 linux-x86_64 linux-aarch64 ios; do
  grep -qx "$a" <<<"$have" || die "run ${RUN} has no ${a} (a build failed: see the run)"
done

# 3. the Mac app: signed, notarized, stapled, self-tested
TMP="$(mktemp -d)"; trap 'hdiutil detach -quiet "$TMP/mnt" 2>/dev/null || true; rm -rf "$TMP"' EXIT
say "Mac: sign, notarize"
gh run download "$RUN" -R "$REPO" -n mac-universal-app -D "$TMP/dl"
mkdir -p "$TMP/app" && tar -C "$TMP/app" -xf "$TMP/dl/Tubeless-mac-universal.app.tar"
DMG="$TMP/Tubeless-${VERSION}-mac-universal.dmg"
packaging/macos/sign-dmg.sh "$TMP/app/Tubeless.app" "$DMG"
spctl -a -vv -t install "$DMG"
hdiutil attach -quiet -nobrowse -readonly -mountpoint "$TMP/mnt" "$DMG"
line="$(PUBLIK_SELF_TEST=1 "$TMP/mnt/Tubeless.app/Contents/MacOS/Tubeless" 2>/dev/null | grep '^publik self-test:' | tail -1 || true)"
hdiutil detach -quiet "$TMP/mnt"
echo "   mac: ${line:-no self-test line}"
token="$(tr -d '[:space:]' < desktop/src/main/resources/publik-app-token.txt)"
case "$line" in
  "publik self-test: ok tubeless ${VERSION}") ;;
  "publik self-test: failed: This build has no publik app token."*) [[ -z "$token" ]] || die "the Mac self test failed" ;;
  *) die "the Mac self test failed" ;;
esac
cp "$DMG" "$TMP/Tubeless-mac-universal.dmg"

# 3b. Android: the publik APK (app id dev.tubeless.app.publik), built and signed here with the release key
say "Android: build and sign"
KEYS="$HOME/.android-keys/tubeless-release.properties"
[[ -f "$KEYS" ]] || die "no Android release key ($KEYS)"
(
  set -a; . "$KEYS"; set +a
  export TUBELESS_KEYSTORE="$ANDROID_KEYSTORE_FILE" TUBELESS_KEYSTORE_PASSWORD="$ANDROID_KEYSTORE_PASSWORD" \
    TUBELESS_KEY_ALIAS="$ANDROID_KEY_ALIAS" TUBELESS_KEY_PASSWORD="$ANDROID_KEY_PASSWORD"
  export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"
  ./gradlew --console=plain -q :android:assembleRelease
)
apk="$(find android/build/outputs/apk/release -name '*.apk' | head -1)"
[[ -n "$apk" ]] || die "no APK built"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"
apksigner="$(find "${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)/apksigner"
want="$(sed -n 's/^private const val RELEASE_KEY_SHA256 = "\([0-9a-f]*\)"/\1/p' android/src/main/kotlin/app/tubeless/android/TubeApp.kt)"
"$apksigner" verify --print-certs "$apk" | grep -qi "SHA-256 digest: ${want}" || die "the APK is not signed with the release key"
cp "$apk" "$TMP/Tubeless-release-${VERSION}.apk"
cp "$apk" "$TMP/Tubeless-android.apk"

say "draft release ${TAG}"
notes="Tubeless ${VERSION}, publik edition: the same app as fjenn/tubeless ${APPV}, with Sign in with publik. Mac (Apple silicon + Intel, signed and notarized), Windows (not signed yet), Linux, Android and iPhone (sideload: AltStore, SideStore or Sideloadly)."
if gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
  gh release upload "$TAG" -R "$REPO" --clobber "$DMG" "$TMP/Tubeless-mac-universal.dmg" "$TMP/Tubeless-release-${VERSION}.apk" "$TMP/Tubeless-android.apk"
else
  gh release create "$TAG" -R "$REPO" --draft --target "$SHA" --title "Tubeless ${VERSION} (publik edition)" \
    --notes "$notes" "$DMG" "$TMP/Tubeless-mac-universal.dmg" "$TMP/Tubeless-release-${VERSION}.apk" "$TMP/Tubeless-android.apk"
fi

# 4. self tests on GitHub, the other files, publish
say "self tests (Mac, Windows, Linux), then publish"
before="$(gh run list -R "$REPO" --workflow publik-release.yml --limit 1 --json databaseId --jq '.[0].databaseId // 0')"
gh workflow run publik-release.yml -R "$REPO" --ref main -f tag="$TAG" -f run_id="$RUN" >/dev/null
PRUN=""
for _ in $(seq 1 60); do
  sleep 5
  PRUN="$(gh run list -R "$REPO" --workflow publik-release.yml --limit 5 --json databaseId --jq "[.[] | select(.databaseId > $before)][0].databaseId // empty")"
  [[ -n "$PRUN" ]] && break
done
[[ -n "$PRUN" ]] || die "publik-release did not start"
echo "   https://github.com/${REPO}/actions/runs/${PRUN}"
wait_run "$PRUN"
[[ "$(gh run view "$PRUN" -R "$REPO" --json conclusion --jq .conclusion)" == success ]] || die "publik-release failed: https://github.com/${REPO}/actions/runs/${PRUN}"
echo "release.sh: ${TAG} is out: https://github.com/${REPO}/releases/tag/${TAG}"
