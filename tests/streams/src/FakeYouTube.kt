package app.tubeless.streams

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyStore
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/** a sound or picture file of a [Clip] */
class Track(
    val itag: Int, val mime: String, val bitrate: Int, val height: Int = 0, val width: Int = 0,
    val lang: String? = null, val original: Boolean = false, val default: Boolean = false,
)

/** a video on the made-up YouTube */
class Clip(
    val id: String, val title: String, val seconds: Int, val tracks: List<Track>,
    /** YouTube leaves the file size out of the answer */
    val sizes: Boolean = true,
    val live: Boolean = false, val hls: Boolean = false,
) {
    fun size(t: Track) = t.bitrate.toLong() / 8 * seconds
    fun track(itag: Int, lang: String?) = tracks.first { it.itag == itag && it.lang == lang }
}

/** one request to the video servers, with what the link says about who asked for it */
class VideoRequest(val clip: Clip, val track: Track, val client: String, val visitor: String, val from: Long, val to: Long, val length: Long) {
    val sound get() = track.mime.startsWith("audio")
    val end get() = to >= length - 1
}

/** what goes wrong with a request */
sealed interface Trouble {
    /** another HTTP status than the usual one */
    class Status(val code: Int) : Trouble
    /** the connection closes without an answer */
    object Drop : Trouble
    /** the usual answer, late */
    class Slow(val ms: Long) : Trouble
}

/** what one client's player call says about a video */
enum class Says { OK, UNAVAILABLE, SIGN_IN, NOT_ALLOWED }

/**
 * YouTube as the app sees it from outside: www.youtube.com and the video servers (googlevideo.com) over real TLS,
 * reached through a proxy on this computer. No other address can be reached, so no test touches the internet.
 *
 * Every link remembers the client and the visitor it was made for. When YouTube cuts a visitor short ([cut]), its
 * links give the first minute and then answer 403, which is what makes a video fall silent or stand still.
 */
class FakeYouTube(private val keys: File) : AutoCloseable {
    val clips = LinkedHashMap<String, Clip>()

    /** whether the links of [client] for [visitor] stop after a minute; YouTube always does so to the VR client */
    @Volatile var cut: (client: String, visitor: String) -> Boolean = { c, _ -> c == "ANDROID_VR" }
    @Volatile var says: (client: String, visitor: String, id: String) -> Says = { c, _, _ -> if (c == "ANDROID_KIDS") Says.UNAVAILABLE else Says.OK }
    /** trouble on the video servers */
    @Volatile var trouble: (VideoRequest) -> Trouble? = { null }
    /** no connection to the video servers at all */
    @Volatile var videoServersDown = false
    /** trouble when the app asks for a new visitor */
    @Volatile var visitorTrouble: Trouble? = null
    /** YouTube answers the visitor call without a visitor */
    @Volatile var visitorBlank = false

    /** the visitors given out, in order: "visitor-1", "visitor-2"... */
    val visitors: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** player calls as "client visitor id" */
    val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    val videoRequests: MutableList<VideoRequest> = Collections.synchronizedList(ArrayList())
    val visitorCalls = AtomicInteger()
    val surprises: MutableList<String> = Collections.synchronizedList(ArrayList())

    private val tls = SSLContext.getInstance("TLS").apply {
        val ks = KeyStore.getInstance("PKCS12").apply { keys.inputStream().use { load(it, PASS.toCharArray()) } }
        init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, PASS.toCharArray()) }.keyManagers, null, null)
    }
    private val door = ServerSocket(0, 200, InetAddress.getLoopbackAddress())
    private val open = Collections.synchronizedSet(HashSet<Socket>())
    val port get() = door.localPort

    init {
        thread(isDaemon = true, name = "fake-youtube") {
            while (!door.isClosed) {
                val s = try { door.accept() } catch (e: Exception) { break }
                open += s
                thread(isDaemon = true) { try { s.use(::proxy) } catch (e: Exception) { /* the app hung up */ } finally { open -= s } }
            }
        }
    }

    override fun close() { door.close(); synchronized(open) { open.toList() }.forEach { runCatching { it.close() } } }

    private class Gone : Exception()
    private class Head(val method: String, val target: String, val headers: Map<String, String>)

    private fun proxy(s: Socket) {
        val h = head(s.getInputStream()) ?: return
        val host = h.target.substringBefore(':')
        if (h.method != "CONNECT") { surprises += "${h.method} ${h.target}"; return }
        val video = host.endsWith(".googlevideo.com")
        if (host != "www.youtube.com" && !video) { surprises += host; return }
        if (video && videoServersDown) return
        s.getOutputStream().apply { write("HTTP/1.1 200 OK\r\n\r\n".toByteArray()); flush() }
        val t = tls.socketFactory.createSocket(s, null, s.port, true) as SSLSocket
        t.useClientMode = false
        val input = t.inputStream; val out = t.outputStream
        try {
            while (true) {
                val r = head(input) ?: return
                val body = ByteArray(r.headers["content-length"]?.toInt() ?: 0).also { b -> var n = 0; while (n < b.size) { val k = input.read(b, n, b.size - n); if (k < 0) return; n += k } }
                // a phone that lost its connection has none left over from before either
                if (video && videoServersDown) return
                if (video) videoFile(r, out) else youtube(r, body.decodeToString(), out)
                out.flush()
            }
        } catch (e: Gone) { }
    }

    private fun head(i: InputStream): Head? {
        val b = ByteArrayOutputStream()
        var last = 0
        while (last != 0x0d0a0d0a) { val c = i.read(); if (c < 0) return null; b.write(c); last = (last shl 8) or c }
        val lines = b.toString(Charsets.ISO_8859_1).trim().split("\r\n")
        val (m, t) = lines[0].split(' ')
        return Head(m, t, lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() })
    }

    private fun answer(out: OutputStream, code: Int, body: ByteArray = ByteArray(0), type: String = "application/json", extra: String = "") {
        out.write("HTTP/1.1 $code X\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n$extra\r\n".toByteArray())
        out.write(body)
    }

    // ------------------------------------------------------------------ www.youtube.com

    private fun youtube(r: Head, body: String, out: OutputStream) {
        val path = r.target.substringBefore('?')
        when {
            path == "/youtubei/v1/visitor_id" -> {
                visitorCalls.incrementAndGet()
                when (val t = visitorTrouble) {
                    is Trouble.Drop -> throw Gone()
                    is Trouble.Status -> return answer(out, t.code, "{}".toByteArray())
                    is Trouble.Slow -> Thread.sleep(t.ms)
                    null -> {}
                }
                if (visitorBlank) return answer(out, 200, "{\"responseContext\":{\"visitorData\":\"\"}}".toByteArray())
                val v = synchronized(visitors) { "visitor-${visitors.size + 1}".also { visitors += it } }
                answer(out, 200, "{\"responseContext\":{\"visitorData\":\"$v\"}}".toByteArray())
            }
            path == "/youtubei/v1/player" -> {
                val q = Json.parseToJsonElement(body).jsonObject
                val c = q["context"]!!.jsonObject["client"]!!.jsonObject
                val client = c["clientName"]!!.jsonPrimitive.content
                val visitor = c["visitorData"]?.jsonPrimitive?.contentOrNull ?: "nobody"
                val id = q["videoId"]!!.jsonPrimitive.content
                asked += "$client $visitor $id"
                val s = if (visitor == "nobody") Says.SIGN_IN else says(client, visitor, id)
                if (s == Says.NOT_ALLOWED) return answer(out, 403, "{}".toByteArray())
                answer(out, 200, player(client, visitor, id, s).toString().toByteArray())
            }
            // the TV client's player script (Cipher)
            path == "/iframe_api" -> answer(out, 200, "var u='https:\\/\\/www.youtube.com\\/s\\/player\\/0a1b2c3d\\/www-widgetapi.js'".toByteArray(), "text/javascript")
            path.startsWith("/s/player/0a1b2c3d/") -> answer(out, 200, "var x={signatureTimestamp:20444};".toByteArray(), "text/javascript")
            else -> { surprises += path; answer(out, 404) }
        }
    }

    /** a player answer, as YouTube words it */
    fun player(client: String, visitor: String, id: String, s: Says = Says.OK): JsonObject = buildJsonObject {
        val clip = clips[id]
        putJsonObject("playabilityStatus") {
            when {
                clip == null || s == Says.UNAVAILABLE -> { put("status", "ERROR"); put("reason", "This video is not available") }
                s == Says.SIGN_IN -> { put("status", "LOGIN_REQUIRED"); put("reason", "Sign in to confirm you\u2019re not a bot") }
                else -> put("status", "OK")
            }
        }
        if (clip == null || s != Says.OK) return@buildJsonObject
        putJsonObject("videoDetails") {
            put("videoId", id); put("title", clip.title); put("author", "A channel"); put("channelId", "UC0000000000000000000000")
            put("lengthSeconds", clip.seconds.toString()); put("viewCount", "1200"); if (clip.live) put("isLive", true)
        }
        putJsonObject("streamingData") {
            put("expiresInSeconds", "21540")
            if (clip.hls) put("hlsManifestUrl", "https://manifest.googlevideo.com/api/manifest/hls_variant/id/$id/playlist/index.m3u8")
            if (clip.tracks.isNotEmpty()) putJsonArray("adaptiveFormats") {
                for (t in clip.tracks) addJsonObject {
                    put("itag", t.itag); put("mimeType", t.mime); put("bitrate", t.bitrate); put("url", link(clip, t, client, visitor))
                    if (clip.sizes && !clip.live) put("contentLength", clip.size(t).toString())
                    if (t.height > 0) { put("height", t.height); put("width", t.width); put("fps", 30); put("qualityLabel", "${minOf(t.height, t.width)}p") }
                    else { put("audioSampleRate", "44100"); put("audioChannels", 2) }
                    if (t.lang != null) putJsonObject("audioTrack") { put("id", "${t.lang}.4"); put("displayName", t.lang); put("audioIsDefault", t.default) }
                }
            }
        }
    }

    private fun link(c: Clip, t: Track, client: String, visitor: String): String {
        val tags = t.lang?.let { "&xtags=" + URLEncoder.encode("acont=${if (t.original) "original" else "dubbed-auto"}:lang=$it", "UTF-8") + "&tl=$it" } ?: ""
        return "https://rr3---sn-fake.googlevideo.com/videoplayback?expire=1999999999&id=${c.id}&itag=${t.itag}&source=youtube&c=$client&who=$visitor" +
            (if (c.live) "&live=1" else if (c.sizes) "&clen=${c.size(t)}" else "") + tags + "&sig=AJfQdSswRQIg"
    }

    // ------------------------------------------------------------------ the video servers

    private fun videoFile(r: Head, out: OutputStream) {
        val q = r.target.substringAfter('?', "").split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        val clip = clips[q["id"]]
        if (clip == null || r.target.substringBefore('?') != "/videoplayback") { surprises += r.target; return answer(out, 404) }
        val t = clip.track(q["itag"]!!.toInt(), q["tl"])
        // a live stream has no end: its files are pieces, and a byte range of one is refused
        if (clip.live) { videoRequests += VideoRequest(clip, t, q["c"]!!, q["who"]!!, 0, 0, Long.MAX_VALUE); return answer(out, 403) }
        val length = clip.size(t)
        val range = r.headers["range"]?.substringAfter("bytes=") ?: q["range"]
        val from: Long; val to: Long
        if (range == null) { from = 0; to = length - 1 }
        else if (range.startsWith("-")) { from = maxOf(0, length - range.drop(1).toLong()); to = length - 1 }
        else { from = range.substringBefore('-').toLong(); to = minOf(range.substringAfter('-').toLongOrNull() ?: (length - 1), length - 1) }
        val req = VideoRequest(clip, t, q["c"]!!, q["who"]!!, from, to, length)
        videoRequests += req
        when (val x = trouble(req)) {
            is Trouble.Drop -> throw Gone()
            is Trouble.Status -> return answer(out, x.code, extra = if (x.code in 300..399) "Location: https://rr4---sn-fake.googlevideo.com/moved\r\n" else "")
            is Trouble.Slow -> Thread.sleep(x.ms)
            null -> {}
        }
        if (from >= length) return answer(out, 416)
        val stop = if (cut(req.client, req.visitor)) t.bitrate.toLong() / 8 * MINUTE else Long.MAX_VALUE
        if (from >= stop) return answer(out, 403)
        val n = to - from + 1
        val headers = if (range == null) "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-$to/$length\r\n"
        out.write("${headers}Content-Type: ${t.mime.substringBefore(';')}\r\nContent-Length: $n\r\n\r\n".toByteArray())
        if (r.method == "HEAD") return
        var left = minOf(n, stop - from)
        val buf = ByteArray(32 * 1024)
        while (left > 0) { val k = minOf(left, buf.size.toLong()).toInt(); out.write(buf, 0, k); left -= k }
        // cut off in the middle: the rest never comes
        if (n > stop - from) { out.flush(); throw Gone() }
    }

    companion object {
        const val PASS = "made-up"
        /** how much of a cut-short file YouTube gives, in seconds */
        const val MINUTE = 60

        /** a certificate for the made-up YouTube, with the JDK's own keytool; the app is told to trust it and nothing else */
        fun makeKeys(dir: File): File {
            val f = File(dir, "keys.p12")
            val tool = File(System.getProperty("java.home"), "bin/keytool").path
            val p = ProcessBuilder(tool, "-genkeypair", "-alias", "yt", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-storetype", "PKCS12",
                "-keystore", f.path, "-storepass", PASS, "-dname", "CN=made-up", "-ext", "SAN=dns:www.youtube.com,dns:*.googlevideo.com", "-ext", "BC=ca:true")
                .redirectErrorStream(true).start()
            val said = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "keytool: $said" }
            // the trust list wants the certificate as a trusted entry, not as a key
            val ks = KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, PASS.toCharArray()) } }
            KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("yt", ks.getCertificate("yt")) }
                .also { t -> File(dir, "trust.p12").outputStream().use { o -> t.store(o, PASS.toCharArray()) } }
            return f
        }
    }
}
