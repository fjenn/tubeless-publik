// SPDX-License-Identifier: GPL-3.0-or-later
// publik edition: "Sign in with publik", shown instead of the app until the person is signed in
// (publik/README.md). Like publik's phone module (publikhq.com/sdk/publik.rn.md: ensureSignedIn, PublikGate.tsx,
// PublikSignIn.tsx) there is no way past it, and the sign-in runs inside the app: publik's page in a full-screen
// web view that keeps no publik cookie or storage, opens no other app, and closes at /embed/done. No browser opens.
// Tubeless uses no AI, so there is no plan screen. The words are publik's own.
package app.tubeless.android.publik

import android.annotation.SuppressLint
import android.app.Application
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.tubeless.android.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    /** publik's sign-in page while the web view is open */
    var signInUrl by mutableStateOf<String?>(null)
        private set
    /** true once the person is signed in: the app shows itself */
    var passed by mutableStateOf(false)
        private set

    private var pressed: CompletableDeferred<String>? = null
    private var viewEnded: CompletableDeferred<String>? = null
    private var started = false

    private val waiting = mutableListOf<() -> Unit>()

    /** Runs [block] once the person is signed in (now, when they are): the app's own first questions come after the gate. */
    fun afterPass(block: () -> Unit) { if (passed) block() else waiting += block }

    fun press(id: String) { pressed?.complete(id) }

    /** publik confirmed this run (GET /wallet said claimed): for the parts that run without the gate's screen */
    @Volatile private var confirmed = false
    /** true once publik said "claimed" in this run (the gate passed, or [confirm] asked) */
    val allowed: Boolean get() = passed || confirmed

    /**
     * For what can start without the app's window (Android Auto, Assistant, other media browsers): publik must say
     * "claimed" now; no stored flag lets anything in, and offline nothing does. Asks publik at most once a minute.
     */
    suspend fun confirm(): Boolean {
        if (allowed) return true
        val now = System.currentTimeMillis()
        if (now - lastAsked < 60_000) return false
        lastAsked = now
        return withContext(Dispatchers.IO) {
            val stored = Publik.load() ?: return@withContext false
            val ok = runCatching { Publik.readWallet(stored.key).wallet?.claimed == true }.getOrDefault(false)
            if (ok) confirmed = true
            ok
        }
    }
    @Volatile private var lastAsked = 0L
    fun endSignIn(result: String) { signInUrl = null; viewEnded?.complete(result) }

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

    /** The phone's sign-in: publik's page in the full-screen web view; "done" at /embed/done, "closed" on Close or Back. */
    private suspend fun signIn(url: String): String {
        val d = CompletableDeferred<String>()
        viewEnded = d
        signInUrl = url
        return d.await()
    }

    /** the gate's own scope (not the composition's): a recreated activity (rotation, font change) observes it, never restarts it */
    private val scope = MainScope()

    /** Starts the gate once per process, in its own scope (like the iPhone's PublikGate). */
    fun start(app: Application) {
        if (started) return
        started = true
        scope.launch { run(app) }
    }

    /** publik's gate (ensureSignedIn): a key for this phone and a signed-in publik account; then usage counting. */
    private suspend fun run(app: Application) {
        var signNote: String? = null
        var refused = 0
        while (true) {
            val stored: Publik.Stored = withContext(Dispatchers.IO) { Publik.load() }
                ?: when (val p = withContext(Dispatchers.IO) { Publik.provision() }) {
                    is Publik.Provisioned.Failed -> { ask(unreachableScreen(p.message)); continue }
                    is Publik.Provisioned.Ok -> p.stored
                }
            val r = try { withContext(Dispatchers.IO) { Publik.readWallet(stored.key) } } catch (e: Exception) {
                // publik did not answer: Retry (no way in from the stored flag, offline included)
                ask(unreachableScreen(null)); continue
            }
            if (r.code == 401 || r.code == 403) {
                // publik refused the key: forget it and set the phone up again, once; a second refusal waits for Retry
                withContext(Dispatchers.IO) { Publik.forget() }
                if (++refused < 2) continue
                refused = 0
                ask(unreachableScreen(r.message ?: "publik did not accept the key of this phone.")); continue
            }
            refused = 0
            val w = r.wallet ?: run { ask(unreachableScreen(r.message)); null } ?: continue
            if (stored.claimed != w.claimed) withContext(Dispatchers.IO) { runCatching { Publik.save(stored.copy(claimed = w.claimed)) } }
            if (!w.claimed) {
                val a = ask(signInScreen(signNote))
                val embed = Publik.embedUrlFor(w.embedUrl ?: stored.embedUrl, w.claimUrl ?: stored.claimUrl)
                if (a == "sign_in") {
                    signNote = if (embed == null) SIGN_IN_NO_LINK else null
                    if (embed != null && signIn(embed) == "done") screen = signingInScreen // then read GET /wallet again
                }
                continue
            }
            break
        }
        // USES_AI is false: no plan screen, no stored choice
        screen = null
        passed = true
        Publik.startTelemetry(app)
        waiting.toList().also { waiting.clear() }.forEach { runCatching(it) }
    }
}

/** publik edition: the app's content, behind Sign in with publik until the person is signed in. */
@Composable
fun PublikGate(content: @Composable () -> Unit) {
    if (Gate.passed) {
        content()
        return
    }
    val app = LocalContext.current.applicationContext as Application
    LaunchedEffect(Unit) { Gate.start(app) }
    GateView(Gate.screen)
    Gate.signInUrl?.let { PublikSignIn(it) }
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
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.size(72.dp))
            }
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

/** publik's sign-in page, full screen, inside the app (PublikSignIn.tsx). */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PublikSignIn(url: String) {
    val ended = remember(url) { booleanArrayOf(false) }
    fun end(result: String, view: WebView?) {
        if (ended[0]) return
        ended[0] = true
        view?.let { forgetPublik(it) }
        Gate.endSignIn(result)
    }
    BackHandler { end("closed", null) }
    Column(Modifier.fillMaxSize().background(Color.White).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
            Text("Close", color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { end("closed", null) }.padding(12.dp))
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.setSupportMultipleWindows(false) // a link that asks for a new window loads here, never in another app
                    settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                    webViewClient = object : WebViewClient() {
                        // https only; a refused URL goes nowhere (no other app opens)
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                            !request.url.toString().startsWith("https://")
                        override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) { if (Publik.isEmbedDoneUrl(u)) end("done", view) }
                        override fun onPageFinished(view: WebView, u: String?) { if (Publik.isEmbedDoneUrl(u)) end("done", view) }
                        // a page that moves on by itself (history.pushState) reaches /embed/done without a new load
                        override fun doUpdateVisitedHistory(view: WebView, u: String?, isReload: Boolean) { if (Publik.isEmbedDoneUrl(u)) end("done", view) }
                    }
                    loadUrl(url)
                }
            },
            onRelease = { forgetPublik(it); it.destroy() },
        )
    }
}

/** A web view that keeps nothing of publik: its cookies and storage go once the sign-in ends (the app's other web views keep theirs). */
private fun forgetPublik(view: WebView) {
    runCatching {
        view.clearCache(true)
        view.clearHistory()
        val cm = CookieManager.getInstance()
        cm.getCookie(Publik.ORIGIN)?.split(";")?.map { it.substringBefore("=").trim() }?.filter { it.isNotEmpty() }?.forEach { name ->
            cm.setCookie(Publik.ORIGIN, "$name=; Max-Age=0; Path=/")
            cm.setCookie(Publik.ORIGIN, "$name=; Max-Age=0; Path=/; Domain=publikhq.com")
        }
        cm.flush()
        WebStorage.getInstance().deleteOrigin(Publik.ORIGIN)
    }
}
