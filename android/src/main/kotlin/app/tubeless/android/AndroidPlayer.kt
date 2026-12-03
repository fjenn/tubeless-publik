package app.tubeless.android

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.net.Uri
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.TargetPreloadStatusControl
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import app.tubeless.engine.Caption
import app.tubeless.engine.Dash
import app.tubeless.engine.Format
import app.tubeless.engine.Net
import app.tubeless.engine.Stream
import app.tubeless.engine.YouTube
import app.tubeless.ui.PlayOptions
import app.tubeless.ui.PlayerState
import app.tubeless.ui.VideoPlayer
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * ExoPlayer playing YouTube's adaptive streams through a DASH manifest built on the device
 * (see [Dash]), so quality follows the connection and can be pinned from the app.
 * One player for the whole app; [PlaybackService] puts it in a media session for the
 * notification, the lock screen and background play.
 */
@OptIn(UnstableApi::class)
class AndroidPlayer(private val ctx: Context) : VideoPlayer {
    companion object {
        /** Settings → Read further ahead, set before the player is first made */
        @Volatile var longBuffer = false
    }

    override fun setReadAhead(long: Boolean) { longBuffer = long }

    private val st = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = st
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** a TV (the same test as TubeApp's): only there is the video fitted to the set, see [decodes] and the read-ahead below */
    private val tv: Boolean by lazy {
        (ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    private val dataSource = DefaultDataSource.Factory(ctx, OkHttpDataSource.Factory(Net.client))

    /**
     * The memory this app may use. The read-ahead lives there: ExoPlayer's usual ~130 MB of video is more than a
     * small TV (Chromecast with Google TV HD, Fire TV sticks: a 192-256 MB limit) has room for next to the app, and
     * it crashed after a few minutes of video (#99). So at most a third of it, and such a device counts as [weak].
     */
    private val heap = Runtime.getRuntime().maxMemory()
    private val weak: Boolean by lazy {
        heap <= 300L * 1024 * 1024 ||
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice
    }

    /** the track selectors made for the player and the preload manager (the last one is the preload manager's, see [preloads]) */
    private val selectors = ArrayList<DefaultTrackSelector>()

    /**
     * Shorts: the next and previous Short buffered ahead (media3's preload manager, made for short-form feeds), so a
     * swipe starts at once as on iOS. It shares the player's load control, bandwidth meter and playback thread.
     */
    private val preloadBuilder = DefaultPreloadManager.Builder(ctx, TargetPreloadStatusControl<Int> {
        DefaultPreloadManager.Status(DefaultPreloadManager.Status.STAGE_LOADED_FOR_DURATION_MS, 3_000L)
    })
        .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
        .setTrackSelectorFactory { c -> DefaultTrackSelector(c).also { selectors += it } }
        // read far ahead (up to 5 minutes, within ExoPlayer's memory budget) so a slow patch of network doesn't stop the video;
        // Settings → Read further ahead: up to 20 minutes, with up to 400 MB for it (150 MB on a TV: many have little memory)
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(60_000, if (longBuffer) 1_200_000 else 300_000, 1_500, 3_000)
                .setBackBuffer(if (weak) 5_000 else 30_000, true)
                .apply {
                    val third = (heap / 3).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    if (longBuffer) setTargetBufferBytes(minOf((if (tv) 150 else 400) * 1024 * 1024, third)).setPrioritizeTimeOverSizeThresholds(true)
                    else if (weak) setTargetBufferBytes(third)
                }
                .build(),
        )

    val exo: ExoPlayer = preloadBuilder.buildExoPlayer(ExoPlayer.Builder(ctx)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000))

    private val preloads: DefaultPreloadManager = preloadBuilder.build()
    private val preloadSelector: DefaultTrackSelector? = selectors.lastOrNull()?.takeIf { selectors.size > 1 }
    /** the Shorts buffered ahead: video id → its media item (the preload manager's key) */
    private val preloaded = HashMap<String, MediaItem>()
    /** the order they were asked in (the preload manager buffers the nearest to [preloadAt] first) */
    private val preloadRank = HashMap<String, Int>()
    private var preloadAt = 0
    /** the first Short, buffered while Home shows ([PlayOptions.standby]): kept through other videos until played */
    private var standbyId: String? = null

    private var stream: Stream? = null
    private var opts = PlayOptions()
    private var caption: Caption? = null
    private var translateTo: String? = null
    /** the subtitle track inside the media item (shown or not): toggling it never reloads the video */
    private var loadedCaption: Caption? = null
    private var loadedTranslate: String? = null
    /** a car is connected (Android Auto): no picture is loaded */
    private var car = false
    /** the view on screen, for [frame] */
    private var view: PlayerView? = null
    private var zoomed = false
    override fun setZoom(on: Boolean) {
        zoomed = on
        view?.resizeMode = if (on) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
    /** the captions, drawn by a view of ours over the video in place of the PlayerView's own (see [youTubeLook]) */
    private var captions: SubtitleView? = null

    /** codec families this phone decodes in hardware, best first */
    private val codecs: List<String> by lazy {
        val hw = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && isHardware(it) }
            .flatMap { it.supportedTypes.toList() }.map { it.lowercase() }.toSet()
        buildList {
            // a weak device decodes AV1 and VP9 in hardware on paper, yet stutters on them (#99): H.264 first there
            if (weak) add("h264")
            if ("video/av01" in hw) add("av1")
            if ("video/x-vnd.on2.vp9" in hw) add("vp9")
            add("h264")
            add("vp9"); add("av1")
        }.distinct()
    }

    private val decoders by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }

    /** the screen in pixels (a TV's panel, not its smaller menu resolution) */
    private val screen by lazy { Util.getCurrentDisplayModeSize(ctx) }

    /**
     * For a TV: whether the screen shows more than the size below and a hardware decoder takes this size at this
     * frame rate. Some TVs freeze outright on 8K (or 8K at 60) rather than fail, and software decoding 4K stutters on them.
     */
    private fun decodes(f: Format): Boolean {
        val type = when (f.codecFamily) { "av1" -> "video/av01"; "vp9" -> "video/x-vnd.on2.vp9"; "h264" -> "video/avc"; else -> return true }
        if (f.width <= 0 || f.height <= 0) return true
        // the short sides: a 4096x2160 film still counts as 4K, a vertical video by its width
        if (screen.x > 0 && screen.y > 0 && minOf(f.width, f.height) > minOf(screen.x, screen.y)) return false
        return decoders.any { c ->
            isHardware(c) && type in c.supportedTypes.map { it.lowercase() } &&
                runCatching {
                    val v = c.getCapabilitiesForType(type).videoCapabilities ?: return@runCatching true
                    if (f.fps > 0) v.areSizeAndRateSupported(f.width, f.height, f.fps.toDouble()) else v.isSizeSupported(f.width, f.height)
                }.getOrDefault(true)
        }
    }

    /** isHardwareAccelerated is Android 10+; before that, the software decoders are the ones named OMX.google.* / c2.android.* */
    private fun isHardware(c: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) c.isHardwareAccelerated
        else c.name.lowercase().let { !it.startsWith("omx.google.") && !it.startsWith("c2.android.") && !it.contains(".sw.") }

    /** frames dropped since the video started (Stats for nerds) */
    private var dropped = 0
    /** the video whose sound went to the E2E log */
    private var audioLogged: String? = null
    private var refreshedId: String? = null
    private var refreshedAt = 0L

    // before init: init hands it to Perks and the analytics listener
    private val fx by lazy { Fx() }

    init {
        exo.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = sync()
            override fun onCues(cueGroup: CueGroup) { captions?.setCues(placed(cueGroup.cues)) }
            // the new video's first frame is on the surface: the thumbnail over it (PictureCover) can go
            override fun onRenderedFirstFrame() { if (st.value.awaitingPicture) st.update { it.copy(awaitingPicture = false) } }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                // the E2E log: the sound picked (as iOS: its language, YouTube's name for it, saved or streamed)
                val s = stream ?: return
                if (audioLogged == s.id) return
                val a = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.length > 0 }
                val sel = a.firstOrNull { it.isSelected }?.getTrackFormat(0) ?: return
                audioLogged = s.id
                app.tubeless.ui.E2E.log("audio_pick", "videoId" to s.id, "lang" to (sel.language ?: ""), "name" to (sel.label ?: ""),
                    "offline" to (s.client == "offline"), "choices" to a.size)
            }
            override fun onPlayerError(error: PlaybackException) {
                st.update { it.copy(error = error.message ?: error.errorCodeName) }
                // stream URLs expire after a few hours: fetch fresh ones and carry on
                val s = stream ?: return
                // once per video and few minutes: links refused again right away (a TV answer whose start ad
                // still holds them, a blocked address) would otherwise load, fail and load again for ever (#101)
                val now = android.os.SystemClock.elapsedRealtime()
                if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && (refreshedId != s.id || now - refreshedAt > 180_000L)) {
                    refreshedId = s.id; refreshedAt = now
                    val pos = exo.currentPosition
                    scope.launch {
                        runCatching { YouTube.stream(s.id) }.onSuccess { fresh ->
                            if (stream?.id == s.id) load(fresh, opts.copy(startMs = pos))
                        }
                    }
                }
            }
        })
        exo.addAnalyticsListener(object : AnalyticsListener {
            // a new audio session: the sound effects move onto it
            override fun onAudioSessionIdChanged(t: AnalyticsListener.EventTime, audioSessionId: Int) = fx.rebuild()
            override fun onDroppedVideoFrames(t: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) { dropped += droppedFrames }
            // YouTube often turns down its machine translations (HTTP 429): then the track as it is
            override fun onLoadError(t: AnalyticsListener.EventTime, info: LoadEventInfo, data: MediaLoadData, error: IOException, wasCanceled: Boolean) {
                // side-loaded subtitles load as a plain file (track type unknown): tell them by the address
                val c = loadedCaption ?: return
                if (loadedTranslate == null || info.dataSpec.uri.toString() != YouTube.captionUrl(c, loadedTranslate)) return
                caption?.let { setCaptions(it, null) }
            }
        })
        app.tubeless.ui.Perks.fx = fx
        scope.launch {
            while (true) {
                if (exo.isPlaying || exo.isLoading) sync()
                delay(500)
            }
        }
    }

    /**
     * S5's sound perks on the player's audio session: Stable volume = LoudnessEnhancer (gain with its
     * own peak limiter, so quiet parts come up and loud ones are held), Voice boost = the speech band
     * lifted and low rumble lowered on the system Equalizer; Skip silence = ExoPlayer's own.
     */

    private inner class Fx : app.tubeless.ui.AudioFx {
        override val canSkipSilence get() = true
        private var loud: android.media.audiofx.LoudnessEnhancer? = null
        private var eq: android.media.audiofx.Equalizer? = null
        private var session = C.AUDIO_SESSION_ID_UNSET
        private var stable = false
        private var voice = false

        override fun apply(stable: Boolean, voice: Boolean) { this.stable = stable; this.voice = voice; rebuild() }

        fun rebuild() {
            val id = exo.audioSessionId
            if (id != session) {
                runCatching { loud?.release() }; runCatching { eq?.release() }
                loud = null; eq = null; session = id
            }
            if (id == C.AUDIO_SESSION_ID_UNSET) return
            runCatching {
                if (stable || voice) {
                    val l = loud ?: android.media.audiofx.LoudnessEnhancer(id).also { loud = it }
                    l.setTargetGain(if (stable) 600 else 300)      // millibels
                    l.enabled = true
                } else loud?.enabled = false
            }
            runCatching {
                if (voice) {
                    val e = eq ?: android.media.audiofx.Equalizer(0, id).also { eq = it }
                    val range = e.bandLevelRange
                    for (b in 0 until e.numberOfBands) {
                        val hz = e.getCenterFreq(b.toShort()) / 1000
                        val mb = when { hz < 250 -> -400; hz < 1000 -> 0; hz < 5000 -> 500; else -> 150 }
                        e.setBandLevel(b.toShort(), mb.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
                    }
                    e.enabled = true
                } else eq?.enabled = false
            }
        }

        override fun setSkipSilence(on: Boolean) { exo.skipSilenceEnabled = on }
    }

    private fun sync() {
        val heights = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { g -> (0 until g.length).map { g.getTrackFormat(it).height } }.filter { it > 0 }.distinct().sorted()
        val pinned = exo.trackSelectionParameters.minVideoHeight.takeIf { it > 0 && it != Int.MAX_VALUE } ?: 0
        // one adaptation set per container and language (see Dash): one entry per language
        val audio = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.length > 0 }
        val languages = audio.mapNotNull { g -> g.getTrackFormat(0).let { f -> f.language?.let { l -> l to (f.label ?: l) } } }.distinctBy { it.first }
        val playingLang = audio.firstOrNull { it.isSelected }?.getTrackFormat(0)?.language
        // what is on screen now (QUALITY): the format the player is rendering; Dash names each representation by its itag
        val vf = exo.videoFormat
        val pos = exo.currentPosition
        st.update {
            it.copy(
                videoId = stream?.id,
                playing = exo.isPlaying,
                buffering = exo.playbackState == Player.STATE_BUFFERING,
                positionMs = exo.currentPosition.coerceAtLeast(0),
                durationMs = exo.duration.takeIf { d -> d != C.TIME_UNSET } ?: 0,
                bufferedMs = exo.bufferedPosition.coerceAtLeast(0),
                ended = exo.playbackState == Player.STATE_ENDED,
                heights = heights,
                height = pinned,
                speed = exo.playbackParameters.speed,
                captions = caption,
                captionsTranslated = translateTo.takeIf { caption != null },
                audioTracks = languages,
                audioTrack = playingLang,
                error = if (exo.playerError == null) null else it.error,
                nowHeight = vf?.height?.takeIf { h -> h > 0 } ?: 0,
                nowFps = vf?.frameRate?.takeIf { f -> f > 0 }?.let { f -> kotlin.math.round(f).toInt() } ?: 0,
                nowItag = vf?.id?.toIntOrNull() ?: 0,
                nowCodec = vf?.codecs?.let { c -> app.tubeless.engine.Format(0, "", "", c).codecFamily } ?: "",
                nowKbps = vf?.bitrate?.takeIf { b -> b > 0 }?.let { b -> b / 1000 } ?: 0,
                dropped = if (stream == null) -1 else dropped,
                // should the first-frame call never come (a surface that isn't drawn), once the picture has clearly moved
                awaitingPicture = it.awaitingPicture && !(exo.isPlaying && pos > startedFrom + 1_500),
            )
        }
    }

    override fun load(s: Stream, o: PlayOptions) {
        // the language Playback chose (the original, or a dub in yours: AudioPick.preferred); the same video again (fresh stream URLs) keeps its own
        val audioLang = o.audioLang ?: exo.trackSelectionParameters.preferredAudioLanguages.firstOrNull()?.takeIf { stream?.id == s.id }
        // another video on the surface: its old frame stays covered by the new one's thumbnail until the first frame (iOS does the same)
        val other = stream?.id != s.id
        stream = s
        opts = o
        caption = o.captions
        translateTo = if (o.captions != null && o.captionLang != null && o.captions.lang.substringBefore('-') != o.captionLang) o.captionLang else null
        loadedCaption = caption ?: o.standbyCaption
        loadedTranslate = if (caption != null) translateTo else o.standbyTranslate
        dropped = 0
        startedFrom = o.startMs
        if (other) audioLogged = null
        st.value = PlayerState(videoId = s.id, buffering = true, speed = o.speed, captions = caption, captionsTranslated = translateTo,
            awaitingPicture = other && !car && !o.audioOnly)
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setMinVideoSize(0, 0)
            .setMaxVideoSize(Int.MAX_VALUE, o.maxHeight)
            .setPreferredAudioLanguage(audioLang)      // null: the original track (the manifest's "main" one)
            .setPreferredTextLanguage(caption?.lang)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, caption == null)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, car || o.audioOnly)
            .build()
        // a Short buffered ahead (preload) plays from what it has: its first frame comes at once
        val pre = preloaded[s.id]?.takeIf { loadedCaption == null && !car && !o.audioOnly }?.let { preloads.getMediaSource(it) }
        if (s.id == standbyId) standbyId = null
        if (pre != null) {
            exo.setMediaSource(pre, o.startMs)
            preloadAt = preloadRank[s.id] ?: preloadAt
            preloads.setCurrentPlayingIndex(preloadAt)
            preloads.invalidate()
        } else exo.setMediaItem(item(s), o.startMs)
        if (s.client == "offline") app.tubeless.ui.E2E.log("player_item", "videoId" to s.id, "scheme" to "file",
            "file" to (s.video.firstOrNull()?.url ?: "").substringAfterLast('/'))
        app.tubeless.ui.E2E.log("player_load", "videoId" to s.id, "preloaded" to (pre != null))
        exo.repeatMode = if (o.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        exo.playbackParameters = PlaybackParameters(o.speed)
        exo.prepare()
        exo.playWhenReady = o.autoplay
    }

    private var startedFrom = 0L
    private val lowRam by lazy { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice }

    override fun preload(s: Stream, o: PlayOptions) {
        // a TV or a low-RAM phone keeps one video in memory at a time; a live stream or a car has nothing to gain.
        // (Not [weak] as such: a 192-256 MB app heap is common on phones, and 3 s of three Shorts is a few MB.)
        if (tv || lowRam || car || s.live || s.video.isEmpty()) return
        if (o.standby) {
            standbyId?.takeIf { it != s.id }?.let { old -> preloaded.remove(old)?.let { preloads.remove(it) }; preloadRank.remove(old) }
            standbyId = s.id
        }
        if (s.id in preloaded || s.id == stream?.id) return
        // the preload picks the tracks the player will: the same height cap and sound
        preloadSelector?.let { sel ->
            sel.setParameters(sel.buildUponParameters().setMaxVideoSize(Int.MAX_VALUE, o.maxHeight).setPreferredAudioLanguage(o.audioLang))
        }
        val m = item(s, o, null, null)
        preloaded[s.id] = m
        preloadRank[s.id] = ++preloadAt
        preloads.add(m, preloadAt)
        preloads.invalidate()
        app.tubeless.ui.E2E.log("preload", "videoId" to s.id, "standby" to o.standby)
    }

    override fun trimPreloads(keep: Collection<String>) {
        for (id in preloaded.keys.toList()) if (id !in keep && id != standbyId && id != stream?.id) {
            preloaded.remove(id)?.let { preloads.remove(it) }
            preloadRank.remove(id)
        }
    }

    private fun item(s: Stream): MediaItem = item(s, opts, loadedCaption, loadedTranslate)

    private fun item(s: Stream, opts: PlayOptions, loadedCaption: Caption?, loadedTranslate: String?): MediaItem {
        val b = MediaItem.Builder().setMediaId(s.id)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(opts.title.ifEmpty { s.title }).setArtist(opts.artist.ifEmpty { s.author })
                    .setArtworkUri(opts.artwork.takeIf { it.isNotEmpty() }?.let(Uri::parse)).build(),
            )
        if (s.live || s.video.isEmpty()) {
            b.setUri(s.hls).setMimeType(MimeTypes.APPLICATION_M3U8)
            // close to the edge: 8 s behind it (two segments), and a little faster or slower to stay there
            if (s.live) b.setLiveConfiguration(MediaItem.LiveConfiguration.Builder()
                .setTargetOffsetMs(8_000).setMinOffsetMs(5_000).setMinPlaybackSpeed(0.97f).setMaxPlaybackSpeed(1.03f).build())
        } else {
            // the codec chosen in Settings first, then the best this phone decodes
            val order = if (opts.codec.isNotEmpty()) listOf(opts.codec) + codecs else codecs
            val mpd = if (!tv) Dash.manifest(s, order) else {
                // on a TV the codec that reaches the highest quality there first (say VP9 at 4K over AV1 that stops at 1080p)
                val best = if (opts.codec.isNotEmpty()) order else codecs.sortedByDescending { c -> s.video.filter { it.codecFamily == c && it.indexRange != null && decodes(it) }.maxOfOrNull { it.height } ?: 0 }
                Dash.manifest(s, best, plays = ::decodes)
            }
            b.setUri("data:application/dash+xml;base64," + Base64.encodeToString(mpd.toByteArray(), Base64.NO_WRAP))
                .setMimeType(MimeTypes.APPLICATION_MPD)
        }
        loadedCaption?.let { c ->
            b.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(YouTube.captionUrl(c, loadedTranslate)))
                        .setMimeType(MimeTypes.TEXT_VTT).setLanguage(c.lang).setLabel(c.name)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build(),
                ),
            )
        }
        return b.build()
    }

    override fun play() { if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0); exo.play() }
    override fun pause() = exo.pause()
    override fun seekTo(ms: Long) = exo.seekTo(ms)

    override fun setSpeed(x: Float) {
        exo.playbackParameters = PlaybackParameters(x); sync()
    }

    override fun setHeight(h: Int) {
        val p: TrackSelectionParameters.Builder = exo.trackSelectionParameters.buildUpon()
        if (h <= 0) p.setMinVideoSize(0, 0).setMaxVideoSize(Int.MAX_VALUE, opts.maxHeight)
        else p.setMinVideoSize(0, h).setMaxVideoSize(Int.MAX_VALUE, h)
        exo.trackSelectionParameters = p.build()
        sync()
    }

    override fun setCaptions(c: Caption?, translateTo: String?) {
        val s = stream ?: return
        caption = c
        this.translateTo = translateTo
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setPreferredTextLanguage(c?.lang ?: loadedCaption?.lang).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, c == null).build()
        // off, or back on with the track that is already loaded: just show or hide it
        if (c == null || (c == loadedCaption && translateTo == loadedTranslate)) { sync(); return }
        // another track: side-loaded subtitles are part of the media item, so rebuild it where we are
        loadedCaption = c
        loadedTranslate = translateTo
        val pos = exo.currentPosition
        val playing = exo.playWhenReady
        exo.setMediaItem(item(s), pos)
        exo.prepare()
        exo.playWhenReady = playing
        sync()
    }

    /** Android Auto: only the sound is loaded while a car is connected, as nothing shows the picture there */
    fun audioOnly(on: Boolean) {
        car = on
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, on || opts.audioOnly).build()
    }

    override fun setAudioTrack(lang: String) {
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(lang).build()
        sync()
    }

    /** the picture copied off the video surface at 32×18 (the copy scales it), then blurred: scaled up it is a soft wash of colour */
    override suspend fun frame(): ImageBitmap? {
        val surface = view?.videoSurfaceView ?: return null
        if (surface.width == 0 || surface.height == 0) return null
        val bmp = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
        val ok = runCatching {
            when (surface) {
                is SurfaceView -> surface.holder.surface.isValid && suspendCancellableCoroutine { c ->
                    PixelCopy.request(surface, bmp, { r -> c.resume(r == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
                }
                is TextureView -> surface.getBitmap(bmp) != null
                else -> false
            }
        }.getOrDefault(false)
        if (!ok) return null
        val w = bmp.width
        val h = bmp.height
        var px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        repeat(3) { px = blur(px, w, h, true); px = blur(px, w, h, false) }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp.asImageBitmap()
    }

    /** one pass of a box blur, across or down */
    private fun blur(src: IntArray, w: Int, h: Int, across: Boolean, r: Int = 2): IntArray {
        val out = IntArray(src.size)
        for (y in 0 until h) for (x in 0 until w) {
            var red = 0; var green = 0; var blue = 0
            for (d in -r..r) {
                val p = if (across) src[y * w + (x + d).coerceIn(0, w - 1)] else src[(y + d).coerceIn(0, h - 1) * w + x]
                red += p shr 16 and 0xff; green += p shr 8 and 0xff; blue += p and 0xff
            }
            val n = 2 * r + 1
            out[y * w + x] = (0xff shl 24) or (red / n shl 16) or (green / n shl 8) or (blue / n)
        }
        return out
    }

    /**
     * Captions as YouTube draws them: white on a see-through black box behind each line, a bit
     * larger than the phone's own caption style, and the video's colours and fonts left out.
     */
    private fun SubtitleView.youTubeLook() {
        // Settings → caption size, background (no box: an outline keeps them readable) and position (#54)
        val a = (capBg * 255 / 100).coerceIn(0, 255)
        setStyle(CaptionStyleCompat(android.graphics.Color.WHITE, (a shl 24) or 0x080808, android.graphics.Color.TRANSPARENT,
            if (a == 0) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE, android.graphics.Color.BLACK, null))
        setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.1f * capSize / 100f)
        setBottomPaddingFraction(if (capPos == 1) 0.2f else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
        setApplyEmbeddedStyles(false)
    }

    @Volatile private var capSize = 100
    @Volatile private var capBg = 75
    @Volatile private var capPos = 0

    override fun setCaptionStyle(size: Int, bg: Int, pos: Int) {
        capSize = size; capBg = bg; capPos = pos
        captions?.let { v -> v.post { v.youTubeLook(); v.setCues(placed(exo.currentCues.cues)) } }
    }

    /** the cues to show: centred, and with captions at the top stacked down from the top edge, one under the other */
    private fun placed(cues: List<Cue>): List<Cue> {
        if (capPos != 2) return cues.map(::centred)
        var line = 1
        return cues.map { c ->
            val n = c.text?.lines()?.size ?: 1
            centred(c).buildUpon().setLine(line.toFloat(), Cue.LINE_TYPE_NUMBER).setLineAnchor(Cue.ANCHOR_TYPE_START).build().also { line += n }
        }
    }

    /**
     * Placed as on YouTube. Auto-generated captions come pinned to the video's left edge
     * (align:start position:0%): the lines stay left-aligned but the block sits in the middle.
     * And WebVTT puts a caption on the very last line, half cut off by the edge: it goes a little
     * way up instead.
     */
    private fun centred(c: Cue): Cue {
        val b = c.buildUpon()
        if (c.position != Cue.DIMEN_UNSET || c.size != Cue.DIMEN_UNSET) b.setPosition(Cue.DIMEN_UNSET).setPositionAnchor(Cue.TYPE_UNSET).setSize(Cue.DIMEN_UNSET)
        if (c.lineType == Cue.LINE_TYPE_NUMBER && c.line < 0) b.setLine(Cue.DIMEN_UNSET, Cue.TYPE_UNSET)
        return b.build()
    }

    /** a feed card's muted autoplay (FeedPlay); the phone's own volume stays the system's */
    override fun setMuted(on: Boolean) {
        exo.volume = if (on) 0f else 1f
        st.update { it.copy(muted = on) }
    }

    override fun setLoop(on: Boolean) {
        exo.repeatMode = if (on) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    override fun stop() {
        exo.stop()
        exo.clearMediaItems()
        stream = null
        dropped = 0
        st.value = PlayerState()
    }

    @Composable
    override fun View(modifier: Modifier) {
        val s by state.collectAsState()
        AndroidView(
            factory = { c ->
                // Android 14+: a SurfaceView, which follows the page's moves and scale there (and is
                // the lighter one); older: a TextureView, as a SurfaceView would stay put while the
                // player folds into the mini player
                val made = if (android.os.Build.VERSION.SDK_INT >= 34) PlayerView(c)
                    else android.view.LayoutInflater.from(c).inflate(R.layout.player_texture, null) as PlayerView
                made.apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setShowSubtitleButton(true)
                    setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)   // the thumbnail shows until the first frame
                    resizeMode = if (zoomed) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    player = exo
                    subtitleView?.visibility = View.GONE
                    val subs = SubtitleView(c).apply {
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        youTubeLook()
                        setCues(placed(exo.currentCues.cues))
                    }
                    overlayFrameLayout?.addView(subs)
                    captions = subs
                }.also { view = it }
            },
            update = { v ->
                // the controls are drawn in Compose (PlayerControls.kt), the same on every screen
                v.useController = false
                if (v.player !== exo) v.player = exo
                v.keepScreenOn = s.playing
            },
            onRelease = { v ->
                v.player = null
                if (view === v) { view = null; captions = null }
            },
            modifier = modifier,
        )
    }
}
