// SPDX-License-Identifier: GPL-3.0-or-later
// publik edition: publik's sign-in and usage counting for Tubeless on iPhone and iPad (publik/README.md).
//
// Only fjenn/tubeless-publik has this file. Tubeless's own Kotlin/Native copy of publik's phone module
// (publikhq.com/sdk/publik.rn.md), the same as the Android one (android/.../publik/Publik.kt), with the same
// endpoints, stored values, request bodies, screens and words:
// - install: POST /api/v1/installs gives this phone a key, kept in the iOS Keychain (this app's own items);
// - wallet: GET /api/v1/wallet says whether the person signed in (claim_state "claimed");
// - usage counting: POST /api/v1/telemetry, "app_opened" after the gate, then "active_session" every 30 minutes
//   while the app is in the foreground, with "os": "ios"; publik/consent.json {"usage": false} in the app's
//   Application Support folder turns it off.
// The gate's screens and the in-app sign-in are PublikGate.kt.
package app.tubeless.ios.publik

import app.tubeless.Brand as TubelessBrand
import app.tubeless.engine.Net
import app.tubeless.ios.Keychain
import app.tubeless.ui.VERSION as APP_VERSION_MAIN
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIDevice

/** This app on publik (its listing's slug). publik's scanner looks for this literal in this file. */
const val APP_SLUG = "tubeless"

/** Tubeless calls no AI model: signed-in people never see a plan screen and no choice is stored. */
const val USES_AI = false

object Publik {
    const val ORIGIN = "https://publikhq.com"
    const val INSTALLS_PATH = "/api/v1/installs"
    const val WALLET_PATH = "/api/v1/wallet"
    const val TELEMETRY_PATH = "/api/v1/telemetry"
    const val OS = "ios"
    const val TELEMETRY_INTERVAL_SECONDS = 1_800L

    const val UNREACHABLE = "publik is not reachable. Check your connection."
    const val NO_TOKEN = "This build has no publik app token. Ask the developer for a new build."

    private const val INSTALL_KEY = "publik.install"
    private const val TELEMETRY_ID_KEY = "publik.telemetry_install_id"

    private val secrets by lazy { Keychain() }
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** A text file in the app bundle (publik-app-token.txt, publik-version.txt), or "". */
    private fun bundled(name: String): String {
        val path = NSBundle.mainBundle.pathForResource(name, "txt") ?: return ""
        return (NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null) ?: "").trim()
    }

    /** Call once at start (MainViewController), before the gate. */
    fun init() {
        TubelessBrand.PUBLIK_VERSION = appVersion // the update check compares against the publik version
    }

    /** publik's app token (committed in the repository, public by design): only pat_ tokens. */
    val appToken: String? get() = bundled("publik-app-token").takeIf { it.startsWith("pat_") }

    /** The version publik is told about: publik-version.txt (a publik-only version such as 1.0.8.1), else the app's. */
    val appVersion: String get() = bundled("publik-version").ifEmpty { APP_VERSION_MAIN }

    // -----------------------------------------------------------------------------------------
    // The stored install

    data class Stored(val key: String, val installId: String, val claimUrl: String?, val embedUrl: String?, val claimed: Boolean) {
        fun json(): String = buildJsonObject {
            put("key", key); put("installId", installId); put("claimUrl", claimUrl); put("embedUrl", embedUrl)
            put("choice", null as String?); put("claimed", claimed)
        }.toString()
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject

    // The key of this run, kept in memory too. A build without a Keychain entitlement (the simulator build with
    // CODE_SIGNING_ALLOWED=NO) has its SecItemAdd refused without a word: every GET /wallet then went with a new
    // install's key, so the sign-in linked the install the page showed and the next check read a fresh, unclaimed one.
    private var memo: Stored? = null

    /** publik/install.json in Application Support: only when the Keychain refuses to keep the key. */
    private fun fallbackPath(): String? = runCatching {
        val dir = NSFileManager.defaultManager.URLsForDirectory(platform.Foundation.NSApplicationSupportDirectory, platform.Foundation.NSUserDomainMask)
            .firstOrNull() as? platform.Foundation.NSURL ?: return null
        dir.path + "/publik/install.json"
    }.getOrNull()

    private fun parse(text: String?): Stored? = runCatching {
        val o = json.parseToJsonElement(text ?: return null).jsonObject
        val key = o.str("key")?.takeIf { it.startsWith("pk_") } ?: return null
        Stored(key, o.str("installId") ?: newUUID(), o.str("claimUrl"), o.str("embedUrl"), (o["claimed"] as? JsonPrimitive)?.booleanOrNull == true)
    }.getOrNull()

    /** The stored key, or null: a store that cannot be read is "no key" (the gate makes a new one), never a lockout. */
    fun load(): Stored? {
        memo?.let { return it }
        val s = parse(runCatching { secrets.read(INSTALL_KEY) }.getOrNull())
            ?: fallbackPath()?.let { parse(NSString.stringWithContentsOfFile(it, NSUTF8StringEncoding, null)) }
        memo = s
        return s
    }

    fun save(s: Stored) {
        memo = s
        val text = s.json()
        runCatching { secrets.write(INSTALL_KEY, text) }
        val path = fallbackPath()
        if (runCatching { secrets.read(INSTALL_KEY) }.getOrNull() == text) {
            path?.let { NSFileManager.defaultManager.removeItemAtPath(it, null) }
            return
        }
        // the Keychain did not keep it: the app's own folder keeps it, so the next start uses the same install
        val file = path ?: throw IllegalStateException("no place to keep the publik key")
        NSFileManager.defaultManager.createDirectoryAtPath(file.substringBeforeLast('/'), true, null, null)
        if (!NSString.create(string = text).writeToFile(file, atomically = true, encoding = NSUTF8StringEncoding, error = null))
            throw IllegalStateException("the publik key could not be kept")
        println("publik: the Keychain did not keep the key; kept in the app's folder")
    }

    fun forget() = runCatching {
        memo = null
        secrets.write(INSTALL_KEY, null)
        fallbackPath()?.let { NSFileManager.defaultManager.removeItemAtPath(it, null) }
    }

    fun newUUID(): String = NSUUID().UUIDString.lowercase()

    /** Only publik links. */
    fun isSafePublikLink(url: String?): Boolean = url != null && url.startsWith("$ORIGIN/")
    /** The sign-in page inside the app: publik's own /embed/claim/<code>, and nothing else. */
    fun isEmbedClaimUrl(url: String?): Boolean = url != null && url.startsWith("$ORIGIN/embed/claim/") && url.none { it.isWhitespace() || it == '\\' }
    /** The last page of the sign-in: a path that starts with /embed/done on publik. The web view closes there. */
    fun isEmbedDoneUrl(url: String?): Boolean = url != null && url.startsWith("$ORIGIN/embed/done")
    /** embed_url from publik; else claim_url with /claim/ made /embed/claim/. Null when that is not publik's sign-in page. */
    fun embedUrlFor(embed: String?, claim: String?): String? =
        (embed ?: claim?.replaceFirst("/claim/", "/embed/claim/"))?.takeIf { isEmbedClaimUrl(it) }

    // -----------------------------------------------------------------------------------------
    // HTTP

    class Reply(val code: Int, val body: JsonObject?)
    class Unreachable : Exception(UNREACHABLE)

    /** One request; no answer throws [Unreachable]. */
    private suspend fun send(path: String, body: JsonObject? = null, key: String? = null, timeoutMs: Long = 15_000): Reply = try {
        withTimeout(timeoutMs) {
            val r = Net.client.request(ORIGIN + path) {
                method = if (body != null) HttpMethod.Post else HttpMethod.Get
                header("User-Agent", "Tubeless/$appVersion (publik edition; iOS)")
                key?.let { header("Authorization", "Bearer $it") }
                if (body != null) { header("content-type", "application/json"); setBody(body.toString()) }
            }
            val text = runCatching { r.bodyAsText() }.getOrNull()
            Reply(r.status.value, text?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() })
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        if (e is kotlinx.coroutines.TimeoutCancellationException) throw Unreachable() else throw e
    } catch (e: Exception) {
        throw Unreachable()
    }

    sealed interface Provisioned {
        data class Ok(val stored: Stored) : Provisioned
        data class Failed(val message: String?) : Provisioned
    }

    /** POST /api/v1/installs: this phone's publik key. A replay (200) or a disconnected install gets a new install ID. */
    suspend fun provision(): Provisioned {
        val token = appToken ?: return Provisioned.Failed(NO_TOKEN)
        var installId = load()?.installId ?: newUUID()
        repeat(2) {
            val r = try {
                send(INSTALLS_PATH, buildJsonObject {
                    put("app_token", token); put("app_slug", APP_SLUG); put("app_version", appVersion); put("os", OS)
                    put("os_version", UIDevice.currentDevice.systemVersion); put("device_name", UIDevice.currentDevice.model)
                    put("install_id", installId); put("disclosure_version", 1)
                    put("dialects", buildJsonArray { add(JsonPrimitive("chat_completions")) })
                })
            } catch (e: Unreachable) { return Provisioned.Failed(null) }
            val b = r.body ?: JsonObject(emptyMap())
            val key = b.str("key")
            if (r.code == 201 && key != null && key.startsWith("pk_")) {
                val s = Stored(key, b.str("install_id") ?: installId, b.str("claim_url")?.takeIf { isSafePublikLink(it) },
                    b.str("embed_url")?.takeIf { isEmbedClaimUrl(it) }, b.str("claim_state") == "claimed")
                return try { save(s); Provisioned.Ok(s) } catch (e: Exception) {
                    Provisioned.Failed("This phone could not keep its publik key. Restart the app and try again.")
                }
            }
            if (r.code == 200 || b.obj("error")?.str("type") == "install_revoked") { installId = newUUID(); return@repeat }
            return when {
                r.code == 401 -> Provisioned.Failed("This app token is not valid. Ask the developer for a new build.")
                r.code == 429 -> Provisioned.Failed("Too many phones on this network signed in to publik in the last hour. Try again later.")
                r.code == 408 || r.code >= 500 -> Provisioned.Failed(null)
                else -> Provisioned.Failed(b.obj("error")?.str("message") ?: "publik could not set up this phone (${r.code}).")
            }
        }
        return Provisioned.Failed(null)
    }

    data class Wallet(val claimed: Boolean, val claimUrl: String?, val embedUrl: String?)
    data class WalletReply(val code: Int, val wallet: Wallet?, val message: String?)

    /** GET /api/v1/wallet. A 401 or 403 counts only with publik's own JSON error, so a captive portal never signs the phone out. */
    suspend fun readWallet(key: String): WalletReply {
        val r = send(WALLET_PATH, key = key)
        val b = r.body
        if (r.code == 408 || r.code == 429 || r.code >= 500 || b == null) throw Unreachable()
        if (r.code !in 200..299) {
            val e = b.obj("error") ?: throw Unreachable()
            return WalletReply(r.code, null, e.str("message"))
        }
        val state = b.str("claim_state") ?: throw Unreachable()
        return WalletReply(r.code, Wallet(state == "claimed", b.str("claim_url")?.takeIf { isSafePublikLink(it) },
            b.str("embed_url")?.takeIf { isEmbedClaimUrl(it) }), null)
    }

    /** The builder's check (a phone app has no PUBLIK_SELF_TEST): launch with `-publik-self-test`; the line goes to stdout. */
    suspend fun selfTest(): String = try {
        when (val p = provision()) {
            is Provisioned.Failed -> "publik self-test: failed: ${p.message ?: UNREACHABLE}"
            is Provisioned.Ok -> {
                val r = readWallet(p.stored.key)
                if (r.wallet == null) "publik self-test: failed: ${r.message ?: "GET /wallet answered ${r.code}"}"
                else "publik self-test: ok $APP_SLUG $appVersion"
            }
        }
    } catch (e: Exception) { "publik self-test: failed: ${e.message ?: UNREACHABLE}" }

    // -----------------------------------------------------------------------------------------
    // Usage counting

    private var started = false
    private var ticker: Job? = null

    /** Off when publik/consent.json in Application Support says {"usage": false}, or the launch sets DO_NOT_TRACK / PUBLIK_TELEMETRY=0. */
    private fun usageOff(): Boolean {
        val env = NSProcessInfo.processInfo.environment
        val dnt = (env["DO_NOT_TRACK"] as? String)?.trim()?.lowercase().orEmpty()
        if (dnt.isNotEmpty() && dnt != "0" && dnt != "false") return true
        if ((env["PUBLIK_TELEMETRY"] as? String)?.trim()?.lowercase() in setOf("0", "false", "off")) return true
        return runCatching {
            val dir = NSFileManager.defaultManager.URLsForDirectory(platform.Foundation.NSApplicationSupportDirectory, platform.Foundation.NSUserDomainMask)
                .firstOrNull() as? platform.Foundation.NSURL ?: return false
            val path = dir.path + "/publik/consent.json"
            val text = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null) ?: return false
            (json.parseToJsonElement(text).jsonObject["usage"] as? JsonPrimitive)?.booleanOrNull == false
        }.getOrDefault(false)
    }

    private val uuidV4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
    /** One random UUID for this app on this phone (telemetry only). */
    private var telemetryId: String? = null
    private fun telemetryInstallId(): String = telemetryId ?: runCatching {
        secrets.read(TELEMETRY_ID_KEY)?.takeIf { uuidV4.matches(it) } ?: newUUID().also { secrets.write(TELEMETRY_ID_KEY, it) }
    }.getOrElse { newUUID() }.also { telemetryId = it }

    /** Sends one event; never retries, never fails the app. Only the event name and status are printed. */
    fun sendEvent(event: String) {
        scope.launch {
            if (usageOff()) { println("publik-telemetry: $event -> off (opt-out)"); return@launch }
            val body = buildJsonObject {
                put("v", 1); put("app", APP_SLUG); put("install_id", telemetryInstallId()); put("event", event)
                put("app_version", appVersion.trimStart('v', 'V')); put("os", OS)
            }
            val shown = try { send(TELEMETRY_PATH, body, key = load()?.key, timeoutMs = 5_000).code.toString() } catch (e: Exception) { "unreachable" }
            println("publik-telemetry: $event -> $shown")
        }
    }

    private fun arm() {
        if (ticker?.isActive == true) return
        ticker = scope.launch { while (true) { delay(TELEMETRY_INTERVAL_SECONDS * 1000); sendEvent("active_session") } }
    }
    private fun pause() { ticker?.cancel(); ticker = null }

    /** Called by the gate: "app_opened" now, then "active_session" every 30 minutes while the app is in the foreground. Once. */
    fun startTelemetry() {
        if (started) return
        started = true
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) { _ -> arm() }
        center.addObserverForName(UIApplicationWillResignActiveNotification, null, NSOperationQueue.mainQueue) { _ -> pause() }
        if (UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive) arm()
        sendEvent("app_opened")
    }
}
