package app.tubeless.ui

import app.tubeless.engine.AudioPick
import app.tubeless.engine.YouTube
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import app.tubeless.engine.SponsorBlock
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.layout.requiredHeight
import kotlin.math.abs
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import app.tubeless.engine.Sys
import app.tubeless.engine.Video
import androidx.compose.foundation.text.selection.SelectionContainer
import kotlin.math.pow
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.clip
import app.tubeless.rec.Learn
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * The video with its controls, drawn in Compose on both platforms.
 * Touch: tap to show or hide, double-tap a side to jump 10 seconds, big centre buttons, a sheet for settings.
 * Mouse: the controls appear while the pointer moves, click plays or pauses, double-click is full screen,
 * and the bottom bar has volume and a settings menu, like YouTube on a computer.
 */
@Composable
fun VideoArea(app: AppState, modifier: Modifier = Modifier, fullscreen: Boolean = false, sideGestures: Boolean = false, controls: Boolean = true) {
    Box(modifier.background(Color.Black)) {
        // the desktop's picture-in-picture window has the picture now: a note where it was, as on YouTube
        if (Perks.pipOpen) PipNote(app) else {
            app.player.View(Modifier.fillMaxSize())
            PictureCover(app, spinner = !controls)
            if (controls) Controls(app, fullscreen, sideGestures)
        }
    }
}

/**
 * Over the player's picture from a video's load until its first frame is drawn: its thumbnail on black, so the frame the
 * player's surface still holds from the last video never shows (the controls draw the spinner over it, or [spinner]).
 */
@Composable
fun BoxScope.PictureCover(app: AppState, spinner: Boolean = false) {
    val st by app.player.state.collectAsState()
    if (!st.awaitingPicture || st.error != null) return
    val v = app.playback.video?.takeIf { it.id == st.videoId }
    Box(Modifier.matchParentSize().background(Color.Black)) {
        if (v != null && !app.store.settings.value.hideThumbs) Img(v.thumbHigh, Modifier.fillMaxSize())
        if (spinner) CircularProgressIndicator(Modifier.align(Alignment.Center).size(48.dp), color = Color.White, strokeWidth = 3.dp)
    }
}

/** < and > (and ? for the shortcuts) by the character typed, whatever the keyboard layout (and AltGr) puts it on. True when it was one. */
fun playerSpeedChar(app: AppState, ch: Int): Boolean {
    val st = app.player.state.value
    if (st.videoId == null) return false
    when (ch) {
        '?'.code -> { Perks.shortcuts = !Perks.shortcuts; return true }
        // + and - : caption size, as on YouTube
        '+'.code, '-'.code -> { captionSize(app, if (ch == '+'.code) 1 else -1); return true }
    }
    val d = when (ch) { '<'.code -> -1; '>'.code -> 1; else -> return false }
    speedStep(app, d)
    return true
}

/** the next speed of [SPEEDS] up or down ([d]), as < and > do */
fun speedStep(app: AppState, d: Int) {
    val sp = app.player.state.value.speed
    val x = if (d > 0) SPEEDS.firstOrNull { it > sp + 0.01f } ?: SPEEDS.last() else SPEEDS.lastOrNull { it < sp - 0.01f } ?: SPEEDS.first()
    app.playback.setSpeed(x); app.toast(speedName(x))
}

/** "Normal", "1.25x", "3x" */
fun speedName(x: Float): String = if (abs(x - 1f) < 0.001f) tr("Normal") else speedText(x)

fun speedText(x: Float): String {
    val c = kotlin.math.round(x * 100).toInt()
    val whole = c / 100; val frac = c % 100
    return when { frac == 0 -> "${whole}x"; frac % 10 == 0 -> "$whole.${frac / 10}x"; else -> "$whole.${frac.toString().padStart(2, '0')}x" }
}

/** captions a step bigger or smaller (Settings → caption size), the + and - keys */
private fun captionSize(app: AppState, d: Int) {
    val steps = listOf(50, 75, 100, 125, 150, 200, 250, 300)
    val now = app.store.settings.value.captionSize
    val i = steps.indexOfFirst { it >= now }.let { if (it < 0) steps.size - 1 else it }
    val n = steps[(i + d).coerceIn(0, steps.size - 1)]
    app.store.settings.update { it.copy(captionSize = n) }
    app.toast(tr("Caption size") + " $n%")
}

/** Option+← / Option+→ (Alt on Windows and Linux): the chapter before or after; false without chapters */
fun playerChapterKey(app: AppState, next: Boolean): Boolean {
    if (app.player.state.value.videoId == null) return false
    return app.playback.chapterStep(if (next) 1 else -1)
}

/** Keyboard shortcuts while a video is on screen (YouTube's). True when the key was used. */
fun playerKey(app: AppState, key: Key, shift: Boolean = false): Boolean {
    val player = app.player
    val st = player.state.value
    if (st.videoId == null) return false
    fun seekBy(sec: Int) = player.seekTo((st.positionMs + sec * 1000L).coerceIn(0, maxOf(0, st.durationMs - 500)))
    fun volumeBy(d: Float) {
        val v = (st.volume + d).coerceIn(0f, 1f)
        player.setVolume(v); player.setMuted(false)
        // a TV's volume while casting is the TV's own, not the one this device remembers
        if (app.casting.link == null) app.store.settings.update { it.copy(volume = v) }
    }
    fun speedStep(d: Int) = speedStep(app, d)
    // a frame back or on (paused, as YouTube's , and .)
    fun frameStep(d: Int) {
        val fps = app.playback.stream?.video?.firstOrNull { it.height == st.height || st.height == 0 }?.fps?.takeIf { it > 0 } ?: 30
        if (st.playing) player.pause()
        player.seekTo((st.positionMs + d * 1000L / fps).coerceIn(0, maxOf(0, st.durationMs - 100)))
    }
    if (shift) when (key) {
        // YouTube's: Shift+N the next video, Shift+P the one before, < and > the speed
        Key.N -> { if (app.playback.next != null || app.playback.music) app.playback.skipNext() else return false; return true }
        Key.P -> { app.playback.previous(); return true }
        Key.Comma -> { speedStep(-1); return true }
        Key.Period -> { speedStep(1); return true }
        Key.Slash -> { Perks.shortcuts = !Perks.shortcuts; return true }
        Key.Equals -> { captionSize(app, 1); return true }
        else -> {}
    }
    when (key) {
        Key.C -> toggleCaptions(app, st)
        // 1 to 9: that tenth of the video
        Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine -> {
            val n = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine).indexOf(key) + 1
            if (st.durationMs <= 0) return false
            player.seekTo(st.durationMs * n / 10)
        }
        Key.MediaPrevious -> app.playback.previous()
        Key.Spacebar, Key.K -> if (st.playing) player.pause() else player.play()
        Key.DirectionLeft -> seekBy(-5)
        Key.DirectionRight -> { seekBy(5); JumpAhead.prompt(app) }
        Key.J -> seekBy(-10)
        Key.L -> { seekBy(10); JumpAhead.prompt(app) }
        // paused: a frame back or on
        Key.Comma -> frameStep(-1)
        Key.Period -> frameStep(1)
        Key.MoveEnd -> if (st.durationMs > 0) player.seekTo(maxOf(0, st.durationMs - 500)) else return false
        Key.Minus, Key.NumPadSubtract -> captionSize(app, -1)
        Key.NumPadAdd -> captionSize(app, 1)
        // the mini player (YouTube's i): the watch page folds away while the video plays on
        Key.I -> if (app.current is Screen.Watch && !app.fullscreen) app.back(hooks = false) else return false
        // picture in picture where there is one (the desktop's window)
        Key.P -> if (app.platform.canPip) app.platform.startPip() else return false
        Key.Escape -> if (Perks.shortcuts) Perks.shortcuts = false else return false
        Key.F -> app.setFull(!app.fullscreen)
        Key.M -> if (player.hasVolume) player.setMuted(!st.muted) else return false
        Key.DirectionUp -> if (player.hasVolume) volumeBy(0.05f) else return false
        Key.DirectionDown -> if (player.hasVolume) volumeBy(-0.05f) else return false
        Key.Home, Key.Zero -> player.seekTo(0)
        // media keys (TV remotes, keyboards)
        Key.MediaPlayPause -> if (st.playing) player.pause() else player.play()
        Key.MediaPlay -> player.play()
        Key.MediaPause -> player.pause()
        Key.MediaFastForward -> seekBy(10)
        Key.MediaRewind -> seekBy(-10)
        Key.MediaNext -> if (app.playback.next != null) app.playback.skipNext() else return false
        else -> return false
    }
    return true
}

/** the speeds < and > step through (the menu's slider goes in 0.05 steps): 0.25x to 4x, none behind a paywall */
val SPEEDS = (1..16).map { it * 0.25f }
const val MIN_SPEED = 0.25f
const val MAX_SPEED = 4f

/** brightness the swipe works in (what the eye sees, gamma 2.2) and the screen's own value */
private fun perceived(b: Float) = b.coerceIn(0f, 1f).toDouble().pow(1 / 2.2).toFloat()
private fun actual(p: Float) = p.coerceIn(0f, 1f).toDouble().pow(2.2).toFloat().coerceAtLeast(0.004f)

@Composable
private fun Controls(app: AppState, fullscreen: Boolean, sideGestures: Boolean) {
    val touch = app.platform.touch
    val player = app.player
    val real by player.state.collectAsState()
    // fresh links on their way after the player failed: loading, not stopped
    val st = if (app.playback.refreshing) real.copy(buffering = true, error = null) else real
    var shown by remember { mutableStateOf(true) }
    var poke by remember { mutableIntStateOf(0) }          // any touch or mouse move restarts the hide timer
    var dragging by remember { mutableStateOf<Float?>(null) }
    var jump by remember { mutableStateOf<Pair<Int, Int>?>(null) }   // side (-1/1), seconds
    // where the last of a run of double-tap jumps was tapped, and a count that restarts its ripple
    var jumpAt by remember { mutableStateOf(Offset.Zero) }
    var jumpTick by remember { mutableIntStateOf(0) }
    // held down: playing at twice the speed until let go (the speed it had before)
    var fast by remember { mutableStateOf<Float?>(null) }
    var settings by remember { mutableStateOf(false) }
    // the list of chapters: kept here, as the buttons that open it go away with the controls (and took it along)
    var chapters by remember { mutableStateOf(false) }
    // a sideways swipe over the picture: where it will land and how far that is from where it started
    var scrub by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    // a click on the picture (mouse): the new state's icon swells in the middle and fades, as YouTube's
    var bezelTick by remember { mutableIntStateOf(0) }
    var bezelPlay by remember { mutableStateOf(false) }
    var gesture by remember { mutableStateOf<Pair<String, Float>?>(null) }   // "brightness"/"volume", level
    // TV: the video itself holds the remote's focus (OK, left/right); up or down moves it onto the buttons
    val tv = app.platform.tv
    val videoFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    var toBar by remember { mutableStateOf(false) }
    var inBar by remember { mutableStateOf(false) }
    var eatBack by remember { mutableStateOf(false) }
    // read inside the pointer loops, which outlive the composition they started in
    val playingNow by rememberUpdatedState(st.playing)
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val settingsNow by rememberUpdatedState(settings)

    LaunchedEffect(shown, poke, st.playing, dragging, settings, chapters) {
        if (shown && st.playing && dragging == null && !settings && !chapters) {
            delay(if (touch) 3000 else 2500)
            shown = false
        }
    }
    LaunchedEffect(jumpTick) {
        if (jump != null) { delay(800); jump = null }
    }
    if (tv) {
        LaunchedEffect(Unit) { runCatching { videoFocus.requestFocus() } }
        // the buttons fade away: the focus goes back to the video instead of getting lost
        LaunchedEffect(shown) { if (!shown) { inBar = false; runCatching { videoFocus.requestFocus() } } }
        // the buttons may still be fading in: keep asking until the focus is on them
        LaunchedEffect(toBar, shown) {
            if (toBar && shown) {
                for (i in 0 until 10) {
                    delay(60)
                    if (inBar) break
                    runCatching { playFocus.requestFocus() }
                }
                toBar = false
            }
        }
    }

    fun seekBy(sec: Int) {
        val to = (st.positionMs + sec * 1000L).coerceIn(0, maxOf(0, st.durationMs - 500))
        player.seekTo(to)
    }

    fun toggle() { if (st.playing) player.pause() else player.play() }

    /** the remote while the video has the focus; false lets the key move the focus instead */
    fun remote(key: Key): Boolean {
        when (key) {
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> when {
                !fullscreen -> app.setFull(true)
                st.ended -> if (app.playback.next != null) app.playback.skipNext() else { player.seekTo(0); player.play() }
                else -> toggle()
            }
            Key.DirectionLeft, Key.DirectionRight -> {
                if (!fullscreen) return false
                val side = if (key == Key.DirectionLeft) -1 else 1
                seekBy(side * 10)
                jump = side to ((if (jump?.first == side) jump!!.second else 0) + 10)
                jumpTick++
            }
            // down always goes to the buttons (settings, full screen), also in the small player on the
            // watch page; from there down again leaves for the page. Up leaves the small player
            Key.DirectionDown -> toBar = true
            Key.DirectionUp -> if (fullscreen) toBar = true else return false
            else -> return playerKey(app, key)
        }
        shown = true; poke++
        return true
    }

    val blank = app.platform.blankPointer
    // Settings → gestures (#57); the mouse's double-click (full screen) stays
    val prefs by app.store.settings.state.collectAsState()
    val dtap = !touch || prefs.doubleTapSeek
    val swipe = prefs.swipeGestures
    // the mouse: on the outer box, so moving over the buttons counts too
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .let { if (blank != null && !shown && st.playing) it.pointerHoverIcon(blank) else it }
            // TV: any key brings the controls back; Back hides them first, then leaves
            .let {
                if (!tv) it else it.onPreviewKeyEvent { e ->
                    if (e.key == Key.Back) {
                        when {
                            e.type == KeyEventType.KeyDown && shown && st.playing && !settings -> { shown = false; eatBack = true; true }
                            e.type == KeyEventType.KeyUp && eatBack -> { eatBack = false; true }
                            else -> false
                        }
                    } else {
                        if (e.type == KeyEventType.KeyDown) { shown = true; poke++ }
                        false
                    }
                }
            }
            .pointerInput(touch) {
                if (touch) return@pointerInput
                awaitPointerEventScope {
                    // only a real move counts: hiding the pointer, and the controls fading in or out
                    // under a still pointer, send move, exit and enter events with the pointer where
                    // it was, which kept the controls up for good
                    var last: Offset? = null
                    while (true) {
                        val e = awaitPointerEvent()
                        val at = e.changes.firstOrNull()?.position
                        when (e.type) {
                            PointerEventType.Move, PointerEventType.Enter -> {
                                val moved = at == null || last == null || (at - last!!).getDistance() > 3f
                                if (at != null) last = at
                                if (moved) { shown = true; poke++ }
                            }
                            PointerEventType.Exit -> {
                                // a real exit: the pointer is outside the video now
                                val out = at == null || at.x < 0 || at.y < 0 || at.x >= size.width || at.y >= size.height
                                if (out) { last = null; if (playingNow && !settingsNow) shown = false }
                            }
                        }
                    }
                }
            },
    ) {
        val w = constraints.maxWidth.toFloat()
        // full screen on a phone: two fingers spread fill the screen with the picture, pinched fit it back
        var zoom by remember { mutableStateOf(false) }
        LaunchedEffect(fullscreen) { if (!fullscreen && zoom) { zoom = false } }
        LaunchedEffect(zoom) { player.setZoom(zoom) }
        var zoomNote by remember { mutableStateOf(0) }
        val pinchHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        // taps and clicks anywhere on the video
        Box(
            Modifier.fillMaxSize()
                .let { if (touch && fullscreen) it.pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var scale = 1f
                        var decided = false
                        do {
                            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            val fingers = e.changes.count { it.pressed }
                            if (fingers >= 2) {
                                scale *= e.calculateZoom()
                                e.changes.forEach { it.consume() }
                                if (!decided && (scale > 1.12f || scale < 0.88f)) {
                                    decided = true
                                    val want = scale > 1f
                                    if (want != zoom) { zoom = want; zoomNote++; pinchHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.GestureThresholdActivate) }
                                }
                            }
                        } while (e.changes.any { it.pressed })
                    }
                } else it }
                .let { if (tv) it.onKeyEvent { e -> e.type == KeyEventType.KeyDown && remote(e.key) }.focusRequester(videoFocus).focusable() else it }
                // swiped sideways: the whole width is a minute and a half (less in a short video), a tick
                // every five seconds; it jumps there when the finger lifts
                .pointerInput(touch, st.durationMs > 0, app.playback.video?.live == true) {
                    if (!touch || app.playback.video?.live == true) return@pointerInput
                    var base = 0L; var travel = 0f; var lastTick = 0L
                    detectHorizontalDragGestures(
                        onDragStart = {
                            base = player.state.value.positionMs; travel = 0f; lastTick = base
                            scrub = base to 0L
                        },
                        onDragEnd = {
                            scrub?.let { (to, by) -> if (by != 0L) player.seekTo(to) }
                            scrub = null
                        },
                        onDragCancel = { scrub = null },
                    ) { c, dx ->
                        c.consume()
                        val dur = player.state.value.durationMs
                        if (dur <= 0 || size.width <= 0) return@detectHorizontalDragGestures
                        val span = minOf(90_000L, dur)
                        travel += dx
                        val raw = base + (travel / size.width * span).toLong()
                        val to = raw.coerceIn(0L, maxOf(0L, dur - 500))
                        if (to != raw) travel = (to - base).toFloat() / span * size.width
                        val prev = scrub?.first ?: base
                        scrub = to to (to - base)
                        // crossing into another chapter: a firmer tick (YouTube's), else one every five seconds
                        val marks = app.playback.chapters
                        if (marks.size > 1 && marks.indexOfLast { it.startMs <= prev } != marks.indexOfLast { it.startMs <= to }) {
                            lastTick = to; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                        } else if (abs(to - lastTick) >= 5_000L) { lastTick = to; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentFrequentTick) }
                    }
                }
                .pointerInput(touch, st.durationMs, w, dtap) {
                    if (!touch) {
                        // the mouse, as YouTube's web player: a click plays or pauses, a double click is full
                        // screen, and a press held down plays at 2x until let go (Premium's)
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            if (down.type != androidx.compose.ui.input.pointer.PointerType.Mouse && down.type != androidx.compose.ui.input.pointer.PointerType.Touch) return@awaitEachGesture
                            val up = withTimeoutOrNull(450L) { waitForUpOrCancellation() }
                            if (up == null) {
                                val before = player.state.value.speed
                                val hold = Perks.prefs.holdSpeed
                                if (!playingNow || before >= hold) { waitForUpOrCancellation(); return@awaitEachGesture }
                                player.setSpeed(hold); fast = before; Perks.holding = true
                                E2E.log("hold_speed", "x" to hold)
                                try { waitForUpOrCancellation()?.consume() } finally { player.setSpeed(before); fast = null; Perks.holding = false }
                                return@awaitEachGesture
                            }
                            up.consume()
                            val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
                            if (second != null) { second.consume(); waitForUpOrCancellation()?.consume(); app.setFull(!fullscreen) }
                            else { bezelPlay = !playingNow; toggle(); bezelTick++ }
                        }
                        return@pointerInput
                    }
                    // as YouTube's app: a double tap on a side jumps 10 seconds, and each further tap
                    // on that side soon after jumps 10 more; held down, the video plays at 2x until let go
                    var runUntil = 0L
                    var runTo = -1L
                    fun sideOf(x: Float) = when {
                        x < w * 0.4f -> -1
                        x > w * 0.6f -> 1
                        else -> 0
                    }
                    fun jumpTo(side: Int, at: Offset, t: Long, more: Boolean) {
                        val s0 = player.state.value
                        val base = if (more && runTo >= 0) runTo else s0.positionMs
                        val to = (base + side * 10_000L).coerceIn(0, maxOf(0, s0.durationMs - 500))
                        player.seekTo(to)
                        runTo = to
                        runUntil = t + 700
                        jump = side to ((if (more && jump?.first == side) jump!!.second else 0) + 10)
                        jumpAt = at; jumpTick++
                        shown = false
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                        if (side > 0) JumpAhead.prompt(app)
                    }
                    fun single(o: Offset) {
                        if (app.store.settings.value.tapToPause && o.x in w * 0.25f..w * 0.75f) { toggle(); shown = true; poke++ }
                        else { shown = !shown; poke++ }
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val side = sideOf(down.position.x)
                        // in a run of jumps: the tap counts at once
                        if (dtap && side != 0 && jump?.first == side && down.uptimeMillis < runUntil) {
                            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                            up.consume()
                            jumpTo(side, up.position, up.uptimeMillis, more = true)
                            return@awaitEachGesture
                        }
                        var moved = false
                        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation().also { if (it == null) moved = true }
                        }
                        if (moved) return@awaitEachGesture
                        if (up == null) {
                            // held: 2x while the finger stays down (not when paused or already faster)
                            val before = player.state.value.speed
                            val hold = Perks.prefs.holdSpeed
                            if (!playingNow || before >= hold) return@awaitEachGesture
                            player.setSpeed(hold)
                            fast = before; Perks.holding = true
                            E2E.log("hold_speed", "x" to hold)
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            shown = false
                            try {
                                while (true) {
                                    val e = awaitPointerEvent()
                                    e.changes.forEach { if (it.pressed) it.consume() }
                                    if (e.changes.none { it.pressed }) break
                                }
                            } finally {
                                player.setSpeed(before)
                                fast = null; Perks.holding = false
                            }
                            return@awaitEachGesture
                        }
                        up.consume()
                        if (!dtap) { single(up.position); return@awaitEachGesture }
                        val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
                        if (second == null) { single(up.position); return@awaitEachGesture }
                        val s2 = sideOf(second.position.x)
                        if (s2 == 0) toggle() else jumpTo(s2, second.position, second.uptimeMillis, more = false)
                        waitForUpOrCancellation()?.consume()
                    }
                }
                // full screen on a phone: swipe up or down on the left for brightness, on the right for volume;
                // beside the comments on a tablet the same, on the outer thirds (the middle still
                // swipes the video down into the mini player)
                // full screen: swipe down in the middle to leave it (#64)
                .pointerInput(touch, fullscreen, sideGestures, swipe) {
                    if (!touch || !(fullscreen || (swipe && sideGestures))) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val x = down.position.x
                        val middle = x in size.width / 3f..size.width * 2f / 3f
                        if (fullscreen && (middle || !swipe)) {
                            val start = awaitVerticalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                            var pulled = 0f
                            verticalDrag(start.id) { c -> pulled += c.position.y - c.previousPosition.y; c.consume() }
                            if (pulled > 60.dp.toPx()) app.setFull(false)
                            return@awaitEachGesture
                        }
                        if (!swipe || (!fullscreen && middle)) return@awaitEachGesture
                        val kind = if (x < size.width / 2) "brightness" else "volume"
                        var level = (if (kind == "brightness") app.platform.brightness()?.let { perceived(it) } else app.platform.mediaVolume()) ?: return@awaitEachGesture
                        val start = awaitVerticalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                        val h = size.height * if (fullscreen) 0.8f else 1.2f
                        try {
                            verticalDrag(start.id) { c ->
                                level = (level - (c.position.y - c.previousPosition.y) / h).coerceIn(0f, 1f)
                                c.consume()
                                if (kind == "brightness") app.platform.setBrightness(actual(level)) else app.platform.setMediaVolume(level)
                                gesture = kind to level
                            }
                        } finally { gesture = null }
                    }
                },
        )
        // the level as a standing bar on the side away from the swiping thumb, so the hand does not
        // cover the number it is aiming for; it follows the finger on a spring and fades out
        var lastGesture by remember { mutableStateOf("volume" to 0f) }
        gesture?.let { lastGesture = it }
        AnimatedVisibility(gesture != null, enter = fadeIn(tween(Motion.SHORT)), exit = fadeOut(tween(Motion.MEDIUM)),
            modifier = Modifier.align(if (lastGesture.first == "brightness") Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 24.dp)) {
            LevelHud(lastGesture.first, lastGesture.second, tall = fullscreen)
        }
        // a double tap's jump, as YouTube's app shows it: a light half-moon on that side, a ripple
        // from the finger, arrows running the way of the jump and the seconds jumped so far
        jump?.let { (side, secs) -> JumpRipple(side, secs, jumpAt, jumpTick, w) }
        if (bezelTick > 0) {
            val grow = remember { androidx.compose.animation.core.Animatable(1f) }
            LaunchedEffect(bezelTick) { grow.snapTo(0f); grow.animateTo(1f, tween(520, easing = androidx.compose.animation.core.LinearOutSlowInEasing)) }
            if (grow.value < 1f) Box(
                Modifier.align(Alignment.Center).size(64.dp)
                    .graphicsLayer { val k = grow.value; alpha = 1f - k; scaleX = 1f + 0.5f * k; scaleY = 1f + 0.5f * k }
                    .clip(CircleShape).background(Color(0x66000000)),
                contentAlignment = Alignment.Center,
            ) { Icon(if (bezelPlay) Sym.PlayArrow.fill else Sym.Pause.fill, null, tint = Color.White, modifier = Modifier.size(40.dp)) }
        }
        // the seek swipe's read-out in the middle of the picture
        var lastScrub by remember { mutableStateOf(0L to 0L) }
        scrub?.let { lastScrub = it }
        AnimatedVisibility(scrub != null, enter = fadeIn(tween(Motion.SHORT)) + androidx.compose.animation.scaleIn(initialScale = 0.92f),
            exit = fadeOut(tween(Motion.SHORT)) + androidx.compose.animation.scaleOut(targetScale = 0.94f), modifier = Modifier.align(Alignment.Center)) {
            val (to, by) = lastScrub
            Column(Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0x8F000000)).padding(horizontal = 22.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(durationMs(to), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text((if (by < 0) "-" else "+") + durationMs(abs(by)), color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                val ch = app.playback.chapters.takeIf { it.size > 1 }?.lastOrNull { it.startMs <= to }?.title.orEmpty()
                if (ch.isNotEmpty()) Text("• $ch", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp).widthIn(max = 220.dp))
            }
        }
        // held down: "2x" at the top while the finger stays
        AnimatedVisibility(fast != null, enter = fadeIn(tween(Motion.SHORT)), exit = fadeOut(tween(Motion.SHORT)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp)) {
            Row(
                Modifier.background(Color(0x99000000), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(speedText(Perks.prefs.holdSpeed), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Arrows(1, Modifier.padding(start = 6.dp).size(width = 22.dp, height = 10.dp))
            }
        }
        if (st.buffering && (!shown || !touch)) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(48.dp), color = Color.White, strokeWidth = 3.dp)
        }
        AnimatedVisibility(shown || st.ended || !st.playing && !touch, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            if (touch) TouchOverlay(app, st, fullscreen, dragging, { dragging = it; poke++ }, { dragging = null }, ::seekBy, { poke++ }, { settings = true }, { chapters = true })
            else MouseOverlay(app, st, fullscreen, dragging, { dragging = it; poke++ }, { dragging = null }, settings, { settings = it; poke++ }, { chapters = true }, playFocus.takeIf { tv }) { inBar = it }
        }
        if (chapters) ChaptersSheet(app) { chapters = false }
        SponsorPill(app, lifted = shown || st.ended || !st.playing)
        DubPill(app, st, shown = shown || !st.playing)
        JumpAheadPill(app, lifted = shown || st.ended || !st.playing)
        if (Perks.shortcuts) ShortcutsCard()
        if (zoomNote > 0) {
            var showNote by remember { mutableStateOf(false) }
            LaunchedEffect(zoomNote) { showNote = true; delay(1100); showNote = false }
            androidx.compose.animation.AnimatedVisibility(showNote, enter = fadeIn(tween(Motion.SHORT)), exit = fadeOut(tween(Motion.MEDIUM)), modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp)) {
                Text(tr(if (zoom) "Zoomed to fill" else "Original size"), color = Color.White, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x99000000)).padding(horizontal = 14.dp, vertical = 6.dp))
            }
        }
        // ended with a suggestion next: it is counted down, and can be stopped or started now
        LaunchedEffect(st.ended) { if (!st.ended) app.playback.cancelUpNext() }
        val upNext = app.playback.upNext
        androidx.compose.animation.AnimatedVisibility(upNext != null, enter = fadeIn(tween(Motion.SHORT)), exit = fadeOut(tween(Motion.SHORT)), modifier = Modifier.fillMaxSize()) {
            var held by remember { mutableStateOf<Video?>(null) }
            if (upNext != null) held = upNext
            held?.let { UpNextCard(app, it, fullscreen) }
        }
        // a thin progress line while the controls are hidden (not in full screen)
        if (!shown && !fullscreen && st.durationMs > 0 && st.playing) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).background(Color(0x55FFFFFF))) {
                Box(Modifier.fillMaxWidth((st.positionMs.toFloat() / st.durationMs).coerceIn(0f, 1f)).height(2.dp).background(Red))
            }
        }
    }
    if (touch && settings) {
        // opened all the way and scrolling: a phone held sideways has room for only a few rows
        ModalBottomSheet(modifier = Modifier.sheetTop(), onDismissRequest = { settings = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { SettingsPages(app) { settings = false } }
        }
    }
}

// ---------------------------------------------------------------------- phones

@Composable
private fun TouchOverlay(
    app: AppState, st: PlayerState, fullscreen: Boolean, dragging: Float?,
    onDrag: (Float) -> Unit, onDragEnd: () -> Unit, seekBy: (Int) -> Unit, poke: () -> Unit, openSettings: () -> Unit, openChapters: () -> Unit,
) {
    val player = app.player
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var remaining by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color(0x3D000000)).drawWithCache {
        val edge = (if (fullscreen) 120.dp else 72.dp).toPx().coerceAtMost(size.height / 2)
        val top = Brush.verticalGradient(listOf(Color(0x8C000000), Color.Transparent), endY = edge)
        val bottom = Brush.verticalGradient(listOf(Color.Transparent, Color(0x8C000000)), startY = size.height - edge, endY = size.height)
        onDrawBehind {
            drawRect(top, size = Size(size.width, edge))
            drawRect(bottom, topLeft = Offset(0f, size.height - edge), size = Size(size.width, edge))
        }
    }) {
        // top: a chevron that folds the video into the mini player (in full screen too: out of it and folded),
        // the title and channel in full screen; captions and settings on the right
        Row(
            Modifier.fillMaxWidth().align(Alignment.TopStart).padding(horizontal = 4.dp, vertical = if (fullscreen) 8.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { app.fold() }) { Icon(Sym.KeyboardArrowDown.fill, tr("Minimize"), tint = Color.White, modifier = Modifier.size(28.dp)) }
            Column(Modifier.weight(1f)) {
                if (fullscreen) {
                    val v = app.playback.video
                    Text(v?.title ?: "", color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!v?.author.isNullOrEmpty()) Text(v!!.author, color = Color(0xCCFFFFFF), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
            if (app.platform.canPip && app.casting.link == null)
                IconButton(onClick = { app.platform.startPip() }) { Icon(Sym.Pip.outline, tr("Picture in picture"), tint = Color.White) }
            CastButton(app) { poke() }
            CaptionsButton(app, st) { poke() }
            IconButton(onClick = openSettings) { Icon(Sym.Settings.outline, tr("Settings"), tint = Color.White) }
        }
        // centre: back 10s, play/pause, forward 10s (or next when it has ended)
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (fullscreen) 56.dp else 28.dp)) {
            SkipButton(Sym.SkipPrevious.fill, tr("Previous")) { app.playback.previous(); poke() }
            PlayButton(st) {
                when {
                    st.ended -> { player.seekTo(0); player.play() }
                    st.playing -> { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOff); player.pause() }
                    else -> { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOn); player.play() }
                }
                poke()
            }
            SkipButton(Sym.SkipNext.fill, tr("Next"), enabled = app.playback.next != null) { app.playback.skipNext() }
        }
        // bottom: time, full screen, seek bar
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .let { if (fullscreen) it.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp) else it },
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TimePills(app, st, dragging, remaining, openChapters) { remaining = !remaining; poke() }
                Spacer(Modifier.weight(1f))
                if (st.speed != 1f) Text(speedText(st.speed), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 6.dp).height(28.dp).clip(CircleShape).background(PILL).clickable(onClick = openSettings).wrapContentHeight().padding(horizontal = 12.dp))
                FullscreenButton(app, fullscreen)
            }
            // outside full screen the bar ran to the video's edges and the handle stuck out past them (#56)
            Box(Modifier.padding(horizontal = if (fullscreen) 0.dp else 12.dp)) {
                SeekBar(app, st, dragging, onDrag) { f -> player.seekTo((f * st.durationMs).toLong()); onDragEnd() }
            }
            if (fullscreen) FullscreenActions(app) { poke() }
        }
    }
}

/** Full screen on a phone: like, dislike, watch later and share under the seek bar, without leaving the video */
@Composable
private fun FullscreenActions(app: AppState, poke: () -> Unit) {
    val v = app.playback.video ?: return
    val lib by app.store.lib.state.collectAsState()
    val liked = lib.likes.any { it.id == v.id }
    val disliked = v.id in lib.dislikes
    val saved = lib.wl.any { it.id == v.id }
    Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Bar(if (liked) Sym.ThumbUp.fill else Sym.ThumbUp.outline, tr("Like")) {
            app.store.setInList("likes", v, !liked)
            if (!liked) Learn.nudgeChannel(app.store, v.channelId, v.author, 1.0)
            poke()
        }
        Bar(if (disliked) Sym.ThumbDown.fill else Sym.ThumbDown.outline, tr("Dislike")) {
            app.store.setInList("dislikes", v, !disliked)
            if (!disliked) Learn.nudgeChannel(app.store, v.channelId, v.author, -1.5)
            poke()
        }
        Bar(if (saved) Sym.WatchLater.fill else Sym.WatchLater.outline, tr("Watch later")) { app.store.setInList("wl", v, !saved); poke() }
        Bar(Sym.Share.outline, tr("Share")) { app.share(v.title, "https://youtu.be/${v.id}") }
    }
}

/** brightness or volume while it is swiped: the number, a bar that fills upward, the icon */
@Composable
private fun LevelHud(kind: String, level: Float, tall: Boolean) {
    val shown by animateFloatAsState(level, androidx.compose.animation.core.spring(stiffness = 1400f))
    val icon = when {
        kind == "brightness" -> Sym.BrightnessMedium.fill
        level == 0f -> Sym.VolumeOff.fill
        else -> Sym.VolumeUp.fill
    }
    Column(
        Modifier.width(52.dp).clip(RoundedCornerShape(26.dp)).background(Color(0x8A000000)).padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("${(level * 100).toInt()}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.padding(vertical = 12.dp).width(8.dp).height(if (tall) 150.dp else 84.dp).clip(CircleShape).background(Color(0x40FFFFFF)), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(shown.coerceIn(0f, 1f)).clip(CircleShape).background(Color.White))
        }
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

/** what rests on the video: pills and round buttons (40 % black) */
private val PILL = Color(0x66000000)

/** shrinks a little while pressed and springs back */
@Composable
private fun Modifier.squeeze(src: androidx.compose.foundation.interaction.MutableInteractionSource, to: Float): Modifier {
    val down by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (down) to else 1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 700f))
    return graphicsLayer { scaleX = s; scaleY = s }
}

/** previous and next: a white icon with no circle, dimmed when there is nowhere to go */
@Composable
private fun SkipButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(
        Modifier.size(52.dp).squeeze(src, 0.82f).clip(CircleShape)
            .clickable(src, androidx.compose.foundation.LocalIndication.current, enabled = enabled) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ContextClick); onClick()
            },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = if (enabled) Color.White else Color(0x4DFFFFFF), modifier = Modifier.size(36.dp)) }
}

/** play, pause, replay or the loading ring, in one round button; the icon pops from one to the next */
@Composable
private fun PlayButton(st: PlayerState, onClick: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val what = when { st.buffering && !st.ended -> 0; st.ended -> 1; st.playing -> 2; else -> 3 }
    Box(
        Modifier.size(66.dp).squeeze(src, 0.88f).clip(CircleShape).background(PILL)
            .clickable(src, androidx.compose.foundation.LocalIndication.current, enabled = what != 0, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.animation.AnimatedContent(what, transitionSpec = {
            val sp = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.7f, stiffness = 900f)
            (androidx.compose.animation.scaleIn(sp, initialScale = 0.6f) + fadeIn(tween(120))) togetherWith
                (androidx.compose.animation.scaleOut(sp, targetScale = 0.6f) + fadeOut(tween(90)))
        }, contentAlignment = Alignment.Center) { w ->
            when (w) {
                0 -> CircularProgressIndicator(Modifier.size(40.dp), color = Color.White, strokeWidth = 3.dp)
                1 -> Icon(Sym.Replay.fill, tr("Replay"), tint = Color.White, modifier = Modifier.size(44.dp))
                2 -> Icon(Sym.Pause.fill, tr("Pause"), tint = Color.White, modifier = Modifier.size(44.dp))
                else -> Icon(Sym.PlayArrow.fill, tr("Play"), tint = Color.White, modifier = Modifier.size(48.dp))
            }
        }
    }
}

/** the time in a pill (a tap: what is left instead), and the chapter playing in another, which opens the list */
@Composable
private fun TimePills(app: AppState, st: PlayerState, dragging: Float?, remaining: Boolean, openChapters: () -> Unit, onTime: () -> Unit) {
    val pos = dragging?.let { (it * st.durationMs).toLong() } ?: st.positionMs
    val chapter = app.playback.chapters.lastOrNull { it.startMs <= pos }
    val live = app.playback.video?.live == true
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.height(28.dp).clip(CircleShape).background(PILL).clickable(enabled = !live, onClick = onTime).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (live) {
                Box(Modifier.size(8.dp).background(Red, CircleShape))
                Text(tr("LIVE"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, modifier = Modifier.padding(start = 6.dp))
            } else {
                Text(if (remaining) "-" + durationMs(maxOf(0L, st.durationMs - pos)) else durationMs(pos), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(" / " + durationMs(st.durationMs), color = Color(0xB3FFFFFF), fontSize = 12.sp)
            }
        }
        if (chapter != null && chapter.title.isNotEmpty()) Row(
            Modifier.height(28.dp).clip(CircleShape).background(PILL).clickable(onClick = openChapters).padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(chapter.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
            Icon(Sym.ChevronRight.outline, null, tint = Color(0xB3FFFFFF), modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun CenterButton(icon: ImageVector, label: String, size: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).graphicsLayer { alpha = if (enabled) 1f else 0.35f }.clip(CircleShape).background(Color(0x4D000000)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size((size * 0.58f).dp)) }
}

// ---------------------------------------------------------------------- mouse and keyboard

@Composable
private fun MouseOverlay(
    app: AppState, st: PlayerState, fullscreen: Boolean, dragging: Float?,
    onDrag: (Float) -> Unit, onDragEnd: () -> Unit, settings: Boolean, setSettings: (Boolean) -> Unit, openChapters: () -> Unit,
    playFocus: FocusRequester? = null,
    onBarFocus: (Boolean) -> Unit = {},
) {
    val player = app.player
    Box(Modifier.fillMaxSize()) {
        // full screen: the title over a shade at the top
        if (fullscreen) {
            Row(
                Modifier.fillMaxWidth().align(Alignment.TopStart)
                    .background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent)))
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { app.setFull(false) }) { Icon(Sym.ArrowBack.fill, tr("Back"), tint = Color.White) }
                Text(
                    app.playback.video?.title ?: "", color = Color.White, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (LocalSideComments.current) IconButton(onClick = { app.fsComments = !app.fsComments }) {
                    Icon(if (app.fsComments) Sym.Comment.fill else Sym.Comment.outline, tr("Comments"), tint = Color.White)
                }
            }
        }
        if (st.ended) {
            Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                PlayButton(st) { player.seekTo(0); player.play() }
                if (app.playback.next != null) SkipButton(Sym.SkipNext.fill, tr("Next")) { app.playback.skipNext() }
            }
        }
        // bottom: seek bar, then the buttons
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .onFocusChanged { onBarFocus(it.hasFocus) }
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA000000))))
                .padding(horizontal = 12.dp).padding(top = 24.dp, bottom = 4.dp),
        ) {
            SeekBar(app, st, dragging, onDrag) { f -> player.seekTo((f * st.durationMs).toLong()); onDragEnd() }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Bar(if (st.playing) Sym.Pause.fill else Sym.PlayArrow.fill, tr(if (st.playing) "Pause" else "Play"),
                    playFocus?.let { Modifier.focusRequester(it) } ?: Modifier) {
                    if (st.ended) { player.seekTo(0); player.play() } else if (st.playing) player.pause() else player.play()
                }
                if (app.playback.next != null) Bar(Sym.SkipNext.fill, tr("Next")) { app.playback.skipNext() }
                if (player.hasVolume) Volume(app, st)
                Spacer(Modifier.width(8.dp))
                TimeText(app, st, dragging, openChapters) { player.seekTo(st.durationMs) }
                Spacer(Modifier.weight(1f))
                if (st.speed != 1f) Text(speedText(st.speed), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 6.dp).clip(CircleShape).background(PILL).clickable { setSettings(true) }.padding(horizontal = 10.dp, vertical = 3.dp))
                CastButton(app, iconSize = 26)
                CaptionsButton(app, st) {}
                Box {
                    Bar(Sym.Settings.fill, tr("Settings")) { setSettings(!settings) }
                    // the QA driver (S7 parity screenshots) opens the menu
                    if (Parity.on("settingsmenu")) androidx.compose.runtime.LaunchedEffect(Unit) {
                        Parity.menuPage = Parity.flags["settingsmenu"].orEmpty().takeIf { it.length == 1 && it != "1" } ?: ""
                        Parity.flags.remove("settingsmenu"); setSettings(true)
                    }
                    if (Parity.on("menuclose")) androidx.compose.runtime.LaunchedEffect(Unit) { Parity.flags.remove("menuclose"); setSettings(false) }
                    DropdownMenu(settings, { setSettings(false) }) {
                        // wide enough for the longest label next to its value (S7: "Playbac…" / "Au…" were cut off)
                        Column(Modifier.width(340.dp)) { SettingsPages(app) { setSettings(false) } }
                    }
                }
                if (app.platform.canPip && app.casting.link == null && !app.platform.tv) Bar(Sym.Pip.outline, tr("Picture in picture (p)")) { app.platform.startPip() }
                FullscreenButton(app, fullscreen)
            }
        }
    }
}

@Composable
private fun Bar(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp)) }
}

@Composable
private fun Volume(app: AppState, st: PlayerState) {
    val player = app.player
    Bar(if (st.muted || st.volume == 0f) Sym.VolumeOff.fill else Sym.VolumeUp.fill, tr(if (st.muted) "Unmute" else "Mute")) {
        player.setMuted(!st.muted)
    }
    Track(
        value = if (st.muted) 0f else st.volume, color = Color.White,
        onDrag = { v -> player.setMuted(false); player.setVolume(v) },
        onDone = { v -> if (app.casting.link == null) app.store.settings.update { it.copy(volume = v) } },
        modifier = Modifier.width(88.dp).padding(end = 4.dp),
        label = tr("Volume"), state = "${((if (st.muted) 0f else st.volume) * 100).toInt()}%",
    )
}

// ---------------------------------------------------------------------- shared pieces

/** the time, and the chapter playing (which opens the list of chapters), as on YouTube */
@Composable
private fun TimeText(app: AppState, st: PlayerState, dragging: Float?, openChapters: () -> Unit, toLive: () -> Unit = {}) {
    val pos = dragging?.let { (it * st.durationMs).toLong() } ?: st.positionMs
    val chapter = app.playback.chapters.lastOrNull { it.startMs <= pos }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (app.playback.video?.live == true) {
            // behind the edge: grey, and a tap goes back to live
            val edge = st.durationMs - st.positionMs < 30_000
            Row(Modifier.clip(CircleShape).clickable(enabled = !edge, onClick = toLive).padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("● ", color = if (edge) Color(0xFFFF0033) else Color(0xFF9E9E9E), fontSize = 13.sp)
                Text(tr("LIVE"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        } else Text(
            "${durationMs(pos)} / ${durationMs(st.durationMs)}",
            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        )
        if (chapter != null && chapter.title.isNotEmpty()) Text(
            " • " + chapter.title + " ›", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp).clip(RoundedCornerShape(4.dp)).clickable(onClick = openChapters),
        )
    }
}

/** every chapter with its picture and time; the one playing is marked, a press jumps there */
@Composable
internal fun ChaptersSheet(app: AppState, onClose: () -> Unit) {
    val player = app.player
    val pos = player.state.collectAsState().value.positionMs
    val chapters = app.playback.chapters
    val now = chapters.lastOrNull { it.startMs <= pos }
    ModalBottomSheet(modifier = Modifier.sheetTop(), onDismissRequest = onClose) {
        Text(tr("Chapters"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        LazyColumn(Modifier.fillMaxWidth()) {
            items(chapters) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { player.seekTo(c.startMs); onClose() }
                        .background(if (c == now) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (c.thumb.isNotEmpty()) Img(c.thumb, Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)))
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(durationMs(c.startMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    // YouTube's loop button: this chapter plays over and over (again: off)
                    val looping = app.playback.loopedChapter == c.startMs
                    if (c == now || looping) IconButton(onClick = { app.playback.loopChapter(c) }) {
                        Icon(if (looping) Sym.RepeatOne.fill else Sym.Repeat.outline, tr(if (looping) "Stop looping this chapter" else "Loop this chapter"),
                            tint = if (looping) accent else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun FullscreenButton(app: AppState, fullscreen: Boolean) {
    IconButton(onClick = { app.setFull(!fullscreen) }) {
        Icon(if (fullscreen) Sym.FullscreenExit.fill else Sym.Fullscreen.fill, tr(if (fullscreen) "Exit full screen" else "Full screen"), tint = Color.White)
    }
}

/** On or off with one press: the track in your language, or YouTube's translation of one. */
@Composable
private fun CaptionsButton(app: AppState, st: PlayerState, onPress: () -> Unit) {
    val player = app.player
    val caps = app.playback.stream?.captions ?: emptyList()
    if (caps.isEmpty()) return
    IconButton(onClick = {
        onPress()
        if (st.captions != null) {
            player.setCaptions(null, null); app.store.settings.update { it.copy(captions = false) }
        } else {
            val (c, translate) = app.playback.captionChoice() ?: return@IconButton
            player.setCaptions(c, translate)
            app.store.settings.update { it.copy(captions = true) }
        }
    }) {
        Icon(if (st.captions != null) Sym.ClosedCaption.fill else Sym.ClosedCaptionOff.outline, tr("Captions"), tint = Color.White)
    }
}

/** the seek bar: gaps between chapters, and while dragging the picture, chapter and time at that point */
@Composable
private fun SeekBar(app: AppState, st: PlayerState, dragging: Float?, onDrag: (Float) -> Unit, onDone: (Float) -> Unit) {
    if (st.durationMs <= 0) { Spacer(Modifier.height(24.dp)); return }
    val chapters = app.playback.chapters
    val board = app.playback.storyboard
    val live = app.playback.video?.live == true
    val heat = app.playback.details?.heat?.takeIf { app.store.settings.value.heatmap && !live }
    Track(
        // live at the edge (the player stays a few seconds behind it): at the right end, not wandering with the buffer
        value = dragging ?: if (live && st.durationMs - st.positionMs < 30_000) 1f else (st.positionMs.toFloat() / st.durationMs).coerceIn(0f, 1f),
        buffered = if (live && st.durationMs - st.positionMs < 30_000) 1f else (st.bufferedMs.toFloat() / st.durationMs).coerceIn(0f, 1f),
        color = Red, onDrag = onDrag, onDone = onDone,
        modifier = Modifier.fillMaxWidth(),
        marks = chapters.drop(1).map { it.startMs.toFloat() / st.durationMs },
        heat = heat?.points ?: emptyList(),
        spans = if (live || !app.store.settings.value.sponsor) emptyList() else app.playback.segments.map { s ->
            (s.startMs.toFloat() / st.durationMs)..(s.endMs.toFloat() / st.durationMs) to Color(SponsorBlock.color(s.category))
        },
        heatSpan = (heat?.spanMs ?: 0L).toFloat() / st.durationMs,
        label = tr("Seek bar"), state = tr("{a} of {b}").replace("{a}", durationMs(st.positionMs)).replace("{b}", durationMs(st.durationMs)),
        above = if (live) null else { f ->
            val ms = (f * st.durationMs).toLong()
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (board != null && !app.store.settings.value.hideThumbs) {
                    val fr = board.frame(ms, st.durationMs)
                    val w = 160.dp
                    val h = w * board.height / maxOf(1, board.width)
                    Box(Modifier.size(w, h).clip(RoundedCornerShape(6.dp)).border(2.dp, Color.White, RoundedCornerShape(6.dp))) {
                        AsyncImage(
                            fr.url, null, contentScale = ContentScale.FillBounds,
                            modifier = Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                                .requiredSize(w * board.cols, h * board.rows).offset(-w * fr.col, -h * fr.row),
                        )
                    }
                }
                // near the top of the wave: YouTube's own label for it
                val peak = heat?.peakMs
                val hot = peak != null && abs(ms - peak) <= maxOf(2000L, st.durationMs * 12 / 1000)
                val title = if (hot) tr("Most replayed") else chapters.lastOrNull { it.startMs <= ms }?.title ?: ""
                if (title.isNotEmpty()) Text(title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp).padding(top = 4.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp))
                Text(durationMs(ms), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 2.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp))
            }
        },
    )
}

/**
 * A thin bar with a round handle, YouTube's: press or drag anywhere on it. The bar thickens and
 * the handle grows while the pointer is over it or a finger holds it.
 */
@Composable
internal fun Track(
    value: Float, color: Color, onDrag: (Float) -> Unit, onDone: (Float) -> Unit,
    modifier: Modifier = Modifier, buffered: Float = 0f,
    /** where chapters begin (0..1): small gaps in the bar */
    marks: List<Float> = emptyList(),
    /** drawn above the handle while it is held (the seek bar's preview) */
    above: (@Composable (Float) -> Unit)? = null,
    /** "Most replayed": 0..1 for equal slices of the first [heatSpan] of the bar */
    heat: List<Float> = emptyList(),
    heatSpan: Float = 1f,
    /** parts drawn in a colour of their own (SponsorBlock's); a single point shows as a short mark */
    spans: List<Pair<ClosedFloatingPointRange<Float>, Color>> = emptyList(),
    /** for screen readers: what the bar is ("Seek bar") and where it is now ("1:23 of 14:28") */
    label: String = "",
    state: String = "",
    /** the bar under the played part; rounded ends (the music player's) */
    rail: Color = Color(0x44FFFFFF),
    rounded: Boolean = false,
) {
    var hover by remember { mutableStateOf(false) }
    /** where a mouse rests on the bar (0..1): the preview shows there too, as on YouTube on a computer */
    var hoverAt by remember { mutableStateOf<Float?>(null) }
    var held by remember { mutableStateOf<Float?>(null) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val marksNow by rememberUpdatedState(marks)
    val active = hover || held != null
    val shown = held ?: value
    BoxWithConstraints(
        modifier.height(24.dp)
            .semantics {
                if (label.isNotEmpty()) contentDescription = label
                if (state.isNotEmpty()) stateDescription = state
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(0f, 1f), 0f..1f)
                setProgress { v -> val f = v.coerceIn(0f, 1f); onDrag(f); onDone(f); true }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull()
                        val mouse = c?.type == androidx.compose.ui.input.pointer.PointerType.Mouse
                        when (e.type) {
                            PointerEventType.Enter, PointerEventType.Move -> {
                                hover = true
                                hoverAt = if (mouse && c != null) (c.position.x / size.width).coerceIn(0f, 1f) else null
                            }
                            PointerEventType.Exit -> { hover = false; hoverAt = null }
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                fun at(x: Float) = (x / size.width).coerceIn(0f, 1f)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var f = at(down.position.x)
                    held = f; onDrag(f)
                    if (down.type == androidx.compose.ui.input.pointer.PointerType.Touch) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.GestureThresholdActivate)
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        val was = f
                        f = at(c.position.x)
                        held = f; onDrag(f)
                        // a chapter's start passed under the finger: a tick, as YouTube's app
                        if (marksNow.isNotEmpty() && marksNow.count { it <= was } != marksNow.count { it <= f })
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                    }
                    held = null
                    onDone(f)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val thick by androidx.compose.animation.core.animateDpAsState(if (active) 5.dp else 3.dp, androidx.compose.animation.core.spring(stiffness = 600f))
        val wide = maxWidth
        // "Most replayed": YouTube's wave standing on the bar while the pointer is on it or a finger drags
        if (heat.size >= 2) {
            val grow by animateFloatAsState(if (active) 1f else 0f, tween(180))
            if (grow > 0f) Canvas(
                Modifier.fillMaxWidth(heatSpan.coerceIn(0.05f, 1f)).requiredHeight(HEAT_H).offset(y = -(HEAT_H / 2 + thick / 2))
                    .graphicsLayer { alpha = grow; scaleY = 0.3f + 0.7f * grow; transformOrigin = TransformOrigin(0.5f, 1f) },
            ) { drawPath(heatPath(heat, size), Color(0x47FFFFFF)) }
        }
        Box(Modifier.fillMaxWidth().height(thick).let { if (rounded) it.clip(RoundedCornerShape(50)) else it }.background(rail)) {
            if (buffered > 0f) Box(Modifier.fillMaxWidth(buffered).height(thick).background(Color(0x77FFFFFF)))
            Box(Modifier.fillMaxWidth(shown).height(thick).background(color))
            for ((r, c) in spans) {
                val a = r.start.coerceIn(0f, 1f)
                Box(Modifier.offset(x = wide * a).width(maxOf(3.dp, wide * (r.endInclusive.coerceIn(a, 1f) - a))).height(thick).background(c))
            }
            for (m in marks) if (m in 0.01f..0.99f) Box(Modifier.offset(x = wide * m - 1.dp).width(2.dp).height(thick).background(Color(0xCC000000)))
        }
        val full = constraints.maxWidth
        val h = held ?: hoverAt
        if (above != null && h != null) Box(Modifier.layout { m, _ ->
            val p = m.measure(Constraints())
            layout(0, 0) { p.place((full * h - p.width / 2f).toInt().coerceIn(0, maxOf(0, full - p.width)), -p.height - 16.dp.roundToPx()) }
        }) { above(h) }
        // the handle: 12dp, 20dp while dragging (YouTube's sizes)
        val knob by androidx.compose.animation.core.animateDpAsState(if (held != null) 20.dp else if (active) 14.dp else 12.dp, androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 700f))
        Box(Modifier.offset(x = maxWidth * shown - knob / 2).size(knob).background(color, CircleShape))
    }
}

/** SponsorBlock on the video: "Skip sponsor" (or "Jump to the highlight"), and "Sponsor skipped · Undo" after one went by itself */
@Composable
internal fun BoxScope.SponsorPill(app: AppState, lifted: Boolean) {
    val pb = app.playback
    val done = pb.justSkipped
    val seg = done ?: pb.skippable ?: return
    val name = tr(SponsorBlock.cat(seg.category)?.label ?: "Sponsor")
    Row(
        Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = if (lifted) 76.dp else 16.dp)
            .clip(RoundedCornerShape(18.dp)).background(Color(0xD91F1F1F)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
            .clickable { if (done != null) pb.undoSkip() else pb.skipSegment() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(Color(SponsorBlock.color(seg.category)), CircleShape))
        Spacer(Modifier.width(8.dp))
        val text = when {
            done != null -> tr("{n} skipped").replace("{n}", name)
            seg.category == SponsorBlock.HIGHLIGHT -> tr("Jump to the highlight")
            else -> tr("Skip {n}").replace("{n}", name)
        }
        Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        if (done != null) Text("   " + tr("Undo"), color = Color(0xFF3EA6FF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        else Icon(Sym.SkipNext.fill, null, tint = Color.White, modifier = Modifier.padding(start = 4.dp).size(18.dp))
    }
}

/** two audio languages are the same track ("en-US", ExoPlayer's "en-us") */
internal fun sameLang(a: String?, b: String?) = a != null && b != null && a.equals(b, ignoreCase = true)

/**
 * An audio track's name in the player sheet, as YouTube's: "English (US) (original)", "Spanish (auto-dubbed)" where
 * YouTube marks the dub as made by its AI, else the language alone. The players' names come with YouTube's own
 * words in them ("English (US) original", "Español - dubbed"): those are taken off and the marks put back the same way.
 */
internal fun audioTrackLabel(lang: String, name: String, audio: List<app.tubeless.engine.Format>): String {
    val kind = audio.firstOrNull { sameLang(it.audioLang, lang) }?.audioContent
        ?: when { name.endsWith("original", true) -> "original"; else -> null }
    val base = name.replace(Regex("\\s*[-(]?\\s*(original|auto-dubbed|dubbed-auto|dubbed)\\)?\\s*$", RegexOption.IGNORE_CASE), "").ifEmpty { name }
    return when (kind) {
        "original" -> base + " (" + tr("original") + ")"
        "dubbed-auto" -> base + " (" + tr("auto-dubbed") + ")"
        else -> base
    }
}

/**
 * A dub playing (picked for your language, or by hand): a small note on the video, as YouTube's "Auto-dubbed"
 * chip, and one tap on it goes back to the original. Shown with the controls, and for the first seconds.
 */
@Composable
internal fun BoxScope.DubPill(app: AppState, st: PlayerState, shown: Boolean) {
    val audio = app.playback.stream?.takeIf { it.id == st.videoId }?.audio ?: return
    val orig = AudioPick.originalLang(audio) ?: return
    val now = st.audioTrack ?: return
    if (st.audioTracks.size < 2 || sameLang(now, orig)) return
    var fresh by remember(st.videoId, now) { mutableStateOf(true) }
    LaunchedEffect(st.videoId, now) { delay(5000); fresh = false }
    if (!shown && !fresh) return
    val auto = audio.firstOrNull { sameLang(it.audioLang, now) }?.audioContent == "dubbed-auto"
    Row(
        Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 52.dp)
            .clip(RoundedCornerShape(18.dp)).background(Color(0xD91F1F1F)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
            .clickable { app.playback.pickAudio(orig) }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Sym.Language.outline, null, tint = Color.White, modifier = Modifier.size(16.dp))
        Text(" " + tr(if (auto) "Auto-dubbed" else "Dubbed"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Text("   " + tr("Play original"), color = Color(0xFF3EA6FF), fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

private val HEAT_H = 36.dp

/** the wave through the slices' middles: flat curves between them, as YouTube draws it */
private fun heatPath(pts: List<Float>, s: Size): Path = Path().apply {
    val n = pts.size
    fun x(i: Int) = s.width * (i + 0.5f) / n
    fun y(i: Int) = s.height * (1f - maxOf(0.04f, pts[i]) * 0.92f)
    moveTo(0f, s.height)
    lineTo(0f, y(0))
    lineTo(x(0), y(0))
    for (i in 1 until n) {
        val mx = (x(i - 1) + x(i)) / 2
        cubicTo(mx, y(i - 1), mx, y(i), x(i), y(i))
    }
    lineTo(s.width, y(n - 1))
    lineTo(s.width, s.height)
    close()
}

/**
 * Quality, speed, audio track, captions, loop, sleep timer, ambient mode and stats for nerds:
 * a sheet on phones, a menu on the desktop.
 */
@Composable
internal fun ColumnScope.SettingsPages(app: AppState, pageState: androidx.compose.runtime.MutableState<String>? = null, dismiss: () -> Unit) {
    val player = app.player
    val st by player.state.collectAsState()
    // the QA driver may ask for a sub-page ("set settingsmenu q": quality, s speed, t sleep timer)
    val own = remember { mutableStateOf(Parity.menuPage.also { Parity.menuPage = "" }) }
    var page by (pageState ?: own)
    when (page) {
        "" -> {
            val pb = app.playback
            val prefs = app.store.settings.state.collectAsState().value
            val codec = prefs.codec
            val families = pb.stream?.video?.map { it.codecFamily }?.distinct().orEmpty()
            val perks = Perks.prefs
            val fx = Perks.fx
            val music = pb.music && !pb.withVideo
            // YouTube's order: Stable volume, Voice boost, Audio track, Subtitles/CC, Sleep timer, Playback speed, Quality
            SheetGroup(app) {
            if (fx?.canStable == true && !music) SheetSwitch(Sym.VolumeUp.outline, tr("Stable volume"), perks.stableVolume) { on ->
                Perks.update { it.copy(stableVolume = on) }; E2E.log("stable_volume", "on" to on)
            }
            if (fx?.canVoice == true && !music) SheetSwitch(Sym.Tune.outline, tr("Voice boost"), perks.voiceBoost) { on ->
                Perks.update { it.copy(voiceBoost = on) }; E2E.log("voice_boost", "on" to on)
            }
            if (st.audioTracks.size > 1) {
                SheetRow(Sym.Language.outline, tr("Audio track"), st.audioTracks.firstOrNull { sameLang(it.first, st.audioTrack) }?.let { (l, n) -> audioTrackLabel(l, n, pb.stream?.audio.orEmpty()) } ?: "") { page = "a" }
            }
            if (!pb.stream?.captions.isNullOrEmpty()) {
                SheetRow(Sym.ClosedCaption.outline, tr("Subtitles/CC"), st.captions?.let { c -> st.captionsTranslated?.let { l -> tr("Auto-translate") + " (" + langName(l) + ")" } ?: c.name } ?: tr("Off")) { page = "c" }
            }
            SheetRow(Sym.Timer.outline, tr("Sleep timer"), when {
                pb.sleepAt == Playback.END -> tr("End of video")
                pb.sleepAt > 0 -> tr("{n} min left").replace("{n}", "${((pb.sleepAt - Sys.nowMs()) / 60_000 + 1)}")
                else -> tr("Off")
            }) { page = "t" }
            SheetRow(Sym.Speed.outline, tr("Playback speed"), if (AutoSpeed.on && !pb.music) tr("Auto") + " (" + speedText(st.speed) + ")" else speedName(st.speed)) { page = "s" }
            SheetRow(Sym.HighQuality.outline, tr("Quality"), st.qualityText(tr("Auto")) + codecName(st.nowCodec.ifEmpty { codec }).let { if (it.isEmpty()) "" else " · $it" }) { page = "q" }
            }
            SheetHeader(tr("More"))
            SheetGroup(app) {
            if (!pb.stream?.captions.isNullOrEmpty() && !pb.music && !app.platform.tv) SheetRow(Sym.Transcript.outline, tr("Transcript"), "") { pb.transcriptAsked = true; dismiss() }
            SheetRow(Sym.RepeatOne.outline, tr("Loop video"), tr(if (pb.loop) "On" else "Off")) { pb.loopVideo(!pb.loop); dismiss() }
            SheetRow(Sym.SwapVert.outline, tr("A-B repeat"), when {
                pb.loopedChapter >= 0 -> tr("Chapter")
                pb.abB > 0 -> durationMs(pb.abA) + "–" + durationMs(pb.abB)
                pb.abA >= 0 -> "A " + durationMs(pb.abA)
                else -> tr("Off")
            }) { pb.abStep(); dismiss() }
            // SponsorBlock's whitelist: this channel's sponsor parts play (the button still offers to skip each)
            val cid = pb.video?.channelId.orEmpty()
            if (prefs.sponsor && cid.isNotEmpty() && !pb.music) {
                val allowed = Perks.sponsorAllowed(cid)
                SheetSwitch(Sym.SkipNext.outline, tr("Skip sponsors on this channel"), !allowed) { on ->
                    val name = pb.video?.author.orEmpty()
                    Perks.update { it.copy(sponsorAllow = if (on) it.sponsorAllow - cid else it.sponsorAllow + (cid to name)) }
                    E2E.log("sb_whitelist", "channelId" to cid, "skip" to on)
                }
            }
            if (families.size > 1) SheetRow(Sym.Tune.outline, tr("Video codec"), codecName(codec).ifEmpty { tr("Auto") }) { page = "k" }
            if (YouTube.methods.isNotEmpty()) {
                SheetRow(Sym.Tune.outline, tr("Playback method"), methodName(prefs.playMethod) +
                    (pb.stream?.client?.let { c -> if (prefs.playMethod.isEmpty() && c.isNotEmpty()) " · " + methodName(c) else "" } ?: "")) { page = "m" }
            }
            if (!app.platform.tv) {
                SheetRow(Sym.BrightnessMedium.outline, tr("Ambient mode"), tr(if (prefs.ambient) "On" else "Off")) {
                    app.store.settings.update { it.copy(ambient = !prefs.ambient) }
                }
            }
            // M0 hook (Hooks.kt): rows other files add to this menu
            for (x in PlayerMenuExtras.extras) x.row(app, { page = PlayerMenuExtras.pageKey(x.key) }, dismiss)
            SheetRow(Sym.Bolt.outline, tr("Stats for nerds"), "") { page = "n" }
            }
            Spacer(Modifier.height(8.dp))
        }
        in PlayerMenuExtras.extras.map { PlayerMenuExtras.pageKey(it.key) } ->
            PlayerMenuExtras.extras.first { PlayerMenuExtras.pageKey(it.key) == page }.page?.invoke(this, app, dismiss)
        "k" -> {
            val now = app.store.settings.value.codec
            val families = app.playback.stream?.video?.map { it.codecFamily }?.distinct().orEmpty()
            Pick(tr("Auto"), now.isEmpty()) { setCodec(app, ""); dismiss() }
            for (f in listOf("h264", "vp9", "av1")) if (f in families) Pick(codecName(f), now == f) { setCodec(app, f); dismiss() }
        }
        "m" -> {
            val now = app.store.settings.value.playMethod
            Pick(tr("Auto"), now.isEmpty()) { app.playback.playWith(""); dismiss() }
            for (m in YouTube.methods) Pick(methodName(m), now == m) { app.playback.playWith(m); dismiss() }
        }
        "t" -> {
            val pb = app.playback
            PageTitle(tr("Sleep timer")) { page = "" }
            Pick(tr("Off"), pb.sleepAt == 0L) { pb.sleep(0); dismiss() }
            for (m in listOf(10, 15, 20, 30, 45, 60, 90)) Pick(tr("{n} minutes").replace("{n}", "$m"), false) { pb.sleep(m); dismiss() }
            Pick(tr("End of video"), pb.sleepAt == Playback.END) { pb.sleep(-1); dismiss() }
        }
        "n" -> {
            val s = app.playback.stream
            // the format on screen as the player reports it (QUALITY), not the best one the video has
            val nowH = st.nowHeight.takeIf { it > 0 } ?: st.height
            val v = s?.video?.firstOrNull { st.nowItag > 0 && it.itag == st.nowItag }
                ?: s?.video?.filter { nowH > 0 && it.height == nowH && (st.nowCodec.isEmpty() || it.codecFamily == st.nowCodec) }?.maxByOrNull { it.bitrate }
            // the format the player picked (S2: AudioPick), not the first in YouTube's list (139, 48 kbps)
            val a = s?.audio?.let { AudioPick.best(it, st.audioTrack) }
            val lines = listOfNotNull(
                tr("Video ID") to (s?.id ?: st.videoId ?: ""),
                tr("Through") to (s?.client ?: ""),
                tr("Resolution") to ((v?.let { "${it.width}x${it.height}@${it.fps}" } ?: nowH.takeIf { it > 0 }?.let { "${it}p" } ?: "") + if (st.height == 0 && nowH > 0) " (" + tr("Auto") + ")" else ""),
                tr("Video codec") to (v?.let { "${it.codecs} (itag ${it.itag}, ${(st.nowKbps.takeIf { k -> k > 0 } ?: it.bitrate / 1000)} kbps)" } ?: codecName(st.nowCodec)),
                "Dropped frames" to (if (st.dropped >= 0) "${st.dropped}" else ""),
                tr("Audio codec") to (a?.let { "${it.codecs} (itag ${it.itag}, ${it.bitrate / 1000} kbps, ${it.sampleRate} Hz)" } ?: ""),
                tr("Buffer health") to "${(st.bufferedMs - st.positionMs).coerceAtLeast(0) / 100 / 10.0} s",
                tr("Speed") to "${st.speed}x",
                s?.live?.takeIf { it }?.let { tr("LIVE") to (s.hls?.let { "HLS" } ?: "") },
            ).filter { it.second.isNotEmpty() }
            SelectableInSheet(app) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                    for ((k, x) in lines) Row(Modifier.padding(vertical = 3.dp)) {
                        Text(k, Modifier.width(120.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(x, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        "q" -> {
            // higher qualities only another codec reaches (the one playing stops at 1080p, say): marked with that
            // codec, and picking one plays this video with it. Not on the iPad, whose player has H.264 only.
            val pb = app.playback
            val top = st.heights.maxOrNull() ?: 0
            val more = if (app.platform.name == "ios") emptyMap() else pb.stream?.video.orEmpty()
                .filter { it.height > top && it.indexRange != null }.groupBy { it.height }
                .mapValues { (_, l) -> listOf("vp9", "av1", "h264").firstOrNull { c -> l.any { it.codecFamily == c } } ?: l.first().codecFamily }
            PageTitle(tr("Quality")) { page = "" }
            Pick(tr("Auto"), st.height == 0) { player.setHeight(0); dismiss() }
            for ((h, c) in more.entries.sortedByDescending { it.key }) Pick("${h}p", false, codecName(c)) { pb.playWithCodec(c, h); dismiss() }
            for (h in st.heights.sortedDescending()) Pick("${h}p", st.height == h, if (h > 1080) pb.stream?.video?.filter { it.height == h }?.map { it.codecFamily }?.distinct()?.singleOrNull()?.let(::codecName) ?: codecName(pb.codecNow()) else "") { player.setHeight(h); dismiss() }
        }
        "a" -> {
            PageTitle(tr("Audio track")) { page = "" }
            // the original first, as YouTube lists them
            val audio = app.playback.stream?.audio.orEmpty()
            val orig = AudioPick.originalLang(audio)
            for ((lang, name) in st.audioTracks.sortedBy { if (sameLang(it.first, orig)) 0 else 1 })
                Pick(audioTrackLabel(lang, name, audio), sameLang(st.audioTrack, lang)) { app.playback.pickAudio(lang); dismiss() }
        }
        "s" -> SpeedPage(app, st) { page = "" }
        "c" -> {
            val caps = app.playback.stream?.captions ?: emptyList()
            val lang = app.store.settings.value.let { s -> s.captionLang.ifEmpty { s.lang.ifEmpty { "en" } } }
            PageTitle(tr("Subtitles/CC")) { page = "" }
            Pick(tr("Off"), st.captions == null) {
                player.setCaptions(null, null); app.store.settings.update { it.copy(captions = false) }; dismiss()
            }
            for (c in caps) Pick(c.name, st.captions == c && st.captionsTranslated == null) {
                player.setCaptions(c, null); app.store.settings.update { it.copy(captions = true) }; dismiss()
            }
            if (caps.none { it.lang.substringBefore('-') == lang }) caps.firstOrNull()?.let { c ->
                Pick(tr("Auto-translate") + " (" + langName(lang) + ")", st.captions != null && st.captionsTranslated == lang) {
                    player.setCaptions(c, lang); app.store.settings.update { it.copy(captions = true) }; dismiss()
                }
            }
            // YouTube translates into any of these, not only the app's language (#62)
            if (caps.isNotEmpty() && app.playback.stream?.client != "offline") SheetRow(Sym.Language.outline, tr("Translate to"), langName(lang)) { page = "l" }
        }
        "l" -> {
            val now = app.store.settings.value.let { s -> s.captionLang.ifEmpty { s.lang.ifEmpty { "en" } } }
            for ((code, name) in CAPTION_LANGS) Pick(name, code == now) {
                app.store.settings.update { it.copy(captionLang = code, captions = true) }
                app.playback.captionChoice()?.let { (c, t) -> player.setCaptions(c, t) }
                dismiss()
            }
        }
    }
}

/** the languages captions can be read or translated in: the app's own, then more that YouTube translates into */
private val CAPTION_LANGS = LANGS + listOf(
    "ar" to "العربية", "it" to "Italiano", "nl" to "Nederlands", "pl" to "Polski", "uk" to "Українська",
    "vi" to "Tiếng Việt", "th" to "ไทย", "fa" to "فارسی", "he" to "עברית", "ur" to "اردو", "sv" to "Svenska",
    "el" to "Ελληνικά", "cs" to "Čeština", "ro" to "Română", "hu" to "Magyar", "ms" to "Bahasa Melayu",
    "fil" to "Filipino", "ta" to "தமிழ்",
)

private fun langName(code: String) = CAPTION_LANGS.firstOrNull { it.first == code }?.second ?: code

private fun codecName(c: String) = when (c) { "h264" -> "H.264"; "vp9" -> "VP9"; "av1" -> "AV1"; else -> "" }

/** the codec picked here is kept (Settings → Quality) and the video reloads where it is */
private fun setCodec(app: AppState, c: String) {
    if (app.store.settings.value.codec == c) return
    app.store.settings.update { it.copy(codec = c) }
    app.playback.codecFor = null
    app.playback.replay(app.player.state.value.positionMs)
}

/** a small heading in the accent colour between the groups of the sheet */
@Composable
private fun SheetHeader(t: String) {
    if (LocalSegmented.current || LocalCompact.current) SectionLabel(t, Modifier.padding(start = 0.dp))
    else Text(t, Modifier.padding(start = 20.dp, top = 10.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** rows in a group: on a touch screen, segmented pieces; the desktop's menu and a TV keep plain rows */
private val LocalSegmented = androidx.compose.runtime.compositionLocalOf { false }

@Composable
private fun SheetGroup(app: AppState, content: @Composable () -> Unit) {
    if (!app.platform.touch || app.platform.tv) { content(); return }
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalSegmented provides true) { content() }
    }
}

/** a row of the settings sheet; with a remote or keyboard the focused one turns solid, so you can see where you are */
@Composable
private fun SheetLine(onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.(Boolean) -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val cs = MaterialTheme.colorScheme
    val seg = LocalSegmented.current
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides if (focused) cs.surface else androidx.compose.material3.LocalContentColor.current) {
        Row(
            Modifier.fillMaxWidth().then(if (seg) Modifier.clip(RoundedCornerShape(6.dp)) else Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp)))
                .background(if (focused) cs.onSurface else if (seg) cs.surfaceContainerHigh else Color.Transparent)
                .clickable(src, androidx.compose.foundation.LocalIndication.current, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content(focused) }
    }
}

/** a line of the player's settings menu, for [PlayerMenuExtras] rows (looks like the built-in ones) */
@Composable
fun PlayerMenuRow(icon: ImageVector, label: String, value: String, onClick: () -> Unit) = SheetRow(icon, label, value, onClick)

@Composable
private fun SheetRow(icon: ImageVector, label: String, value: String, onClick: () -> Unit) {
    SheetLine(onClick) { focused ->
        Icon(icon, null, tint = if (LocalSegmented.current && !focused) accent else androidx.compose.material3.LocalContentColor.current)
        // the label is measured first and never cut; the value takes what is left and gives way (#70)
        Text(label, Modifier.padding(start = 20.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 1, softWrap = false)
        Box(Modifier.weight(1f).padding(start = 12.dp), contentAlignment = Alignment.CenterEnd) {
            Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                color = if (focused) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Sym.ChevronRight.outline, null, Modifier.padding(start = 2.dp).size(18.dp),
            tint = if (focused) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Pick(label: String, on: Boolean, note: String = "", onClick: () -> Unit) {
    SheetLine(onClick) {
        Box(Modifier.width(40.dp)) { if (on) Icon(Sym.Check.fill, null) }
        Text(label, style = MaterialTheme.typography.bodyLarge)
        // what sets it apart, to its right (the codec of a quality only it reaches)
        if (note.isNotEmpty()) Text(note, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** the half-moon of a double-tap jump over one side of the video ([w] the video's width) */
@Composable
private fun BoxScope.JumpRipple(side: Int, secs: Int, at: Offset, tick: Int, w: Float) {
    val grow = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(tick) {
        grow.snapTo(0f)
        grow.animateTo(1f, tween(500, easing = Motion.out))
    }
    val shade = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { shade.animateTo(1f, tween(Motion.SHORT)) }
    Box(
        Modifier.fillMaxHeight().fillMaxWidth(0.42f).align(if (side < 0) Alignment.CenterStart else Alignment.CenterEnd)
            .clipToBounds()
            .drawBehind {
                // the half-moon: an oval much taller than the video, cut by its edge
                val oval = Path().apply {
                    addOval(androidx.compose.ui.geometry.Rect(
                        if (side < 0) -size.width else 0f, -size.height * 0.35f,
                        if (side < 0) size.width else size.width * 2f, size.height * 1.35f,
                    ))
                }
                drawPath(oval, Color.White.copy(alpha = 0.16f * shade.value))
                val local = if (side < 0) at else Offset(at.x - (w - size.width), at.y)
                clipPath(oval) {
                    drawCircle(Color.White.copy(alpha = 0.22f * (1f - grow.value)), radius = size.maxDimension * (0.15f + grow.value), center = local)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Arrows(side, Modifier.size(width = 36.dp, height = 16.dp), running = true)
            Text(tr("{n} seconds").replace("{n}", "$secs"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 6.dp))
        }
    }
}

private fun Modifier.clipToBounds() = this.then(Modifier.clipToBounds())

/** three small triangles pointing the way of [dir]; [running]: lit one after another, as YouTube's */
@Composable
private fun Arrows(dir: Int, modifier: Modifier, running: Boolean = false) {
    val t = if (running) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition()
        inf.animateFloat(0f, 3f, androidx.compose.animation.core.infiniteRepeatable(tween(750, easing = androidx.compose.animation.core.LinearEasing))).value
    } else -1f
    Canvas(modifier) {
        val cw = size.width / 3f
        for (i in 0 until 3) {
            // the arrow nearest the jump's way lights last
            val order = if (dir > 0) i else 2 - i
            val a = if (t < 0f) 1f else (1f - (((t - order) % 3f + 3f) % 3f).coerceAtMost(1f)).coerceIn(0.3f, 1f)
            val x0 = i * cw
            val tri = Path().apply {
                if (dir > 0) { moveTo(x0 + cw * 0.15f, 0f); lineTo(x0 + cw * 0.95f, size.height / 2); lineTo(x0 + cw * 0.15f, size.height) }
                else { moveTo(x0 + cw * 0.85f, 0f); lineTo(x0 + cw * 0.05f, size.height / 2); lineTo(x0 + cw * 0.85f, size.height) }
                close()
            }
            drawPath(tri, Color.White.copy(alpha = a))
        }
    }
}

/**
 * The countdown on a finished video, as YouTube's: the next one's picture with a ring
 * that fills over five seconds, its title, and Cancel / Play now. Taps elsewhere are swallowed.
 */
@Composable
private fun UpNextCard(app: AppState, n: Video, fullscreen: Boolean) {
    val ring = remember(n.id) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(n.id) { ring.animateTo(1f, tween(UP_NEXT_MS.toInt(), easing = androidx.compose.animation.core.LinearEasing)) }
    val left = ((1f - ring.value) * UP_NEXT_MS / 1000f).let { kotlin.math.ceil(it).toInt() }.coerceAtLeast(0)
    Box(
        Modifier.fillMaxSize().background(Color(0xB3000000))
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.padding(horizontal = 20.dp).widthIn(max = 460.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tr("Up next") + " · $left", color = Color(0xCCFFFFFF), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(if (fullscreen) 168.dp else 112.dp).aspectRatio(16f / 9f)) {
                    Thumb(n, app, Modifier.fillMaxSize(), rounded = 10)
                    // the ring: a red line round the picture's edge, filling clockwise
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        val r = 10.dp.toPx()
                        val path = androidx.compose.ui.graphics.Path().apply {
                            addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, androidx.compose.ui.geometry.CornerRadius(r)))
                        }
                        val m = androidx.compose.ui.graphics.PathMeasure().apply { setPath(path, false) }
                        val part = androidx.compose.ui.graphics.Path()
                        m.getSegment(0f, m.length * ring.value, part, true)
                        drawPath(part, Red, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(n.title, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (n.author.isNotEmpty()) Text(n.author, color = Color(0xB3FFFFFF), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.OutlinedButton(
                    onClick = { app.playback.cancelUpNext() },
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x66FFFFFF)),
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                ) { Text(tr("Cancel")) }
                androidx.compose.material3.Button(
                    onClick = { app.playback.playUpNext() },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                ) { Text(tr("Play now")) }
            }
        }
    }
}

/** a playback method's name in the player's menu ("" = automatic) */
internal fun methodName(m: String): String = when (m) {
    "" -> tr("Auto")
    "VISIONOS" -> "visionOS"
    "IOS_PRODUCER" -> "iOS"
    "ANDROID_VR" -> "Android VR"
    "KIDS", "ANDROID_KIDS" -> "YouTube Kids"
    "SABR", "WEB_SABR" -> "SABR (web)"
    "TV", "TVHTML5" -> "TV"
    else -> m
}

/** a line with a switch (Stable volume, Voice boost, …): the whole line flips it */
@Composable
private fun SheetSwitch(icon: ImageVector, label: String, on: Boolean, sub: String = "", set: (Boolean) -> Unit) {
    SheetLine({ set(!on) }) { focused ->
        Icon(icon, null, tint = if (LocalSegmented.current && !focused) accent else androidx.compose.material3.LocalContentColor.current)
        Column(Modifier.weight(1f).padding(start = 20.dp, end = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall,
                color = if (focused) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(on, { set(it) }, Modifier.height(24.dp).graphicsLayer { scaleX = 0.8f; scaleY = 0.8f },
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedThumbColor = Color.White, checkedTrackColor = accent, checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = Color.White, uncheckedTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                uncheckedBorderColor = Color.Transparent,
            ))
    }
}

/** a sub-page's title with a way back to the first page */
@Composable
private fun PageTitle(title: String, back: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = back).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Sym.ArrowBack.fill, tr("Back"), Modifier.size(20.dp))
        Text(title, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * YouTube's speed panel, without its paywall: the speed large, a slider from 0.25x to 4x in 0.05 steps
 * with − and +, and chips up to 4x (no "Premium" badge). Then Auto speed and, where the player has
 * it, Skip silence.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.SpeedPage(app: AppState, st: PlayerState, back: () -> Unit) {
    val pb = app.playback
    var v by remember(st.speed) { mutableStateOf(st.speed) }
    fun snap(x: Float) = (kotlin.math.round(x.coerceIn(MIN_SPEED, MAX_SPEED) * 20f) / 20f)
    fun pick(x: Float) { val y = snap(x); v = y; pb.setSpeed(y) }
    PageTitle(tr("Playback speed"), back)
    Text(speedText(v).removeSuffix("x").let { if ('.' in it) it.padEnd(it.indexOf('.') + 3, '0') else "$it.00" } + "x",
        Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp, bottom = 2.dp),
        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { pick(v - 0.05f) }, enabled = v > MIN_SPEED) { Text("−", fontSize = 22.sp, fontWeight = FontWeight.Medium) }
        androidx.compose.material3.Slider(
            value = v, onValueChange = { v = snap(it) }, onValueChangeFinished = { pb.setSpeed(v) },
            valueRange = MIN_SPEED..MAX_SPEED, modifier = Modifier.weight(1f),
            colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
        )
        IconButton(onClick = { pick(v + 0.05f) }, enabled = v < MAX_SPEED) { Text("+", fontSize = 22.sp, fontWeight = FontWeight.Medium) }
    }
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (x in listOf(0.5f, 1f, 1.25f, 1.5f, 2f, 3f, 4f)) {
            val on = abs(v - x) < 0.01f
            val cs = MaterialTheme.colorScheme
            Text(if (x == 1f) "1.0" else speedText(x).removeSuffix("x").let { if ('.' in it) it else "$it.0" },
                Modifier.clip(RoundedCornerShape(50)).background(if (on) cs.onSurface else cs.onSurface.copy(alpha = 0.1f))
                    .clickable { pick(x) }.padding(horizontal = 12.dp, vertical = 6.dp),
                color = if (on) cs.surface else cs.onSurface, style = MaterialTheme.typography.labelLarge)
        }
    }
    if (!pb.music) {
        Spacer(Modifier.height(4.dp))
        SheetSwitch(Sym.Speed.outline, tr("Auto speed"), AutoSpeed.on,
            if (AutoSpeed.on && AutoSpeed.wpm > 0f) tr("{n} words a minute").replace("{n}", "${AutoSpeed.wpm.toInt()}") else tr("Follows how fast people speak")) { on ->
            AutoSpeed.set(app, on)
        }
        if (Perks.fx?.canSkipSilence == true) SheetSwitch(Sym.SkipNext.outline, tr("Skip silence"), Perks.prefs.skipSilence) { on ->
            Perks.update { it.copy(skipSilence = on) }; E2E.log("skip_silence", "on" to on)
        }
    }
    Spacer(Modifier.height(6.dp))
}

/** desktop: where the video was while it plays in the picture-in-picture window */
@Composable
private fun PipNote(app: AppState) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Sym.Pip.outline, null, tint = Color(0xB3FFFFFF), modifier = Modifier.size(48.dp))
        Text(tr("Playing in picture in picture"), color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        androidx.compose.material3.TextButton(onClick = { app.platform.startPip() }) { Text(tr("Back to this window"), color = Color(0xFF3EA6FF)) }
    }
}

/** the keyboard shortcuts (Shift+/), YouTube's set and ours */
@Composable
private fun BoxScope.ShortcutsCard() {
    val mac = Sys.osName().startsWith("Mac")
    val alt = if (mac) "⌥" else "Alt+"
    val rows = listOf(
        "K / " + tr("Space") to tr("Play or pause"), "J / L" to tr("Back or forward 10 seconds"), "← / →" to tr("Back or forward 5 seconds"),
        "$alt← / $alt→" to tr("Previous or next chapter"), ", / ." to tr("A frame back or on (paused)"), "< / >" to tr("Slower or faster (to 4x)"),
        "0–9" to tr("Go to 0% to 90%"), "Home / End" to tr("Start or end"), "Shift+N / Shift+P" to tr("Next or previous video"),
        "F" to tr("Full screen"), "I" to tr("Mini player"), "P" to tr("Picture in picture"), "M" to tr("Mute"), "↑ / ↓" to tr("Volume"),
        "C" to tr("Captions"), "+ / −" to tr("Caption size"), tr("Hold the video") to tr("Play at 2x while held"), "?" to tr("These shortcuts"),
    )
    // two columns, scrolling when the player is small
    Column(
        Modifier.align(Alignment.Center).widthIn(max = 760.dp).padding(12.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF0202020))
            .clickable { Perks.shortcuts = false }.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text(tr("Keyboard shortcuts"), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
        for (pair in rows.chunked(2)) Row(Modifier.padding(vertical = 2.dp)) {
            for ((k, what) in pair) Row(Modifier.weight(1f).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(110.dp))
                Text(what, color = Color(0xCCFFFFFF), fontSize = 12.sp)
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}
