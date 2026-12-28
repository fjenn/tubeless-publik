package app.tubeless.streams

import app.tubeless.desktop.JsCipher
import app.tubeless.desktop.JsHost
import app.tubeless.desktop.JsSabr
import app.tubeless.engine.Cipher
import app.tubeless.engine.Sabr
import app.tubeless.engine.YouTube
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/** The start-up of the desktop app's own SABR and TV methods (as Main.kt wires them), run with the packaged app's Java modules. */
fun main() {
    val dir = File.createTempFile("tubeless-packaged", "").apply { delete(); mkdirs() }
    var bad = 0
    fun ok(what: String, yes: Boolean) { println((if (yes) "ok   " else "FAIL ") + what); if (!yes) bad++ }
    JsHost.libDir = File(dir, "javet")
    if (JsHost.available) { Sabr.dir = File(dir, "sabr"); Sabr.host = JsSabr(); Cipher.solver = JsCipher() }
    ok("the player's menu offers SABR (it has ${YouTube.methods})", "SABR" in YouTube.methods)
    ok("the player's menu offers TV", "TV" in YouTube.methods)
    // offered is not enough: the engine behind both has to start and answer
    ok("their JavaScript engine starts (${JsHost.broken ?: "no trouble"})", runBlocking { JsHost.ready() })
    val script = runBlocking { Cipher.solver?.solve(listOf("abc"), emptyList()); JsHost.running }
    ok("it is still up after a TV link was asked of it", script)
    dir.deleteRecursively()
    println(if (bad == 0) "\nall good" else "\n$bad failed")
    exitProcess(if (bad == 0) 0 else 1)
}
