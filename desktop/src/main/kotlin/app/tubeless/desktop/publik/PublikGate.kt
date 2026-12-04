// SPDX-License-Identifier: GPL-3.0-or-later
// publik edition: "Sign in with publik", shown in the app window instead of the app until the person is
// signed in (publik/README.md). Like publik's module there is no way past it. The flow is the module's
// (publikhq.com/sdk/publik.rs.md, ensure_signed_in): a key for this computer, then a signed-in publik
// account, signed in inside the app (PublikWebView.kt; the browser only without it); Tubeless uses no
// AI, so there is no plan screen. The words are publik's own.
package app.tubeless.desktop.publik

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** One screen of the gate. Buttons are (id, label). */
data class GateScreen(val id: String, val title: String, val body: String, val note: String? = null, val buttons: List<Pair<String, String>>)

object Gate {
    const val SIGN_IN_TITLE = "Sign in with publik"
    /** the sign-in runs inside the app (publik-webview); no browser opens */
    const val SIGN_IN_BODY = "This app uses your publik account. Click Sign in with publik and sign in here. No browser opens."
    /** only without the in-app web view: the sign-in opens in the browser */
    const val SIGN_IN_BODY_BROWSER = "This app uses your publik account. Click Sign in with publik, then sign in in your browser. This window continues when you are signed in."
    const val SIGN_IN_WAITING = "Waiting for you to sign in in your browser."
    const val SIGN_IN_TIMED_OUT = "No sign-in after 10 minutes. Click Sign in with publik to try again."

    /** What the window shows: null while the gate looks (a blank screen), the screen otherwise. */
    var screen by mutableStateOf<GateScreen?>(null)
        private set
    /** True once the person is signed in: the app shows itself. */
    var passed by mutableStateOf(false)
        private set

    private val passedSignal = CompletableDeferred<Unit>()
    /** Returns once the person is past the gate (what starts on its own, such as TUBELESS_AUTOPLAY, waits for it). */
    suspend fun awaitPass() = passedSignal.await()

    private val presses = Channel<String>(Channel.CONFLATED)
    private var started = false

    fun press(id: String) { presses.trySend(id) }

    fun signInScreen(note: String?, browser: Boolean = true) =
        GateScreen("sign_in", SIGN_IN_TITLE, if (browser) SIGN_IN_BODY_BROWSER else SIGN_IN_BODY, note, listOf("sign_in" to "Sign in with publik"))
    /** after the sign-in window reached /embed/done: a spinner, no button, while GET /wallet confirms it */
    private val signingInScreen = GateScreen("signing_in", "Signing you in…", "", null, emptyList())
    fun unreachableScreen(message: String?) =
        GateScreen("unreachable", SIGN_IN_TITLE, message?.takeIf { it.isNotBlank() } ?: Publik.UNREACHABLE, null, listOf("retry" to "Retry"))

    /** Shows [s] until a button is pressed. */
    private suspend fun ask(s: GateScreen): String {
        while (presses.tryReceive().isSuccess) Unit
        screen = s
        return presses.receive()
    }

    /** Looks at the wallet every 3 seconds, 200 times (10 minutes); true once the person signed in. */
    private fun CoroutineScopeHolder.poll(key: String): CompletableDeferred<Boolean> {
        val done = CompletableDeferred<Boolean>()
        job = scope.launch(Dispatchers.IO) {
            repeat(200) {
                delay(3_000)
                val w = runCatching { Publik.readWallet(key) }.getOrNull()
                if (w is Publik.Wallet.Ok && Publik.isClaimed(w.body)) { done.complete(true); return@launch }
            }
            done.complete(false)
        }
        return done
    }

    private class CoroutineScopeHolder(val scope: kotlinx.coroutines.CoroutineScope) { var job: Job? = null }

    /** Waits on the sign-in screen until the wallet says "claimed"; the button opens publik in the browser. */
    private suspend fun waitForSignIn(key: String, wallet: JsonObject) = coroutineScope {
        val h = CoroutineScopeHolder(this)
        var note: String? = null
        var poller: CompletableDeferred<Boolean>? = h.poll(key)
        while (presses.tryReceive().isSuccess) Unit
        while (true) {
            screen = signInScreen(note)
            val p = poller
            val event = select<String> {
                presses.onReceive { it }
                if (p != null) p.onAwait { if (it) "claimed" else "timeout" }
            }
            when (event) {
                "claimed" -> { h.job?.cancel(); return@coroutineScope }
                "timeout" -> { poller = null; note = SIGN_IN_TIMED_OUT }
                "sign_in" -> {
                    openInBrowser(Publik.claimUrl(wallet))
                    h.job?.cancel()
                    poller = h.poll(key)
                    note = SIGN_IN_WAITING
                }
            }
        }
    }

    private fun openInBrowser(url: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://127.0.0.1") && !url.startsWith("http://localhost")) return
        val ok = runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)); true }.getOrDefault(false)
        if (!ok) runCatching {
            val os = System.getProperty("os.name")
            when {
                os.startsWith("Mac") -> ProcessBuilder("open", url).start()
                os.startsWith("Windows") -> ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start()
                else -> ProcessBuilder("xdg-open", url).start()
            }
        }
    }

    /**
     * publik's gate: a key for this computer (provisioning one if needed) and a signed-in publik account.
     * Returns only when both are there; usage counting starts after it.
     */
    private suspend fun ensureSignedIn() {
        var wiped = false
        var inAppFailed = false
        while (true) {
            val key = try {
                withContext(Dispatchers.IO) { Publik.key() ?: Publik.provision() }
            } catch (e: Exception) {
                ask(unreachableScreen(e.message)); continue
            }
            val wallet = when (val w = runCatching { withContext(Dispatchers.IO) { Publik.readWallet(key) } }.getOrElse { null }) {
                null -> { ask(unreachableScreen(Publik.UNREACHABLE)); continue }
                is Publik.Wallet.Ok -> w.body
                is Publik.Wallet.Refused -> {
                    // a stored key publik no longer knows: start this computer over
                    if (w.code == 401 && System.getenv("PUBLIK_API_KEY").isNullOrBlank() && !wiped) {
                        wiped = true
                        withContext(Dispatchers.IO) { Publik.writeCredential(JsonObject(emptyMap())) }
                        continue
                    }
                    ask(unreachableScreen(w.message ?: Publik.UNREACHABLE)); continue
                }
            }
            if (!Publik.isClaimed(wallet)) {
                // the sign-in inside the app; then GET /wallet again. Only without the web view: the browser,
                // checking every 3 seconds for at most 10 minutes
                val embed = Publik.embedUrl(wallet)
                if (!inAppFailed && embed != null && PublikWebView.exe != null) {
                    if (ask(signInScreen(null, browser = false)) == "sign_in") {
                        when (withContext(Dispatchers.IO) { PublikWebView.signIn(embed) }) {
                            null -> inAppFailed = true
                            "done" -> screen = signingInScreen
                        }
                    }
                } else {
                    waitForSignIn(key, wallet)
                }
                continue
            }
            // USES_AI is false: no plan screen, no stored choice
            return
        }
    }

    /** Runs the gate once per app run. */
    suspend fun run() {
        if (started) return
        started = true
        ensureSignedIn()
        screen = null
        passed = true
        passedSignal.complete(Unit)
        Publik.startTelemetry()
    }
}

/** publik edition: the app's window content, behind Sign in with publik until the person is signed in. */
@Composable
fun PublikGate(content: @Composable () -> Unit) {
    if (Gate.passed) {
        content()
        return
    }
    LaunchedEffect(Unit) { Gate.run() }
    GateView(Gate.screen)
}

private val Accent = Color(0xFFF7971D)

@Composable
private fun GateView(screen: GateScreen?) {
    Box(
        Modifier.fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF2A1A08), Color(0xFF121212), Color.Black), radius = 1400f))
            // nothing behind the gate takes a click
            .clickable(interactionSource = MutableInteractionSource(), indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        if (screen == null) return@Box
        if (screen.buttons.isEmpty()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                androidx.compose.material3.CircularProgressIndicator(color = Accent)
                Text(screen.title, color = Color(0xFFB3B3B3), fontSize = 16.sp, textAlign = TextAlign.Center)
            }
            return@Box
        }
        Column(
            Modifier.widthIn(max = 440.dp).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Image(painterResource("icon.png"), null, Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)))
            Text(screen.title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(screen.body, color = Color(0xFFB3B3B3), fontSize = 16.sp, lineHeight = 24.sp, textAlign = TextAlign.Center)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                screen.buttons.forEachIndexed { i, (id, label) ->
                    val primary = i == 0
                    Box(
                        Modifier.height(48.dp).clip(RoundedCornerShape(50))
                            .then(if (primary) Modifier.background(Accent) else Modifier.border(1.dp, Color(0xFF727272), RoundedCornerShape(50)))
                            .clickable { Gate.press(id) }
                            .padding(horizontal = 32.dp),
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
