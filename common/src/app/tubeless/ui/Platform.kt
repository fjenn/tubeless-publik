package app.tubeless.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import app.tubeless.engine.Caption
import app.tubeless.engine.Stream
import kotlinx.coroutines.flow.StateFlow
import app.tubeless.engine.Sys
import okio.Path

/** What each platform (Android, the desktop, iOS) supplies; everything else is shared. */
interface Platform {
    val name: String               // "android" / "desktop" / "ios"
    val dataDir: Path
    val cacheDir: Path
    /** phones get the bottom bar and portrait layouts; desktops a wider grid */
    val touch: Boolean
    /** a TV (Android TV, Google TV): the remote moves a visible focus, and videos fill the screen */
    val tv: Boolean get() = false
    /** a device with little memory (small TV sticks): lighter pictures, fewer animations */
    val weak: Boolean get() = false
    /** videos can be saved to watch without internet (every app does; a platform without it can say so) */
    val canDownload: Boolean get() = true
    /** the website without the extension (Instant mode): anonymous, 360p downloads only (webSave), no sound effects; FullMode prompts instead */
    val instant: Boolean get() = false
    /** Instant mode: the file for [id] is looked up early (the save dialog opened), so the click acts at once */
    fun webSavePrepare(id: String) {}
    /** Instant mode: saves video [id] (360p, one MP4) through the browser's own downloads; [done] gets "saved", "tab" (opened in a new tab to save from there) or an error text */
    fun webSave(id: String, title: String, done: (String) -> Unit) = done("")
    val player: VideoPlayer
    /** Google Cast: the TVs on this Wi-Fi to send videos to (Android, the desktop); null where there is none */
    val caster: Caster? get() = null
    /** the other Tubeless apps on this Wi-Fi (ui/Nearby.kt); null where there is none */
    val nearby: Nearby? get() = null
    /** iPad and iPhone: the AirPlay button in the player's controls; null elsewhere */
    val airplay: (@Composable (Modifier) -> Unit)? get() = null
    /** the player's button that moves the video into a small window over other apps (Android phones, iPhone and iPad) */
    val canPip: Boolean get() = false
    /** Android 12+: the system page where YouTube's addresses are switched on for this app ("Open by default") */
    val linkSettings: Boolean get() = false
    fun openLinkSettings() {}
    fun startPip() {}

    /** a share sheet where there is one; false when the link was copied to the clipboard instead */
    fun share(title: String, url: String): Boolean
    fun openExternal(url: String)
    /** asks where to save [bytes]; calls [done] with true when written */
    fun saveFile(name: String, mime: String, bytes: ByteArray, done: (Boolean) -> Unit)
    /** lets the user pick a file; calls [done] with its text (null when cancelled) */
    fun openTextFile(done: (String?) -> Unit)
    /** lets the user pick one file or several; calls [done] with each one's name and text (none when cancelled) */
    fun openTextFiles(done: (List<Pair<String, String>>) -> Unit) = openTextFile { t -> done(if (t == null) emptyList() else listOf("" to t)) }
    fun setFullscreen(on: Boolean)
    /**
     * Downloads [url] (an app update) and opens the system installer; false when this platform
     * can't, and the release page is opened instead.
     */
    fun installUpdate(url: String, progress: (Float) -> Unit, done: (Boolean) -> Unit): Boolean = false
    /** desktop: the app updates itself (desktop/AutoUpdate.kt); null elsewhere */
    val updater: Updater? get() = null
    /** Android: signed with the release key (Tubeless-release-*.apk, Tubeless-android.apk) rather than a debug key */
    val releaseKey: Boolean get() = false
    /** iPad: the YouTube engine (engine.js) is updated on its own; its version, null elsewhere */
    fun engineVersion(): Int? = null
    /** iPad: the newest engine.js from GitHub now: its version when one was put in, 0 when up to date, -1 when it failed */
    suspend fun updateEngine(): Int = -1
    /**
     * the strip behind the status bar is dark (true: Shorts, a dark theme; light clock and battery) or light
     * (false); null: as the system's appearance (iOS, Android)
     */
    fun statusBarDark(on: Boolean?) {}
    /** Android: hide the status and navigation bars outside full screen too */
    fun setImmersive(on: Boolean) {}
    /** screen brightness for the player's swipe gesture, 0..1; null where there is none (the desktop) */
    fun brightness(): Float? = null
    fun setBrightness(v: Float) {}
    /** plays a haptic on the vibration motor itself (Android: the system's own path is silent on many phones); false: not played */
    fun vibrate(type: androidx.compose.ui.hapticfeedback.HapticFeedbackType): Boolean = false
    /** the system media volume, 0..1, for the other swipe gesture; null where the app has its own (the desktop) */
    fun mediaVolume(): Float? = null
    fun setMediaVolume(v: Float) {}
    /** a mouse pointer that shows nothing, hidden while a video plays (none on touch screens) */
    val blankPointer: androidx.compose.ui.input.pointer.PointerIcon? get() = null
    /** true on a metered connection (mobile data): the lower quality cap applies */
    fun metered(): Boolean = false
    /** the system says when the connection is metered (phones, tablets, the browser); the desktop can't */
    val knowsMetered: Boolean get() = false
    /** the device language, e.g. "ko" */
    fun deviceLanguage(): String = Sys.deviceLanguage()
    fun deviceRegion(): String = Sys.deviceRegion().ifEmpty { "US" }
    /** Android 12+: colours taken from the wallpaper (Material You); null where there are none */
    fun wallpaperColors(dark: Boolean): androidx.compose.material3.ColorScheme? = null
    /** the app's type face, Roboto (built in, as on youtube.com); null: the system's */
    val font: androidx.compose.ui.text.font.FontFamily? get() = null
    /**
     * Hands a video link to a downloader app (YTDLnis, Seal, ...): false when there is none
     * installed, or the platform has no such thing
     */
    fun externalDownload(url: String): Boolean = false
    /** desktop: the window's own title bar in the app's background colour (light, dark or black) */
    fun titleBar(background: androidx.compose.ui.graphics.Color) {}
    /**
     * desktop: typing goes past the input method (Korean, Japanese...) while [on], as in the
     * system's own password boxes; a password typed through one waits on its composition
     */
    fun plainKeys(on: Boolean) {}
    /** desktop: the downloads can be kept in a folder of the user's choosing */
    val canPickFolder: Boolean get() = false
    /** desktop: asks for a folder, starting at [start]; null when cancelled */
    fun pickFolder(start: String, done: (String?) -> Unit) { done(null) }
    /** desktop: shows a folder in the file manager */
    fun openFolder(path: String) {}

    /** speech recognition for voice search (ui/Voice.kt); null where there is none (the mic button is left out) */
    val speech: Speech? get() = null

    /** the device's own translation (iOS 18+, macOS 26+): a "Translate" link under each comment; false hides it */
    val canTranslate: Boolean get() = false
    /** translates [text] into [target] (e.g. "ko") on the device */
    suspend fun translate(text: String, target: String): Translated = Translated.Failed
    /** the language [text] is surely in ("en", "es"...), from the device; null: can't tell (the link stays) */
    fun textLanguage(text: String): String? = null
}

/** what came of [Platform.translate] */
sealed interface Translated {
    data class Text(val text: String) : Translated
    /** the text is in [Platform.translate]'s language already */
    data object SameLanguage : Translated
    /** the language pair is known but its files aren't on the device yet (System Settings fetches them) */
    data object NeedsDownload : Translated
    data object Failed : Translated
}

data class PlayerState(
    val videoId: String? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** how far ahead is already downloaded */
    val bufferedMs: Long = 0,
    val ended: Boolean = false,
    val error: String? = null,
    /** heights the current video offers */
    val heights: List<Int> = emptyList(),
    /** chosen height, 0 = automatic */
    val height: Int = 0,
    val speed: Float = 1f,
    val captions: Caption? = null,
    /** the language YouTube is machine-translating [captions] into; null: the track as it is */
    val captionsTranslated: String? = null,
    /** the video's audio languages (YouTube's dubs) as language to name; empty or one when there is no choice */
    val audioTracks: List<Pair<String, String>> = emptyList(),
    /** the language playing now */
    val audioTrack: String? = null,
    /** 0..1, only where the app has its own volume (the desktop) */
    val volume: Float = 1f,
    val muted: Boolean = false,
    /** why nothing can be heard while the picture plays (the desktop player finds out); null: all is well */
    val soundIssue: String? = null,
    /**
     * What is on screen now, as the player reports it (QUALITY): the decoded picture's height and frame rate, the
     * format (itag; 0 when the player can't say), its codec family and bitrate; 0/"" until known. The quality
     * menu and Stats for nerds show these, not what the settings asked for.
     */
    val nowHeight: Int = 0,
    val nowFps: Int = 0,
    val nowItag: Int = 0,
    val nowCodec: String = "",
    val nowKbps: Int = 0,
    /** frames dropped since this video started; -1: the player doesn't say */
    val dropped: Int = -1,
    /**
     * The video was loaded and its first frame isn't on screen yet: the UI covers the picture with the video's thumbnail
     * (the player's surface may still hold the last video's frame). Only players that can tell set it.
     */
    val awaitingPicture: Boolean = false,
)

/** the quality menu's line: the height picked, else "Auto (the height playing now)" */
fun PlayerState.qualityText(auto: String): String = when {
    height > 0 -> app.tubeless.engine.Quality.label(height, nowFps.takeIf { nowHeight == height } ?: 0)
    nowHeight > 0 -> auto + " (" + app.tubeless.engine.Quality.label(nowHeight, nowFps) + ")"
    else -> auto
}

data class PlayOptions(
    val startMs: Long = 0,
    /** [app.tubeless.engine.Quality.AUTO]: the player fits the screen */
    val maxHeight: Int = app.tubeless.engine.Quality.AUTO,
    val autoplay: Boolean = true,
    val speed: Float = 1f,
    val captions: Caption? = null,
    val captionLang: String? = null,
    /** the track the captions button turns on: loaded with the video but hidden, so the button is instant */
    val standbyCaption: Caption? = null,
    val standbyTranslate: String? = null,
    val loop: Boolean = false,
    val volume: Float = 1f,
    /** music: only the sound is downloaded and played (the picture is a cover drawn by the app) */
    val audioOnly: Boolean = false,
    /** the video codec to prefer where there is a choice: "" automatic, "h264", "vp9", "av1" */
    val codec: String = "",
    /** the audio track to start with (one of the stream's languages, [Playback.audioLangFor]); null: the original */
    val audioLang: String? = null,
    /** for the system media controls */
    val title: String = "",
    val artist: String = "",
    val artwork: String = "",
    /**
     * A swipeable feed (Shorts): when the next one replaces this video, the player keeps it ready for a swipe back
     * (where it can, see [VideoPlayer.preload])
     */
    val keepReady: Boolean = false,
    /**
     * [VideoPlayer.preload] only: buffered ahead for a screen not open yet (the first Short, while Home shows); it waits
     * through [VideoPlayer.stop] and other videos until it is played or another standby takes its place
     */
    val standby: Boolean = false,
)

interface VideoPlayer {
    val state: StateFlow<PlayerState>
    fun load(s: Stream, o: PlayOptions)
    /**
     * Shorts: the video that will most likely be loaded next, so the player can fetch and buffer it already; a
     * [load] of it then shows its first frame at once. Players that can't hold a second video ignore it.
     */
    fun preload(s: Stream, o: PlayOptions) {}
    /** lets go of what [preload] buffered except the videos in [keep] (and a [PlayOptions.standby] one) */
    fun trimPreloads(keep: Collection<String>) {}
    fun play()
    fun pause()
    fun seekTo(ms: Long)
    fun setSpeed(x: Float)
    /** 0 = automatic */
    fun setHeight(h: Int)
    fun setCaptions(c: Caption?, translateTo: String?)
    /** one of [PlayerState.audioTracks] for this video; every video starts in its original language */
    fun setAudioTrack(lang: String) {}
    fun setLoop(on: Boolean)
    /** full screen on a phone: the picture fills the screen, its edges cut (a pinch out), or fits whole (a pinch in) */
    fun setZoom(on: Boolean) {}
    /** read about 20 minutes ahead instead of 5 */
    fun setReadAhead(long: Boolean) {}
    /** players whose memory for the video can be set exactly (the desktop's mpv) */
    val memoryLimit: Boolean get() = false
    /** that memory in MB; 0 = automatic */
    fun setBufferMb(mb: Int) {}
    /** Settings → captions: text size in %, the box behind them in % opacity (0 = an outline instead), 0 bottom / 1 higher / 2 top */
    fun setCaptionStyle(size: Int, bg: Int, pos: Int) {}
    /** the desktop: the sound outputs to choose from, as (name, description); empty where the system picks */
    fun audioDevices(): List<Pair<String, String>> = emptyList()
    /** one of [audioDevices]; "" = the system's default */
    fun setAudioDevice(name: String) {}
    /**
     * A small, already softened picture of the frame showing now, for the glow around the video
     * in the dark theme (Ambient mode); null where the platform can't take one
     */
    suspend fun frame(): androidx.compose.ui.graphics.ImageBitmap? = null
    fun stop()

    /** phones use the system volume; the desktop has a slider of its own */
    val hasVolume: Boolean get() = false
    fun setVolume(v: Float) {}
    fun setMuted(on: Boolean) {}

    /** Just the picture: the controls on top of it are drawn in Compose (PlayerControls.kt). */
    @Composable
    fun View(modifier: Modifier)
}

val LocalPlatform = staticCompositionLocalOf<Platform> { error("no platform") }

/**
 * An app that updates itself, like Chrome: the new version is downloaded and checked in the background
 * and goes in when the app quits (or at the next start, before the window shows). Nothing to click.
 */
interface Updater {
    /** the version to compare with GitHub's (TUBELESS_UPDATE_VERSION in tests) */
    val version: String
    /** this copy can replace itself (a Mac app in a folder it can write, the per-user Windows MSI, an AppImage) */
    val auto: Boolean
    /** the system's package manager keeps it up to date (a .deb with the Tubeless apt source): nothing to offer */
    val managed: Boolean get() = false
    /** release file [name] is the one for this system */
    fun pick(name: String): Boolean
    /** downloads [r]'s file, checks it and gets it ready to go in; false when it can't (the dialog offers it then) */
    suspend fun stage(r: app.tubeless.engine.Remote.Release): Boolean
    /** a version downloaded and waiting from before, put in at the next quit; null when none */
    val ready: String?
    /** quits now and opens the new version */
    fun restart()
    /** for the update dialog: how to update by hand (Linux .deb: a command line); null: none */
    fun note(r: app.tubeless.engine.Remote.Release): String? = null
}
