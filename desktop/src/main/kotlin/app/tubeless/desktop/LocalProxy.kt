package app.tubeless.desktop

import app.tubeless.engine.Net
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * A tiny HTTP server on 127.0.0.1 between mpv and YouTube. mpv asks for a stream from where it
 * is to the end in one request, and YouTube serves requests like that at a crawl (a second of
 * video took ten); asked in 10 MB ranges it sends at full speed. So mpv talks to this, and this
 * fetches the stream in 10 MB pieces and hands them on as one response. Seeking is just a new
 * request with another start, as mpv already does it.
 */
object LocalProxy {
    private const val CHUNK = 10L shl 20

    private val urls = ConcurrentHashMap<String, String>()

    /**
     * YouTube refused a stream (its address): the link ran out, or is cut short after the first minute. mpv only sees
     * the connection end, and would play on without the sound or take it for the end of the video.
     */
    @Volatile var onRefused: ((String) -> Unit)? = null

    private val server: HttpServer by lazy {
        HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 16).apply {
            createContext("/") { x -> handle(x) }
            executor = Executors.newCachedThreadPool { r -> Thread(r, "stream-proxy").apply { isDaemon = true } }
            start()
        }
    }

    /** the address mpv should open instead of [url] */
    fun wrap(url: String): String {
        val key = Integer.toHexString(url.hashCode()) + Integer.toHexString(url.length)
        urls[key] = url
        return "http://127.0.0.1:${server.address.port}/$key"
    }

    /**
     * YouTube's list of a live stream ([url]) through here, its pieces too: mpv connects over IPv6 when it can, and
     * a list asked for over IPv4 is refused there (Road). The rest of the address stays, FFmpeg looks at its ending.
     */
    fun live(url: String): String = if (isVideoServer(url)) "http://127.0.0.1:${server.address.port}$LIVE" + url.removePrefix("https://") else url

    private const val LIVE = "/live/"
    private fun isVideoServer(url: String) = url.startsWith("https://") && url.removePrefix("https://").substringBefore('/').endsWith(".googlevideo.com")

    private fun handleLive(x: HttpExchange) {
        val url = "https://" + x.requestURI.toString().removePrefix(LIVE)
        if (!isVideoServer(url)) return x.sendResponseHeaders(404, -1)
        Net.calls.newCall(Request.Builder().url(url).apply { x.requestHeaders.getFirst("Range")?.let { header("Range", it) } }.build()).execute().use { r ->
            val body = r.body!!
            val type = r.header("Content-Type") ?: "application/octet-stream"
            x.responseHeaders.add("Content-Type", type)
            r.header("Content-Range")?.let { x.responseHeaders.add("Content-Range", it) }
            if (r.isSuccessful && "mpegurl" in type.lowercase()) {
                val text = body.string().replace(Regex("https://[^\"\\s]+")) { live(it.value) }.toByteArray()
                x.sendResponseHeaders(200, text.size.toLong())
                x.responseBody.use { it.write(text) }
            } else {
                val n = body.contentLength()
                x.sendResponseHeaders(r.code, if (n > 0) n else if (n == 0L) -1 else 0)
                if (n != 0L) x.responseBody.use { out -> body.byteStream().copyTo(out, 64 * 1024) }
            }
        }
    }

    private fun fetch(url: String, from: Long, to: Long): Response {
        var last: Exception? = null
        repeat(3) {
            try {
                val r = Net.calls.newCall(Request.Builder().url(url).header("Range", "bytes=$from-$to").build()).execute()
                if (r.code == 206 || r.code == 200) return r
                r.close()
                last = IOException("HTTP ${r.code}")
                if (r.code == 403 || r.code == 404 || r.code == 410) throw Refused(r.code)
                if (r.code == 416) throw last!!
            } catch (e: Refused) { throw e } catch (e: IOException) { last = e }
        }
        throw last ?: IOException("fetch failed")
    }

    private class Refused(code: Int) : IOException("HTTP $code")

    private fun handle(x: HttpExchange) {
        var url = ""
        try {
            if (x.requestURI.path.startsWith(LIVE)) return handleLive(x)
            url = urls[x.requestURI.path.trimStart('/')] ?: return x.sendResponseHeaders(404, -1)
            // "bytes=a-" or "bytes=a-b"; none means the whole stream
            val range = x.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.split('-')
            val from = range?.getOrNull(0)?.toLongOrNull() ?: 0L
            val wantTo = range?.getOrNull(1)?.toLongOrNull()

            var piece = fetch(url, from, from + CHUNK - 1)
            val total = piece.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                ?: piece.body!!.contentLength().takeIf { it >= 0 }?.plus(from)
            val end = min(wantTo ?: Long.MAX_VALUE, (total ?: Long.MAX_VALUE) - 1)
            x.responseHeaders.add("Content-Type", piece.header("Content-Type") ?: "application/octet-stream")
            x.responseHeaders.add("Accept-Ranges", "bytes")
            if (range != null && total != null) x.responseHeaders.add("Content-Range", "bytes $from-$end/$total")
            val length = if (total != null) end - from + 1 else 0L      // 0: length unknown, chunked
            if (x.requestMethod == "HEAD") { piece.close(); x.sendResponseHeaders(if (range != null) 206 else 200, -1); return }
            x.sendResponseHeaders(if (range != null) 206 else 200, length)

            x.responseBody.use { out ->
                var pos = from
                val buf = ByteArray(256 * 1024)
                while (true) {
                    piece.body!!.byteStream().use { inp ->
                        while (pos <= end) {
                            val n = inp.read(buf, 0, min(buf.size.toLong(), end - pos + 1).toInt())
                            if (n < 0) break
                            out.write(buf, 0, n)
                            pos += n
                        }
                    }
                    piece.close()
                    if (pos > end || total == null) break
                    piece = fetch(url, pos, min(pos + CHUNK - 1, end))
                }
            }
        } catch (_: Refused) {
            onRefused?.invoke(url)
        } catch (_: IOException) {
            // mpv closed the connection (a seek, another quality, the next video): nothing to do
        } finally {
            x.close()
        }
    }
}
