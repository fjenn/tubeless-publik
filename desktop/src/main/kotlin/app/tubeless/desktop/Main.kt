package app.tubeless.desktop

import kotlinx.coroutines.flow.collectLatest
import app.tubeless.ui.tr
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.tubeless.data.Store
import app.tubeless.ui.App
import app.tubeless.ui.AppState
import app.tubeless.ui.Platform
import app.tubeless.ui.Screen
import app.tubeless.ui.playerKey
import app.tubeless.ui.playerSpeedChar
import androidx.compose.ui.input.key.utf16CodePoint
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Point
import java.awt.image.BufferedImage
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import okio.Path
import okio.Path.Companion.toOkioPath
import java.net.URI
import kotlinx.coroutines.launch // publik edition: TUBELESS_AUTOPLAY waits for the gate

private val home = System.getProperty("user.home")
val isMac = System.getProperty("os.name").startsWith("Mac")

/** Linux: $XDG_CONFIG_HOME or ~/.config (in the Flatpak, ~/.var/app/<id>/config: the sandbox can't write to ~/.config) */
private val linuxConfig = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.startsWith("/") } ?: "$home/.config"
private val linuxCache = System.getenv("XDG_CACHE_HOME")?.takeIf { it.startsWith("/") } ?: "$home/.cache"

/** an environment variable */
fun env(name: String): String? = System.getenv(name)

class DesktopPlatform : Platform {
    override val name = "desktop"
    // Windows: %APPDATA%; macOS: ~/Library/Application Support (and Caches); Linux: XDG config and cache folders
    override val dataDir: Path = File(System.getenv("APPDATA") ?: if (isMac) "$home/Library/Application Support" else linuxConfig, "Tubeless").toOkioPath()
    override val cacheDir: Path = desktopCacheDir().toOkioPath()
    override val touch = false
    /** Roboto (YouTube's typeface), one variable font file for every weight (resources: common/fonts); scripts it lacks (Korean, Japanese...) fall back to the system's fonts, as in a browser */
    override val font: androidx.compose.ui.text.font.FontFamily? by lazy {
        val data = DesktopPlatform::class.java.getResourceAsStream("/RobotoVariable.ttf")?.use { it.readBytes() } ?: return@lazy null
        runCatching {
            androidx.compose.ui.text.font.FontFamily(listOf(400, 500, 600, 700, 800).map { w ->
                androidx.compose.ui.text.platform.Font("Roboto-$w", data, androidx.compose.ui.text.font.FontWeight(w),
                    variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)))
            })
        }.getOrNull()
    }
    // TUBELESS_TV=1: the TV layout on a computer, driven with the arrow keys, Enter and Escape (to try it without a TV)
    override val tv = System.getenv("TUBELESS_TV") == "1"
    val mpv = MpvPlayer()
    override val player get() = mpv
    override val caster: app.tubeless.ui.Caster by lazy {
        app.tubeless.cast.GoogleCast(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main))
    }
    override val nearby: app.tubeless.ui.Nearby by lazy { app.tubeless.cast.Lan() }
    var window: WindowState? = null
    var frame: Frame? = null
    // S5: the picture-in-picture window (PipWindow.kt)
    override val canPip get() = mpv.available
    override fun startPip() = PipWindow.toggle()

    override fun share(title: String, url: String): Boolean {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(url), null)
        return false
    }

    override fun installUpdate(url: String, progress: (Float) -> Unit, done: (Boolean) -> Unit) = WinUpdate.install(url, progress, done)
    // updates itself (AutoUpdate.kt) once Tubeless has its own releases
    override val updater: app.tubeless.ui.Updater? = AutoUpdate.takeIf { app.tubeless.Brand.REPO != null }

    override fun openExternal(url: String) {
        runCatching { Desktop.getDesktop().browse(URI(url)) }
    }

    override fun saveFile(name: String, mime: String, bytes: ByteArray, done: (Boolean) -> Unit) {
        val d = FileDialog(frame, "Save", FileDialog.SAVE).apply { file = name; isVisible = true }
        val f = d.file ?: return done(false)
        done(runCatching { File(d.directory, f).writeBytes(bytes) }.isSuccess)
    }

    override val canPickFolder get() = true

    override fun pickFolder(start: String, done: (String?) -> Unit) {
        val c = javax.swing.JFileChooser(File(start).takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))).apply {
            fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
            dialogTitle = tr("Download folder")
        }
        done(if (c.showOpenDialog(frame) == javax.swing.JFileChooser.APPROVE_OPTION) c.selectedFile.absolutePath else null)
    }

    override fun openFolder(path: String) {
        runCatching { File(path).mkdirs(); Desktop.getDesktop().open(File(path)) }
    }

    override fun openTextFile(done: (String?) -> Unit) {
        val d = FileDialog(frame, "Open", FileDialog.LOAD).apply { isVisible = true }
        val f = d.file ?: return done(null)
        done(runCatching { File(d.directory, f).readText() }.getOrNull())
    }

    override fun openTextFiles(done: (List<Pair<String, String>>) -> Unit) {
        val d = FileDialog(frame, "Open", FileDialog.LOAD).apply { isMultipleMode = true; isVisible = true }
        done(d.files.mapNotNull { f -> runCatching { f.name to f.readText() }.getOrNull() })
    }

    override fun setFullscreen(on: Boolean) {
        // the title bar and borders come off and the window covers the monitor; Java's own full screen keeps the title bar
        val f = frame
        if (f != null && WinFrame.fullscreen(f, on)) return
        window?.placement = if (on) WindowPlacement.Fullscreen else WindowPlacement.Floating
    }

    override fun titleBar(background: androidx.compose.ui.graphics.Color) {
        val f = frame ?: return
        WinFrame.titleBar(f, (background.red * 255).toInt(), (background.green * 255).toInt(), (background.blue * 255).toInt())
    }

    // the window's drawing surface, which has the keyboard focus, takes keys with or without the input method
    // (the one turned off is remembered: by the time it is turned back on the focus may be elsewhere)
    private var plain: java.awt.Component? = null
    override fun plainKeys(on: Boolean) {
        if (on) {
            plain = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner?.apply { enableInputMethods(false) }
        } else {
            plain?.enableInputMethods(true)
            plain = null
        }
    }

    private val translator = Translator(File(cacheDir.toString(), "translate"))
    override val canTranslate get() = translator.available
    override suspend fun translate(text: String, target: String) = translator.translate(text, target)

    // an invisible pointer while the video plays with its controls hidden
    override val blankPointer = PointerIcon(
        Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "none"),
    )
}

// a crash (also one before the window opens) is written to crash.log in the data folder and shown,
// so that "it closes right after start" comes with a reason that can be sent in
private var shown = false

fun crashed(where: String, e: Throwable) {
    val dir = File(System.getenv("APPDATA") ?: if (isMac) "$home/Library/Application Support" else linuxConfig, "Tubeless")
    val log = File(dir, "crash.log")
    val text = buildString {
        append("Tubeless ").append(System.getProperty("jpackage.app-version") ?: "dev").append(" — ").append(java.time.LocalDateTime.now()).append('\n')
        append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version")).append(' ').append(System.getProperty("os.arch"))
        append(", Java ").append(System.getProperty("java.version")).append(", ").append(where).append("\n\n")
        append(e.stackTraceToString()).append("\n")
    }
    runCatching { dir.mkdirs(); log.appendText(text) }
    System.err.print(text)
    // a message only when nothing of the app is on screen any more (a hiccup in a running window is just logged)
    if (shown || java.awt.Frame.getFrames().any { it.isVisible }) return
    shown = true
    runCatching {
        javax.swing.JOptionPane.showMessageDialog(
            null,
            "Tubeless stopped because of an error:\n${e.javaClass.simpleName}: ${e.message ?: ""}\n\nThe details are in\n${log.absolutePath}\nPlease attach that file to a bug report",
            "Tubeless",
            javax.swing.JOptionPane.ERROR_MESSAGE,
        )
    }
}

fun main() {
    app.tubeless.desktop.publik.Publik.start() // publik edition: the release self test (PUBLIK_SELF_TEST)
    Thread.setDefaultUncaughtExceptionHandler { t, e -> crashed("thread " + t.name, e) }
    // Linux: the window's WM_CLASS is "tubeless", so the dock / task bar matches it to the menu entry's icon
    // (StartupWMClass in dev.tubeless.app.desktop; needs --add-opens java.desktop/sun.awt.X11, set in the Linux build)
    if (System.getProperty("os.name").startsWith("Linux")) runCatching {
        val tk = java.awt.Toolkit.getDefaultToolkit()
        tk.javaClass.getDeclaredField("awtAppClassName").apply { isAccessible = true }.set(tk, "tubeless")
    }
    try {
        startApp()
    } catch (e: Throwable) {
        crashed("start", e)
        Runtime.getRuntime().halt(1)
    }
}

/** the app's cache folder: %LOCALAPPDATA%, ~/Library/Caches or the XDG cache folder, then Tubeless */
fun desktopCacheDir() = File(System.getenv("LOCALAPPDATA") ?: if (isMac) "$home/Library/Caches" else linuxCache, "Tubeless")

private fun startApp() {
    // an update downloaded earlier and still waiting (the app ended without a normal quit): it goes in now,
    // before any window, and the new version opens (AutoUpdate.kt)
    if (app.tubeless.Brand.REPO != null) {
        if (runCatching { AutoUpdate.init(desktopCacheDir()) }.onFailure { AutoUpdate.log("init: $it") }.getOrDefault(false)) Runtime.getRuntime().halt(0)
        AutoUpdate.installFeed()
    }
    // macOS: the title bar's light or dark look is fixed when the window system starts, so it is
    // chosen here from the saved theme (dark and black: dark; light: light; otherwise the system's)
    if (isMac) {
        val dir = File("$home/Library/Application Support", "Tubeless")
        val theme = runCatching { Regex(""""dark"\s*:\s*(\d)""").find(File(dir, "settings.json").readText())?.groupValues?.get(1) }.getOrNull()
        System.setProperty("apple.awt.application.appearance", when (theme) { "2", "3" -> "NSAppearanceNameDarkAqua"; "1" -> "NSAppearanceNameAqua"; else -> "system" })
    }
    // libmpv-2.dll: next to the installed app, or in desktop/resources/windows when run from Gradle;
    // on macOS the libmpv inside the app first, else Homebrew's mpv (Apple Silicon /opt/homebrew, Intel /usr/local)
    // or MacPorts' (/opt/local), which aren't on the default search path
    val bundled = System.getProperty("compose.application.resources.dir") ?: File("resources/windows").absolutePath
    System.setProperty("jna.library.path", if (isMac) "$bundled:/opt/homebrew/lib:/usr/local/lib:/opt/local/lib" else bundled)
    val platform = DesktopPlatform()
    // what nothing else plays: SABR (and the TV client's locked links) from JsHost, a JS engine inside this process,
    // started only when a video needs it; its formats are kept in the cache while they play. The old way, a hidden
    // Edge or Chrome page, is still there as a last resort behind TUBELESS_BROWSER_SABR=1.
    JsHost.libDir = File(platform.cacheDir.toString(), "javet")
    val browserSabr = env("TUBELESS_BROWSER_SABR") == "1" && BrowserSabr.browser() != null
    if (browserSabr || JsHost.available) {
        app.tubeless.engine.Sabr.dir = File(platform.cacheDir.toString(), "sabr").apply { deleteRecursively() }
        app.tubeless.engine.Sabr.host = if (browserSabr) BrowserSabr(File(platform.cacheDir.toString(), "sabr-browser")) else JsSabr()
        app.tubeless.engine.Sabr.only = System.getenv("TUBELESS_SABR_ONLY") != null
    }
    if (JsHost.available) app.tubeless.engine.Cipher.solver = JsCipher()
    val state = AppState(platform, Store(platform.dataDir))
    // the YouTube account (S3): Keychain / DPAPI / libsecret, Google sign-in in tools/signin-helper
    // macOS: Google's page inside the main window (libtubeless_webview); elsewhere the separate sign-in window
    val dataDir = File(platform.dataDir.toString())
    app.tubeless.engine.Accounts.log = signInLog(dataDir)
    val helper = HelperSignIn(dataDir)
    // the web view's store is per app bundle + profile, and every `java` run shares one bundle: a test run with its
    // own home gets its own stores, so it never sees (or signs out) the Google sign-in of the user's own run
    val storeTag = if (isolatedRun()) "t" + Integer.toHexString(dataDir.absolutePath.hashCode()) + "-" else ""
    val launcher = EmbeddedSignIn.load("Tubeless", helper.takeIf { it.available }, storeTag) ?: helper
    app.tubeless.ui.installAccounts(state, desktopSecrets(dataDir), launcher)
    DesktopPerks.install(state, platform)   // S5: stable volume / voice boost, E2E log, PiP window
    MemoryTrim.start { platform.mpv.state.value.playing || app.tubeless.desktop.JsHost.running }   // M3: freed native memory back to the system
    // S2 developer check: TUBELESS_AUTOPLAY=id1,id2 plays each and logs first-frame time, formats, RSS, browsers
    env("TUBELESS_AUTOPLAY")?.let { ids -> // publik edition: only once the person is past Sign in with publik
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { app.tubeless.desktop.publik.Gate.awaitPass(); PlayProbe.start(state, ids, File(platform.cacheDir.toString(), "playprobe.log")) }
    }
    // macOS Control Center and the media keys: what plays and its buttons
    MacMediaControls(state, File(platform.cacheDir.toString(), "nowplaying")).start()
    application {
        val s0 = state.store.settings.value
        // never larger than the screen's free area (a 1366x768 laptop, a 1024x768 VM): the saved or default
        // size is cut to it and the window centred, so the title bar and its edges stay on screen (smoke test, Windows)
        // (a saved inside plus the frame it had last time; corrected below once this start's frame is known)
        val frameW = if (s0.winContent) s0.winFrameW else 0
        val frameH = if (s0.winContent) s0.winFrameH else 0
        val want = if (s0.winW >= 400 && s0.winH >= 300) DpSize((s0.winW + frameW).dp, (s0.winH + frameH).dp) else DpSize(1280.dp, 820.dp)
        val free = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
            ?.takeIf { it.width >= 400 && it.height >= 300 }
        val tooBig = free != null && (want.width > free.width.dp || want.height > free.height.dp)
        val ws = rememberWindowState(
            size = if (free == null) want else DpSize(minOf(want.width, free.width.dp), minOf(want.height, free.height.dp)),
            position = if (tooBig) androidx.compose.ui.window.WindowPosition(androidx.compose.ui.Alignment.Center) else androidx.compose.ui.window.WindowPosition.PlatformDefault,
            placement = if (s0.winMax) WindowPlacement.Maximized else WindowPlacement.Floating,
        )
        platform.window = ws
        // the window's inside (its content, without the title bar and frame the system adds): what is saved and
        // brought back, so a window manager whose frame comes and goes (openbox, X11) can't shrink it at each start
        fun inside(): java.awt.Dimension? = (platform.frame as? javax.swing.RootPaneContainer)?.contentPane?.size?.takeIf { it.width >= 200 && it.height >= 150 }
        fun keepSize(max: Boolean) {
            val c = inside()
            val f = platform.frame
            state.store.settings.update {
                if (max) it.copy(winMax = true)
                else if (c == null || f == null) it.copy(winMax = false)
                else it.copy(winMax = false, winW = c.width, winH = c.height, winContent = true,
                    winFrameW = (f.width - c.width).coerceIn(0, 200), winFrameH = (f.height - c.height).coerceIn(0, 200))
            }
        }
        // M3 E2E: minimised while a video plays, the sound goes on (`background`); the QA driver's `window` command
        // (and "window 1024x700": that size, for the small-window layout checks)
        // QA: a key as the keyboard sends it (through the window's own key handling), and the window's sizes
        app.tubeless.ui.Parity.key = { k ->
            val code = when (k.lowercase()) { "escape", "esc" -> java.awt.event.KeyEvent.VK_ESCAPE; "enter" -> java.awt.event.KeyEvent.VK_ENTER; else -> null }
            platform.frame?.let { f ->
                if (code != null) javax.swing.SwingUtilities.invokeLater {
                    val to = f.mostRecentFocusOwner ?: f
                    for (id in listOf(java.awt.event.KeyEvent.KEY_PRESSED, java.awt.event.KeyEvent.KEY_RELEASED))
                        to.dispatchEvent(java.awt.event.KeyEvent(to, id, System.currentTimeMillis(), 0, code, java.awt.event.KeyEvent.CHAR_UNDEFINED))
                }
            }
        }
        app.tubeless.ui.Parity.windowInfo = {
            val f = platform.frame
            val c = (f as? javax.swing.RootPaneContainer)?.contentPane?.size
            "outer=${f?.width}x${f?.height} inside=${c?.width}x${c?.height} placement=${ws.placement}"
        }
        app.tubeless.ui.Parity.window = { a ->
            val wh = a.split('x').mapNotNull { it.toIntOrNull() }
            when {
                a == "min" -> ws.isMinimized = true
                wh.size == 2 -> { ws.isMinimized = false; ws.size = DpSize(wh[0].dp, wh[1].dp) }
                else -> ws.isMinimized = false
            }
        }
        androidx.compose.runtime.LaunchedEffect(ws) {
            androidx.compose.runtime.snapshotFlow { ws.isMinimized }.collectLatest { min ->
                if (!min || !platform.mpv.state.value.playing) return@collectLatest
                val from = platform.mpv.state.value.positionMs
                kotlinx.coroutines.delay(4_000)
                val st = platform.mpv.state.value
                app.tubeless.ui.E2E.log("background", "how" to "minimized", "playing" to st.playing, "advancedMs" to (st.positionMs - from))
            }
        }
        val closeApp = {
            when (ws.placement) {
                WindowPlacement.Maximized -> keepSize(true)
                WindowPlacement.Floating -> keepSize(false)
                else -> {}
            }
            state.playback.close()
            state.store.flush()
            platform.mpv.shutdown()
            app.tubeless.ui.E2E.log("quit")
            exitApplication()
        }
        // the QA driver's `quit`: the same way out as closing the window (smoke tests)
        app.tubeless.ui.Parity.quit = closeApp
        // "Restart" in the update hint: the same way out, then the new version opens
        AutoUpdate.quit = closeApp
        Window(
            onCloseRequest = closeApp,
            state = ws,
            title = "Tubeless",
            icon = androidx.compose.ui.res.painterResource("icon.png"),
            onPreviewKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) false
                // typing in the masthead's search box (S7): the keys are the text's, not the player's
                else if (app.tubeless.ui.WebTyping.active && e.key != Key.Escape && e.key != Key.F11) false
                else when (e.key) {
                    // Esc is handled after the page had it (onKeyEvent below): an open dialog or menu closes first
                    Key.Escape -> false
                    Key.F11 -> { state.setFull(!state.fullscreen); true }
                    Key.F5 -> { state.reload.value++; true }
                    // back and forward as in a browser: Alt+Left/Right, on a Mac also Cmd+[ and Cmd+]
                    Key.DirectionLeft, Key.DirectionRight, Key.LeftBracket, Key.RightBracket -> {
                        val arrow = e.key == Key.DirectionLeft || e.key == Key.DirectionRight
                        val back = e.key == Key.DirectionLeft || e.key == Key.LeftBracket
                        when {
                            // S5: Option+← / Option+→ on a video with chapters: the chapter before or after (YouTube's)
                            arrow && e.isAltPressed && !platform.tv && (state.fullscreen || state.current is Screen.Watch) &&
                                app.tubeless.ui.playerChapterKey(state, !back) -> true
                            !platform.tv && (if (arrow) e.isAltPressed else e.isMetaPressed) -> { if (back) state.back() else state.forward(); true }
                            platform.tv -> false
                            state.current is Screen.Shorts -> state.shortsKeys?.invoke(e.key) ?: false
                            state.fullscreen || state.current is Screen.Watch -> playerKey(state, e.key)
                            else -> false
                        }
                    }
                    // the player's keys (space, arrows, J/K/L, F, M) where a video is on screen
                    else -> when {
                        platform.tv -> false
                        // T: theater mode on the watch page (S7, the website layout)
                        e.key == Key.T && state.current is Screen.Watch && !state.fullscreen && !e.isCtrlPressed && !e.isMetaPressed && !e.isAltPressed ->
                            { app.tubeless.ui.WebWatch.theater = !app.tubeless.ui.WebWatch.theater; true }
                        state.current is Screen.Shorts -> state.shortsKeys?.invoke(e.key) ?: false
                        state.fullscreen || state.current is Screen.Watch ->
                            // < and > by the character (an AZERTY or AltGr layout puts them elsewhere), then the keys by place
                            playerSpeedChar(state, e.utf16CodePoint) ||
                                !e.isCtrlPressed && !e.isMetaPressed && !e.isAltPressed && playerKey(state, e.key, e.isShiftPressed)
                        else -> false
                    }
                }
            },
            // Esc reaches the window only when nothing on screen took it (a dialog, a menu, the search box's
            // suggestions close on their own): it leaves the window's own full screen (macOS's green button),
            // else goes back. The TV layout (TUBELESS_TV) takes Esc as the remote's Back itself.
            onKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown || e.key != Key.Escape || platform.tv) false
                else if (!state.fullscreen && ws.placement == WindowPlacement.Fullscreen) { ws.placement = WindowPlacement.Floating; true }
                else state.back()
            },
        ) {
            if (platform.frame !== window) {
                platform.frame = window
                WinFrame.darkTitleBar(window)
            }
            // the saved inside comes back once the system's frame is known (its size shows only after the window is
            // up); then the size and whether it is maximised are kept as they change (S7), so they come back however
            // the app ends (Cmd+Q, a crash), not only when the window is closed
            androidx.compose.runtime.LaunchedEffect(window) {
                val s = state.store.settings.value
                if (s.winContent && s.winW >= 400 && s.winH >= 300 && ws.placement == WindowPlacement.Floating) {
                    for (i in 0 until 8) {
                        kotlinx.coroutines.delay(if (i == 0) 300 else 200)
                        val c = window.contentPane.size
                        if (c.width <= 0 || !window.isShowing) continue
                        val dw = s.winW - c.width
                        val dh = s.winH - c.height
                        if (kotlin.math.abs(dw) <= 1 && kotlin.math.abs(dh) <= 1) break
                        val free = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
                        val w = (window.width + dw).let { if (free != null && free.width >= 400) minOf(it, free.width) else it }
                        val h = (window.height + dh).let { if (free != null && free.height >= 300) minOf(it, free.height) else it }
                        if (w == window.width && h == window.height) break
                        ws.size = DpSize(w.dp, h.dp)
                    }
                }
                androidx.compose.runtime.snapshotFlow { ws.size to ws.placement }.collectLatest { (_, pl) ->
                    kotlinx.coroutines.delay(400)
                    if (pl == WindowPlacement.Fullscreen) return@collectLatest
                    keepSize(pl == WindowPlacement.Maximized)
                }
            }
            // the mouse's side buttons go back and forward
            @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { ev ->
                    when (ev.button) {
                        PointerButton.Back -> { state.back(); ev.changes.forEach { it.consume() } }
                        PointerButton.Forward -> { state.forward(); ev.changes.forEach { it.consume() } }
                        else -> {}
                    }
                },
            ) { app.tubeless.desktop.publik.PublikGate { App(state) } } // publik edition: Sign in with publik first
        }
    }
}
