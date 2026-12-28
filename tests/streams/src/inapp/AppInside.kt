package app.tubeless.streams.inapp

import app.tubeless.engine.AudioPick
import app.tubeless.engine.Cipher
import app.tubeless.engine.InnerTube
import app.tubeless.engine.JsSolver
import app.tubeless.engine.Net
import app.tubeless.engine.Quality
import app.tubeless.engine.Sabr
import app.tubeless.engine.SabrHost
import app.tubeless.engine.YouTube
import app.tubeless.engine.YtError
import app.tubeless.streams.App
import app.tubeless.streams.Opened
import app.tubeless.streams.Opening
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okio.Path.Companion.toOkioPath
import java.io.File

/** [App] from inside: only what the app's own screens call */
class AppInside(private val files: File) : App {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init { InnerTube.identityFile = File(files, "visitor.json").toOkioPath() }

    override fun open(id: String): Opening {
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        val job = scope.async {
            try {
                val s = YouTube.stream(id)
                // the files the player would take of what it got
                val sound = AudioPick.best(s.audio); val picture = Quality.best(s.video, Quality.AUTO)
                Opened(s.client, s.title, s.live, s.hls, sound?.url, picture?.url, sound?.audioLang, picture?.height ?: 0, s.audio.mapNotNull { it.audioLang }.distinct(), ms = ms())
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { Opened(error = e.message ?: "", errorIsAppMessage = e is YtError, ms = ms()) }
        }
        return object : Opening {
            override fun cancel() { job.cancel() }
            /** null: closed, or still nothing after [withinMs] */
            override fun result(withinMs: Long) = runBlocking { withTimeoutOrNull(withinMs) { job.join(); if (job.isCancelled) null else job.await() } }
        }
    }

    override var method: String by YouTube::force
    override val methods get() = YouTube.methods

    override fun other(sabrAnswer: ((String) -> String?)?, tv: Boolean) {
        Sabr.dir = File(files, "sabr")
        Sabr.host = sabrAnswer?.let { answer ->
            object : SabrHost {
                override suspend fun prepare(id: String, hl: String, gl: String) = answer(id)
                override suspend fun caption(id: String, url: String): String? = null
                override fun start(run: Int, id: String, index: Int, startMs: Long) {}
                override fun allow(run: Int, upTo: Long) {}
                override fun stop(run: Int) {}
            }
        }
        Cipher.solver = if (!tv) null else object : JsSolver {
            override suspend fun load(playerJs: String) = true
            override suspend fun solve(n: List<String>, sig: List<String>) = n.associate { "n:$it" to it } + sig.associate { "sig:$it" to it }
        }
    }

    override fun read(url: String, from: Long, to: Long): Int = try {
        Net.client.newCall(Request.Builder().url(url).header("Range", "bytes=$from-$to").build()).execute().use { r ->
            if (!r.isSuccessful) r.code else if (r.body!!.bytes().size.toLong() == to - from + 1) r.code else 0
        }
    } catch (e: java.io.IOException) { 0 }
}
