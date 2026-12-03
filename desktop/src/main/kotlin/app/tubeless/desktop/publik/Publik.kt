// SPDX-License-Identifier: GPL-3.0-or-later
// publik edition: publik's sign-in and usage counting for Tubeless (publik/README.md).
//
// Only fjenn/tubeless-publik has this file. Tubeless's own implementation of what publik's module
// (publikhq.com/sdk/publik.rs.md) does, with the same endpoints, files, request bodies, screens and
// words, so publik sees the same app behaviour as from its module (the same as fjenn/spotless-publik):
// - install: POST /api/v1/installs gives this computer a key (the per-app credential file, mode 0600);
// - wallet: GET /api/v1/wallet says whether the person signed in (claim_state "claimed");
// - usage counting: POST /api/v1/telemetry, "app_opened" after the gate, then "active_session" every
//   30 minutes; DO_NOT_TRACK, PUBLIK_TELEMETRY=0 or publik's consent.json turn it off;
// - the release self test: PUBLIK_SELF_TEST=1 prints "publik self-test: ok tubeless <version>" and exits.
// The sign-in screen itself is PublikGate.kt.
package app.tubeless.desktop.publik

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.system.exitProcess

/** This app on publik (its listing's slug). publik's scanner looks for this literal in this file. */
const val APP_SLUG = "tubeless"

/** Tubeless calls no AI model: signed-in people never see a plan screen and no choice is stored. */
const val USES_AI = false

object Publik {
    const val DEFAULT_ORIGIN = "https://publikhq.com"
    const val INSTALLS_PATH = "/api/v1/installs"
    const val WALLET_PATH = "/api/v1/wallet"
    const val TELEMETRY_PATH = "/api/v1/telemetry"

    const val UNREACHABLE = "publik is not reachable. Check your connection."
    const val NO_TOKEN = "This build has no publik app token. Ask the developer for a new build."

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val http: HttpClient by lazy {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build()
    }

    private fun resource(name: String): String? =
        Publik::class.java.getResourceAsStream("/$name")?.use { it.readBytes().decodeToString().trim() }?.takeIf { it.isNotEmpty() }

    private fun env(name: String): String? = System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }

    /** The version publik is told about: publik-version.txt (a publik-only version such as 1.0.7.1), else the app's. */
    val appVersion: String by lazy { resource("publik-version.txt") ?: app.tubeless.ui.VERSION }

    /** publik's app token: PUBLIK_APP_TOKEN, else publik-app-token.txt (committed, public by design); only pat_ tokens. */
    val appToken: String? get() = (env("PUBLIK_APP_TOKEN") ?: resource("publik-app-token.txt"))?.takeIf { it.startsWith("pat_") }

    val origin: String get() = env("PUBLIK_ORIGIN")?.trimEnd('/') ?: DEFAULT_ORIGIN

    private val osName = System.getProperty("os.name").orEmpty()
    val OS: String = when {
        osName.startsWith("Mac") -> "macos"
        osName.startsWith("Windows") -> "windows"
        else -> "linux"
    }
    val arch: String? = when (System.getProperty("os.arch")) {
        "aarch64", "arm64" -> "arm64"
        "amd64", "x86_64" -> "x64"
        else -> null
    }

    /** publik's folder, shared by every publik app on this computer. */
    val dir: File? by lazy {
        val home = System.getProperty("user.home")?.let(::File)
        when (OS) {
            "macos" -> home?.let { File(it, "Library/Application Support/publik") }
            "windows" -> (env("LOCALAPPDATA")?.let(::File) ?: home?.let { File(it, "AppData/Local") })?.let { File(it, "publik") }
            else -> (env("XDG_CONFIG_HOME")?.let(::File) ?: home?.let { File(it, ".config") })?.let { File(it, "publik") }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Files

    private val credentialFile: File? get() = dir?.let { File(it, "apps/$APP_SLUG.json") }

    /** The stored credential, or {}. */
    fun readCredential(): JsonObject = runCatching {
        json.parseToJsonElement(credentialFile!!.readText()).jsonObject
    }.getOrDefault(JsonObject(emptyMap()))

    fun writeCredential(value: JsonObject) {
        val f = credentialFile ?: return
        runCatching { writePrivate(f, json.encodeToString(JsonObject.serializer(), value)) }
            .onFailure { System.err.println("publik: could not save the credential: $it") }
    }

    /** Writes a file readable by this user only. */
    private fun writePrivate(f: File, text: String, createNew: Boolean = false) {
        f.parentFile?.mkdirs()
        if (createNew && f.exists()) return
        val path = f.toPath()
        if (!Files.exists(path) && OS != "windows") {
            runCatching { Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) }
        }
        f.writeText(text)
        if (OS != "windows") runCatching { Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------")) }
    }

    /** The key to use: PUBLIK_API_KEY, else a stored pk_ key. */
    fun key(): String? = env("PUBLIK_API_KEY") ?: readCredential().str("key")?.takeIf { it.startsWith("pk_") }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject

    private fun uuid(): String = UUID.randomUUID().toString()
    private val uuidV4 = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)

    private fun deviceName(): String {
        val name = if (OS == "windows") env("COMPUTERNAME")
        else runCatching {
            ProcessBuilder("hostname").redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: listOf("/etc/hostname", "/proc/sys/kernel/hostname").firstNotNullOfOrNull { p -> runCatching { File(p).readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() } }
        return name.orEmpty().take(120)
    }

    // -----------------------------------------------------------------------------------------
    // HTTP

    class Reply(val code: Int, val body: JsonObject?)

    /** One request; a transport failure throws [Unreachable]. */
    private fun send(path: String, body: JsonObject? = null, key: String? = null, timeoutS: Long = 20, url: String? = null): Reply {
        val b = HttpRequest.newBuilder(URI(url ?: (origin + path))).timeout(Duration.ofSeconds(timeoutS))
            .header("User-Agent", "Tubeless/$appVersion (publik edition)")
        key?.let { b.header("Authorization", "Bearer $it") }
        if (body != null) b.header("content-type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString()))
        else b.GET()
        val r = try { http.send(b.build(), HttpResponse.BodyHandlers.ofString()) } catch (e: Exception) { throw Unreachable() }
        return Reply(r.statusCode(), runCatching { json.parseToJsonElement(r.body()).jsonObject }.getOrNull())
    }

    class Unreachable : Exception(UNREACHABLE)

    private fun errorMessage(body: JsonObject?): String? = body?.get("error").obj()?.str("message")

    // -----------------------------------------------------------------------------------------
    // Install, wallet

    /** The body of POST /api/v1/installs. */
    fun installBody(token: String, installId: String, device: String) = buildJsonObject {
        put("app_token", token)
        put("app_slug", APP_SLUG)
        put("app_version", appVersion)
        put("os", OS)
        put("device_name", device)
        put("install_id", installId)
        put("disclosure_version", 1)
        putJsonArray("dialects") { add("chat_completions") }
        arch?.let { put("arch", it) }
    }

    /** Sets this computer up with publik and stores the key. Throws with the message to show. */
    fun provision(): String {
        val token = appToken ?: throw IllegalStateException(NO_TOKEN)
        val prior = readCredential()
        var priorId = prior.str("install_id")
        val device = deviceName()
        var last = 0
        repeat(2) {
            val installId = priorId.also { priorId = null } ?: uuid()
            val r = send(INSTALLS_PATH, installBody(token, installId, device))
            last = r.code
            val body = r.body ?: JsonObject(emptyMap())
            val key = body.str("key")
            val revoked = body["error"].obj()?.str("type") == "install_revoked"
            if (revoked) return@repeat
            if ((r.code == 200 || r.code == 201) && key != null) {
                writeCredential(buildJsonObject {
                    put("key", key)
                    put("base_url", body["base_url"] ?: JsonPrimitive("$origin/api/v1"))
                    put("install_id", installId)
                    put("claim_url", body["claim_url"] ?: JsonNull)
                    put("embed_url", body["embed_url"] ?: JsonNull)
                    put("choice", prior["choice"] ?: JsonNull)
                })
                return key
            }
            if (r.code != 200) throw IllegalStateException(errorMessage(body) ?: "publik could not set up this computer (${r.code}).")
        }
        throw IllegalStateException("publik could not set up this computer ($last).")
    }

    sealed interface Wallet {
        data class Ok(val body: JsonObject) : Wallet
        data class Refused(val code: Int, val message: String?) : Wallet
    }

    /** GET /api/v1/wallet. A transport failure throws [Unreachable]. */
    fun readWallet(key: String): Wallet {
        val r = send(WALLET_PATH, key = key, timeoutS = 15)
        val body = r.body
        val state = (body?.get("claim_state") as? JsonPrimitive)?.takeIf { it.isString }
        return if (r.code == 200 && body != null && state != null) Wallet.Ok(body) else Wallet.Refused(r.code, errorMessage(body))
    }

    fun isClaimed(wallet: JsonObject) = wallet.str("claim_state") == "claimed"

    /** Where "Sign in with publik" sends the person in the browser (no in-app web view). */
    fun claimUrl(wallet: JsonObject?): String =
        wallet?.str("claim_url") ?: readCredential().str("claim_url") ?: "$origin/wallet"

    /** publik's sign-in page for inside the app: embed_url of GET /wallet or POST /installs, else from the claim page. */
    fun embedUrl(wallet: JsonObject?): String? {
        val c = readCredential()
        return wallet?.str("embed_url") ?: c.str("embed_url")
            ?: (wallet?.str("claim_url") ?: c.str("claim_url"))?.replaceFirst("/claim/", "/embed/claim/")
    }

    // -----------------------------------------------------------------------------------------
    // Self test

    fun selfTestLine(): String = try {
        // as publik's module: provision (keeps this computer's install id), then a real GET /wallet
        val key = env("PUBLIK_API_KEY") ?: provision()
        when (val w = readWallet(key)) {
            is Wallet.Ok -> "publik self-test: ok $APP_SLUG $appVersion"
            is Wallet.Refused -> "publik self-test: failed: ${w.message ?: "GET /wallet answered ${w.code}"}"
        }
    } catch (e: Exception) {
        "publik self-test: failed: ${e.message ?: UNREACHABLE}"
    }

    /**
     * First thing at launch (Main.kt): with PUBLIK_SELF_TEST set (any value), print the self-test line and
     * exit 0, before any window or anything else of the app starts.
     */
    fun start() {
        app.tubeless.Brand.PUBLIK_VERSION = appVersion // the update check compares against the publik version
        if (System.getenv("PUBLIK_SELF_TEST") != null) {
            val line = selfTestLine()
            println(line)
            System.out.flush()
            // a Windows app has no console: the line also goes to a file when PUBLIK_SELF_TEST_OUT names one
            env("PUBLIK_SELF_TEST_OUT")?.let { runCatching { File(it).writeText(line + "\n") } }
            exitProcess(0)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Telemetry

    fun optedOut(): Boolean {
        val dnt = env("DO_NOT_TRACK")?.lowercase().orEmpty()
        if (dnt.isNotEmpty() && dnt != "0" && dnt != "false") return true
        if ((env("PUBLIK_TELEMETRY")?.lowercase() ?: "") in setOf("0", "false", "off")) return true
        val consent = runCatching { json.parseToJsonElement(File(dir, "consent.json").readText()).jsonObject }.getOrNull()
        return (consent?.get("usage") as? JsonPrimitive)?.booleanOrNull == false
    }

    /** The install id shared by every publik app on this computer (telemetry.json). */
    private fun telemetryInstallId(): String {
        val f = dir?.let { File(it, "telemetry.json") } ?: return uuid()
        fun saved(): String? = runCatching { json.parseToJsonElement(f.readText()).jsonObject.str("install_id") }.getOrNull()?.takeIf { uuidV4.matches(it) }
        if (f.exists()) return saved() ?: uuid()
        val id = uuid()
        runCatching {
            writePrivate(f, json.encodeToString(JsonObject.serializer(), buildJsonObject {
                put("install_id", id)
                put("created_at", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
            }), createNew = true)
        }
        // another app may have created it first
        return saved() ?: id
    }

    fun telemetryBody(event: String, installId: String) = buildJsonObject {
        put("v", 1)
        put("app", APP_SLUG)
        put("install_id", installId)
        put("event", event)
        put("app_version", appVersion.trimStart('v', 'V'))
        put("os", OS)
        arch?.let { put("arch", it) }
    }

    /** Sends one event; never retries, never fails the app. The event name and status only are logged. */
    fun sendEvent(event: String) {
        val debug = env("PUBLIK_TELEMETRY_DEBUG") == "1"
        if (optedOut()) {
            if (debug) System.err.println("publik-telemetry: $event -> off (opt-out)")
            return
        }
        val shown = try {
            send(TELEMETRY_PATH, telemetryBody(event, telemetryInstallId()), key = key(), timeoutS = 5, url = env("PUBLIK_TELEMETRY_URL")).code.toString()
        } catch (e: Exception) {
            e.message ?: UNREACHABLE
        }
        if (debug) System.err.println("publik-telemetry: $event -> $shown")
    }

    private fun telemetryInterval(): Long =
        env("PUBLIK_TELEMETRY_INTERVAL_SECONDS")?.toLongOrNull()?.takeIf { it in 1..86_400 } ?: 1800

    @Volatile private var telemetryStarted = false

    /** "app_opened" now, then "active_session" every 30 minutes while the app runs. Once; only after sign-in. */
    @Synchronized
    fun startTelemetry() {
        if (telemetryStarted) return
        telemetryStarted = true
        Thread({
            sendEvent("app_opened")
            while (true) {
                Thread.sleep(telemetryInterval() * 1000)
                sendEvent("active_session")
            }
        }, "publik-telemetry").apply { isDaemon = true }.start()
    }

    /** publik's model tiers, for if the app ever uses publik API. */
    val MODELS = listOf("publik-fast", "publik-balanced", "publik-smart")
}
