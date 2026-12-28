package app.tubeless.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit



/** The one HTTP client of the app: to YouTube from this device, or to the connected Tubeless server. */
object Net {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        // no ad requests ever leave the app: an ad call (Ads.isAdUrl) is answered here with an empty 204 and counted
        .addInterceptor { chain ->
            val req = chain.request()
            if (!Ads.isAdUrl(req.url.toString())) return@addInterceptor chain.proceed(req)
            Ads.refusedRequest()
            okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(204).message("ad refused")
                .body(ByteArray(0).toResponseBody(null)).build()
        }
        // the connected Tubeless server's login, on requests to the server only (its streams, captions)
        .addInterceptor { chain ->
            val req = chain.request()
            val auth = ServerVideo.authFor(req.url.toString())
            chain.proceed(if (auth != null && req.header("Authorization") == null) req.newBuilder().header("Authorization", auth).build() else req)
        }
        // the account's rotated cookies (Set-Cookie on a signed youtube.com answer) go back to its jar (Accounts, S3);
        // anonymous answers are never read, so a stream call can't leak cookies into the account or back
        .addInterceptor { chain ->
            val marked = chain.request()
            val session = marked.header(InnerTube.SESSION_MARK) != null
            val req = if (session) marked.newBuilder().removeHeader(InnerTube.SESSION_MARK).build() else marked
            val r = chain.proceed(req)
            if (session || req.header("Authorization")?.startsWith("SAPISID") == true) {
                val set = r.headers("Set-Cookie")
                if (set.isNotEmpty()) Accounts.capture(req.url.toString(), set)
            }
            r
        }
        // subtitles arrive cleaned (Vtt): the player never sees YouTube's repeated lines
        .addInterceptor { chain ->
            val r = chain.proceed(chain.request())
            if (!r.isSuccessful || !Vtt.isCaption(chain.request().url.toString())) return@addInterceptor r
            val text = r.body?.string() ?: ""
            r.newBuilder().body(Vtt.clean(text).toResponseBody("text/vtt".toMediaType())).build()
        }
        // the address YouTube saw (Road); a proxy has its own
        .addNetworkInterceptor { chain ->
            if (chain.request().url.encodedPath.startsWith("/youtubei/")) chain.connection()?.route()?.let { r ->
                seen = if (r.proxy.type() != java.net.Proxy.Type.DIRECT) 0 else if (r.socketAddress.address is Inet6Address) 6 else 4
            }
            chain.proceed(chain.request())
        }
        .build()

    /** the family YouTube was last asked over; 0: not known, or through a proxy */
    @Volatile private var seen = 0

    /** the family to ask YouTube over instead of [now] (Road.family); 0 when there is no other */
    suspend fun otherFamily(now: Int): Int = withContext(Dispatchers.IO) {
        val other = when (seen) { 4 -> 6; 6 -> 4; else -> return@withContext 0 }
        val there = runCatching { Dns.SYSTEM.lookup("www.youtube.com") }.getOrNull().orEmpty().filter { (it is Inet6Address) == (other == 6) }
        // is there a way out? (connecting UDP sends nothing, it only looks up the route)
        val route = there.firstOrNull()?.let { a -> runCatching { DatagramSocket().use { it.connect(InetSocketAddress(a, 443)); !it.localAddress.isAnyLocalAddress } }.getOrDefault(false) }
        if (route == true) other else 0
    }

    /** connects over one family; the other stays behind it, for a network where the first leads nowhere */
    private class First(val v6: Boolean) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val (mine, rest) = Dns.SYSTEM.lookup(hostname).partition { (it is Inet6Address) == v6 }
            return mine.take(2) + rest
        }
    }
    private fun first(v6: Boolean) = client.newBuilder().dns(First(v6)).connectTimeout(5, TimeUnit.SECONDS).build()
    private val over4 by lazy { first(false) }
    private val over6 by lazy { first(true) }

    /** every request to YouTube and its video servers goes out through this: over the address [Road] says */
    val calls = Call.Factory { r -> when (Road.of(r.url.toString())) { 4 -> over4; 6 -> over6; else -> client }.newCall(r) }

    /** a subtitle track, cleaned, as a file the desktop player can open; null when it can't be fetched */
    fun captionFile(url: String): String? = runCatching {
        if (url.startsWith("file:")) return java.io.File(java.net.URI(url)).takeIf { it.isFile }?.absolutePath
        calls.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val f = java.io.File.createTempFile("tubeless-subs", ".vtt")
            f.deleteOnExit()
            f.writeText(r.body?.string() ?: "")
            f.absolutePath
        }
    }.getOrNull()

    private val JSON = "application/json".toMediaType()

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        // a file saved with a download (its captions)
        if (url.startsWith("file:")) return@withContext java.io.File(java.net.URI(url)).readText()
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        calls.newCall(b.build()).execute().use { r ->
            val body = r.body?.string() ?: ""
            if (!r.isSuccessful) throw HttpError(r.code, "HTTP ${r.code}")
            body
        }
    }

    /** a GET whose answer is bytes (a range of a format): its status and body; only a failed connection throws (as on iOS and the web) */
    suspend fun bytes(url: String, headers: Map<String, String>): Pair<Int, ByteArray> = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        calls.newCall(b.build()).execute().use { r -> r.code to (r.body?.bytes() ?: ByteArray(0)) }
    }

    suspend fun post(url: String, body: String, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url).post(body.toRequestBody(JSON))
        headers.forEach { (k, v) -> b.header(k, v) }
        calls.newCall(b.build()).execute().use { r ->
            val text = r.body?.string() ?: ""
            if (!r.isSuccessful) throw HttpError(r.code, "HTTP ${r.code}")
            text
        }
    }
}
