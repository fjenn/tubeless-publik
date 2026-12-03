// SPDX-License-Identifier: GPL-3.0-or-later
// publik edition: publik's sign-in and usage counting for Tubeless on Android (publik/README.md).
//
// Only fjenn/tubeless-publik has this file. Tubeless's own Kotlin copy of publik's phone module
// (publikhq.com/sdk/publik.rn.md), with the same endpoints, stored values, request bodies, screens and words:
// - install: POST /api/v1/installs gives this phone a key, kept encrypted under an Android Keystore key
//   (KeystoreSecrets, the store Tubeless already uses for the YouTube account);
// - wallet: GET /api/v1/wallet says whether the person signed in (claim_state "claimed");
// - usage counting: POST /api/v1/telemetry, "app_opened" after the gate, then "active_session" every 30 minutes
//   while the app is in the foreground, with "os": "android"; publik/consent.json {"usage": false} in the app's
//   files turns it off.
// The gate's screens and the in-app sign-in are PublikGate.kt.
package app.tubeless.android.publik

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.tubeless.android.KeystoreSecrets
import app.tubeless.android.R
import org.json.JSONObject
import app.tubeless.Brand as TubelessBrand
import app.tubeless.ui.VERSION as APP_VERSION_MAIN
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

/** This app on publik (its listing's slug). publik's scanner looks for this literal in this file. */
const val APP_SLUG = "tubeless"

/** Tubeless calls no AI model: signed-in people never see a plan screen and no choice is stored. */
const val USES_AI = false

object Publik {
    const val ORIGIN = "https://publikhq.com"
    const val INSTALLS_PATH = "/api/v1/installs"
    const val WALLET_PATH = "/api/v1/wallet"
    const val TELEMETRY_PATH = "/api/v1/telemetry"
    const val OS = "android"
    const val TELEMETRY_INTERVAL_SECONDS = 1_800L

    const val UNREACHABLE = "publik is not reachable. Check your connection."
    const val NO_TOKEN = "This build has no publik app token. Ask the developer for a new build."

    private const val INSTALL_KEY = "publik.install"
    private const val TELEMETRY_ID_KEY = "publik.telemetry_install_id"
    private const val TAG = "publik"

    private lateinit var app: Context
    private val secrets by lazy { KeystoreSecrets(app) }

    /** Call once at start (MainActivity), before the gate. */
    fun init(context: Context) {
        if (!::app.isInitialized) app = context.applicationContext
        TubelessBrand.PUBLIK_VERSION = appVersion // the update check compares against the publik version
    }

    /** publik's app token (committed in the repository, public by design): only pat_ tokens. */
    val appToken: String? get() = app.getString(R.string.publik_app_token).trim().takeIf { it.startsWith("pat_") }

    /** The version publik is told about: publik-version.txt (a publik-only version such as 1.0.8.1), else the app's. */
    val appVersion: String get() = app.getString(R.string.publik_version).trim().ifEmpty { APP_VERSION_MAIN }

    // -----------------------------------------------------------------------------------------
    // The stored install

    data class Stored(val key: String, val installId: String, val claimUrl: String?, val embedUrl: String?, val claimed: Boolean) {
        fun json(): String = JSONObject().put("key", key).put("installId", installId).put("claimUrl", claimUrl ?: JSONObject.NULL)
            .put("embedUrl", embedUrl ?: JSONObject.NULL).put("choice", JSONObject.NULL).put("claimed", claimed).toString()
    }

    /** The stored key, or null: a store that cannot be read is "no key" (the gate makes a new one), never a lockout. */
    fun load(): Stored? = runCatching {
        val o = JSONObject(secrets.read(INSTALL_KEY) ?: return null)
        val key = o.optString("key").takeIf { it.startsWith("pk_") } ?: return null
        Stored(key, o.optString("installId").ifEmpty { newUUID() }, o.str("claimUrl"), o.str("embedUrl"), o.optBoolean("claimed"))
    }.getOrNull()

    fun save(s: Stored) = secrets.write(INSTALL_KEY, s.json())
    fun forget() = runCatching { secrets.write(INSTALL_KEY, null) }

    private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotEmpty() }
    fun newUUID(): String = UUID.randomUUID().toString().lowercase()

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

    class Reply(val code: Int, val body: JSONObject?)
    class Unreachable : Exception(UNREACHABLE)

    /** One request; no answer throws [Unreachable]. */
    private fun send(path: String, body: JSONObject? = null, key: String? = null, timeoutMs: Int = 15_000): Reply {
        val c = (URL(ORIGIN + path).openConnection() as HttpURLConnection)
        try {
            c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", "Tubeless/$appVersion (publik edition; Android)")
            key?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("content-type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = runCatching { (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().decodeToString() } }.getOrNull()
            return Reply(code, text?.let { runCatching { JSONObject(it) }.getOrNull() })
        } catch (e: Exception) {
            throw Unreachable()
        } finally { c.disconnect() }
    }

    sealed interface Provisioned {
        data class Ok(val stored: Stored) : Provisioned
        data class Failed(val message: String?) : Provisioned
    }

    /** POST /api/v1/installs: this phone's publik key. A replay (200) or a disconnected install gets a new install ID. */
    fun provision(): Provisioned {
        val token = appToken ?: return Provisioned.Failed(NO_TOKEN)
        var installId = load()?.installId ?: newUUID()
        repeat(2) {
            val r = try {
                send(INSTALLS_PATH, JSONObject()
                    .put("app_token", token).put("app_slug", APP_SLUG).put("app_version", appVersion).put("os", OS)
                    .put("os_version", Build.VERSION.SDK_INT.toString()).put("device_name", "Android phone")
                    .put("install_id", installId).put("disclosure_version", 1)
                    .put("dialects", org.json.JSONArray().put("chat_completions")))
            } catch (e: Unreachable) { return Provisioned.Failed(null) }
            val b = r.body ?: JSONObject()
            val key = b.str("key")
            if (r.code == 201 && key != null && key.startsWith("pk_")) {
                val s = Stored(key, b.str("install_id") ?: installId, b.str("claim_url")?.takeIf { isSafePublikLink(it) },
                    b.str("embed_url")?.takeIf { isEmbedClaimUrl(it) }, b.optString("claim_state") == "claimed")
                return try { save(s); Provisioned.Ok(s) } catch (e: Exception) {
                    Provisioned.Failed("This phone could not keep its publik key. Restart the app and try again.")
                }
            }
            if (r.code == 200 || b.optJSONObject("error")?.optString("type") == "install_revoked") { installId = newUUID(); return@repeat }
            return when {
                r.code == 401 -> Provisioned.Failed("This app token is not valid. Ask the developer for a new build.")
                r.code == 429 -> Provisioned.Failed("Too many phones on this network signed in to publik in the last hour. Try again later.")
                r.code == 408 || r.code >= 500 -> Provisioned.Failed(null)
                else -> Provisioned.Failed(b.optJSONObject("error")?.str("message") ?: "publik could not set up this phone (${r.code}).")
            }
        }
        return Provisioned.Failed(null)
    }

    data class Wallet(val claimed: Boolean, val claimUrl: String?, val embedUrl: String?)
    data class WalletReply(val code: Int, val wallet: Wallet?, val message: String?)

    /** GET /api/v1/wallet. A 401 or 403 counts only with publik's own JSON error, so a captive portal never signs the phone out. */
    fun readWallet(key: String): WalletReply {
        val r = send(WALLET_PATH, key = key)
        val b = r.body
        if (r.code == 408 || r.code == 429 || r.code >= 500 || b == null) throw Unreachable()
        if (r.code !in 200..299) {
            val e = b.optJSONObject("error") ?: throw Unreachable()
            return WalletReply(r.code, null, e.str("message"))
        }
        val state = b.str("claim_state") ?: throw Unreachable()
        return WalletReply(r.code, Wallet(state == "claimed", b.str("claim_url")?.takeIf { isSafePublikLink(it) },
            b.str("embed_url")?.takeIf { isEmbedClaimUrl(it) }), null)
    }

    /** The builder's check (a phone app has no PUBLIK_SELF_TEST): adb shell am start ... --ez publik_self_test true; logcat tag "publik". */
    fun selfTest(): String = try {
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

    private val io = Executors.newSingleThreadExecutor()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var started = false
    private var armed = false
    private var foreground = 0

    /** Off when publik/consent.json in the app's files says {"usage": false}, or a test build sets DO_NOT_TRACK. */
    private fun usageOff(): Boolean {
        val dnt = System.getenv("DO_NOT_TRACK")?.trim()?.lowercase().orEmpty()
        if (dnt.isNotEmpty() && dnt != "0" && dnt != "false") return true
        return runCatching { JSONObject(File(app.filesDir, "publik/consent.json").readText()).let { it.has("usage") && !it.optBoolean("usage", true) } }.getOrDefault(false)
    }

    private val uuidV4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
    /** One random UUID for this app on this phone (telemetry only). */
    private fun telemetryInstallId(): String = runCatching {
        secrets.read(TELEMETRY_ID_KEY)?.takeIf { uuidV4.matches(it) } ?: newUUID().also { secrets.write(TELEMETRY_ID_KEY, it) }
    }.getOrElse { newUUID() }

    /** Sends one event; never retries, never fails the app. Only the event name and status are logged. */
    fun sendEvent(event: String) = io.execute {
        if (usageOff()) { Log.i(TAG, "telemetry: $event -> off (opt-out)"); return@execute }
        val body = JSONObject().put("v", 1).put("app", APP_SLUG).put("install_id", telemetryInstallId()).put("event", event)
            .put("app_version", appVersion.trimStart('v', 'V')).put("os", OS)
        val shown = try { send(TELEMETRY_PATH, body, key = load()?.key, timeoutMs = 5_000).code.toString() } catch (e: Exception) { "unreachable" }
        Log.i(TAG, "telemetry: $event -> $shown")
    }

    private val tick = object : Runnable {
        override fun run() { sendEvent("active_session"); main.postDelayed(this, TELEMETRY_INTERVAL_SECONDS * 1000) }
    }
    private fun arm() { if (!armed) { armed = true; main.postDelayed(tick, TELEMETRY_INTERVAL_SECONDS * 1000) } }
    private fun pause() { armed = false; main.removeCallbacks(tick) }

    /** Called by the gate: "app_opened" now, then "active_session" every 30 minutes while the app is in the foreground. Once. */
    fun startTelemetry(activity: Activity) = main.post {
        if (started) return@post
        started = true
        foreground = 1 // the gate runs in the visible activity
        (activity.application as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { foreground++; arm() }
            override fun onActivityStopped(a: Activity) { foreground = (foreground - 1).coerceAtLeast(0); if (foreground == 0) pause() }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        arm()
        sendEvent("app_opened")
    }
}
