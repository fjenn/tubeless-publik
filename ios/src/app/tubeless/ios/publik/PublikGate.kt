// SPDX-License-Identifier: GPL-3.0-or-later
// publik edition: "Sign in with publik", shown instead of the app until the person is signed in
// (publik/README.md). Like publik's phone module (publikhq.com/sdk/publik.rn.md: ensureSignedIn, PublikGate.tsx,
// PublikSignIn.tsx) there is no way past it, and the sign-in runs inside the app: publik's page in a full-screen
// web view with a data store that keeps nothing, no new windows, closing at /embed/done. No browser opens.
// Tubeless uses no AI, so there is no plan screen. The words are publik's own. Same flow as the Android gate.
package app.tubeless.ios.publik

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSDate
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.UIKit.UIAction
import platform.UIKit.UIApplication
import platform.UIKit.UIBarButtonItem
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowLevelAlert
import platform.UIKit.UINavigationController
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.UIKit.navigationItem
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore

/** One screen of the gate. Buttons are (id, label). */
data class GateScreen(val id: String, val title: String, val body: String, val note: String? = null, val buttons: List<Pair<String, String>>)

object Gate {
    const val TITLE = "Sign in with publik"
    /** a phone says Tap; the sign-in runs inside the app */
    const val SIGN_IN_BODY = "This app uses your publik account. Tap Sign in with publik and sign in here. No browser opens."
    const val SIGN_IN_NO_LINK = "publik did not send a sign-in link for this phone. Tap Sign in with publik to try again."

    /** null while the gate looks (a spinner), else the screen */
    var screen by mutableStateOf<GateScreen?>(null)
        private set
    /** true once the person is signed in: the app shows itself */
    var passed by mutableStateOf(false)
        private set

    private var pressed: CompletableDeferred<String>? = null
    private var started = false

    fun press(id: String) { pressed?.complete(id) }

    private val waiting = mutableListOf<() -> Unit>()
    /** Runs [block] once the person is signed in (now, when they are): nothing the app starts by itself comes before the gate. */
    fun afterPass(block: () -> Unit) { if (passed) block() else waiting += block }

    private fun signInScreen(note: String?) = GateScreen("sign_in", TITLE, SIGN_IN_BODY, note, listOf("sign_in" to "Sign in with publik"))
    /** after the sign-in page reached /embed/done: a spinner, no button, while GET /wallet confirms it */
    private val signingInScreen = GateScreen("signing_in", "Signing you in…", "", null, emptyList())
    private fun unreachableScreen(message: String?) = GateScreen("unreachable", TITLE, message ?: Publik.UNREACHABLE, null, listOf("retry" to "Retry"))

    /** Shows [s] until a button is tapped. */
    private suspend fun ask(s: GateScreen): String {
        val d = CompletableDeferred<String>()
        pressed = d
        screen = s
        return d.await()
    }

    private val scope = kotlinx.coroutines.MainScope()

    /** Starts the gate once, in its own scope (not the composition's). */
    fun start() {
        if (started) return
        started = true
        scope.launch { run() }
    }

    /** publik's gate (ensureSignedIn): a key for this phone and a signed-in publik account; then usage counting. */
    private suspend fun run() {
        var signNote: String? = null
        var refused = 0
        while (true) {
            val stored: Publik.Stored = Publik.load()
                ?: when (val p = Publik.provision()) {
                    is Publik.Provisioned.Failed -> { ask(unreachableScreen(p.message)); continue }
                    is Publik.Provisioned.Ok -> p.stored
                }
            val r = try { Publik.readWallet(stored.key) } catch (e: Exception) {
                // publik did not answer: Retry (no way in from the stored flag, offline included)
                ask(unreachableScreen(null)); continue
            }
            if (r.code == 401 || r.code == 403) {
                // publik refused the key: forget it and set the phone up again, once; a second refusal waits for Retry
                Publik.forget()
                if (++refused < 2) continue
                refused = 0
                ask(unreachableScreen(r.message ?: "publik did not accept the key of this phone.")); continue
            }
            refused = 0
            val w = r.wallet ?: run { ask(unreachableScreen(r.message)); null } ?: continue
            if (stored.claimed != w.claimed) runCatching { Publik.save(stored.copy(claimed = w.claimed)) }
            println("publik-gate: wallet ${r.code} claimed=${w.claimed}")
            if (!w.claimed) {
                val a = ask(signInScreen(signNote))
                val embed = Publik.embedUrlFor(w.embedUrl ?: stored.embedUrl, w.claimUrl ?: stored.claimUrl)
                if (a == "sign_in") {
                    signNote = if (embed == null) SIGN_IN_NO_LINK else null
                    if (embed != null) {
                        val end = signIn(embed) // "done" or "closed": read GET /wallet again
                        println("publik-gate: sign-in ended: $end")
                        if (end == "done") screen = signingInScreen
                    }
                }
                continue
            }
            break
        }
        // USES_AI is false: no plan screen, no stored choice
        screen = null
        passed = true
        waiting.toList().also { waiting.clear() }.forEach { runCatching(it) }
        Publik.startTelemetry()
    }
}

/** publik edition: the app's content, behind Sign in with publik until the person is signed in. */
@Composable
fun PublikGate(content: @Composable () -> Unit) {
    if (Gate.passed) {
        content()
        return
    }
    // the gate runs outside the composition: a full-screen sheet over the app (the sign-in) or a recomposition must
    // never cancel it halfway (a cancelled sign-in closed its sheet at once)
    LaunchedEffect(Unit) { Gate.start() }
    // the simulator check: `-publik-tap-sign-in` taps Sign in with publik once it shows (no input from a script there)
    val tap = remember { "-publik-tap-sign-in" in platform.Foundation.NSProcessInfo.processInfo.arguments.map { it.toString() } }
    LaunchedEffect(Gate.screen?.id) { if (tap && Gate.screen?.id == "sign_in") { delay(1_000); Gate.press("sign_in") } }
    GateView(Gate.screen)
}

private val Accent = Color(0xFFF7971D)

@Composable
private fun GateView(screen: GateScreen?) {
    Box(
        Modifier.fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF2A1A08), Color(0xFF121212), Color.Black), radius = 1400f))
            .clickable(interactionSource = MutableInteractionSource(), indication = null) {}
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        if (screen == null) {
            CircularProgressIndicator(color = Accent)
            return@Box
        }
        if (screen.buttons.isEmpty()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(color = Accent)
                Text(screen.title, color = Color(0xFFB3B3B3), fontSize = 16.sp, textAlign = TextAlign.Center)
            }
            return@Box
        }
        Column(
            Modifier.widthIn(max = 440.dp).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            app.tubeless.ui.Logo(Modifier.padding(bottom = 8.dp))
            Text(screen.title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(screen.body, color = Color(0xFFB3B3B3), fontSize = 16.sp, lineHeight = 24.sp, textAlign = TextAlign.Center)
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                screen.buttons.forEachIndexed { i, (id, label) ->
                    val primary = i == 0
                    Box(
                        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(50))
                            .then(if (primary) Modifier.background(Accent) else Modifier.border(1.dp, Color(0xFF727272), RoundedCornerShape(50)))
                            .clickable { Gate.press(id) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, color = if (primary) Color.Black else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            screen.note?.let { Text(it, color = Color(0xFFB3B3B3), fontSize = 14.sp, textAlign = TextAlign.Center) }
        }
    }
}


/**
 * publik's sign-in page, full screen, inside the app (PublikSignIn.tsx): a WKWebView with a data store that keeps
 * nothing (no cookie or storage of publik outlives it; the YouTube account's web views are separate), no UI delegate
 * (a link that asks for a new window opens nothing), https only. "done" once a publik /embed/done page shows,
 * "closed" on Close.
 */
private suspend fun signIn(url: String): String = withContext(Dispatchers.Main) {
    val cfg = WKWebViewConfiguration()
    cfg.websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
    val w = WKWebView(frame = CGRectMake(0.0, 0.0, 390.0, 844.0), configuration = cfg)
    w.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
    val page = UIViewController(nibName = null, bundle = null)
    page.view = w
    page.title = Gate.TITLE
    var closed = false
    page.navigationItem.rightBarButtonItem = UIBarButtonItem(primaryAction = UIAction.actionWithTitle("Close", null, null) { _ -> closed = true })
    val nav = UINavigationController(rootViewController = page)
    // its own window over the app's: the app's root is a SwiftUI host, which may close a sheet UIKit put over it when
    // its own state changes (the sign-in then closed by itself the moment it opened)
    val base = UIApplication.sharedApplication.keyWindow ?: UIApplication.sharedApplication.windows.firstOrNull() as? UIWindow
    val scene = base?.windowScene
    if (scene == null) { println("publik-signin: no window to show the sign-in"); return@withContext "closed" }
    val sheet = UIWindow(windowScene = scene)
    sheet.rootViewController = nav
    sheet.windowLevel = UIWindowLevelAlert
    sheet.makeKeyAndVisible()
    println("publik-signin: shown in its own window")
    w.loadRequest(NSURLRequest(uRL = NSURL(string = url)))
    val result = try {
        var r = "closed"
        var last: String? = null
        while (!closed) {
            val now = w.URL?.absoluteString
            if (now != last) { println("publik-signin: page ${now?.substringBefore('?')?.replace(Regex("/claim/[^/]+"), "/claim/…")}"); last = now }
            if (Publik.isEmbedDoneUrl(now)) {
                // close once the done page has loaded (publik's module: !nav.loading), so its own requests are over
                var waited = 0
                while (w.loading && waited < 10_000) { delay(250); waited += 250 }
                r = "done"; break
            }
            if (now != null && !now.startsWith("https://") && now != "about:blank") w.stopLoading()
            delay(250)
        }
        println("publik-signin: end $r")
        r
    } catch (e: kotlinx.coroutines.CancellationException) {
        println("publik-signin: cancelled"); throw e
    } finally {
        w.stopLoading()
        sheet.hidden = true
        sheet.rootViewController = null
        base.makeKeyWindow()
        cfg.websiteDataStore.removeDataOfTypes(WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince = NSDate(timeIntervalSinceReferenceDate = -1.0e9)) {}
    }
    result
}
