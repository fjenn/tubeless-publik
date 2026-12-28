package app.tubeless.streams

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.URLClassLoader

/** what opening a video gave: links to play, or the message the person reads */
class Opened(
    val client: String = "", val title: String = "", val live: Boolean = false, val hls: String? = null,
    val sound: String? = null, val picture: String? = null, val soundLang: String? = null, val pictureHeight: Int = 0,
    val languages: List<String> = emptyList(),
    val error: String? = null, val errorIsAppMessage: Boolean = false, val ms: Long = 0,
) {
    override fun toString() = error?.let { "error \"$it\"" } ?: "$client \"$title\" sound=$sound hls=$hls"
}

/** a video being opened: [cancel] is the person closing it */
interface Opening { fun cancel(); fun result(withinMs: Long = 90_000): Opened? }

/**
 * The app, started: the real engine in a class loader of its own, so making another one is closing the app and
 * starting it again (nothing kept but its files). Driven from outside through this.
 */
interface App {
    /** opens a video as a click does */
    fun open(id: String): Opening
    /** the playback method picked in Settings ("" the usual order) */
    var method: String
    val methods: List<String>
    /** SABR and TV there or not on this computer; [sabrAnswer] is what YouTube's web page says about a video */
    fun other(sabrAnswer: ((String) -> String?)?, tv: Boolean)
    /** the player reading bytes of a link: the HTTP status, 0 when nothing (or not everything) came */
    fun read(url: String, from: Long, to: Long): Int
}

/** the time the app sees: the computer's, plus the hours a test lets pass */
object Clock {
    @Volatile @JvmStatic var ahead = 0L
    @JvmStatic fun currentTimeMillis() = System.currentTimeMillis() + ahead
    @JvmStatic fun getProperty(k: String): String? = System.getProperty(k)
}

fun startApp(files: File): App {
    val inApp = { n: String -> n.startsWith("app.tubeless.") && (!n.startsWith("app.tubeless.streams.") || n.startsWith("app.tubeless.streams.inapp.")) }
    val urls = System.getProperty("java.class.path").split(File.pathSeparator).map { File(it).toURI().toURL() }.toTypedArray()
    val loader = object : URLClassLoader(urls, Clock::class.java.classLoader) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> = synchronized(getClassLoadingLock(name)) {
            if (!inApp(name)) return super.loadClass(name, resolve)
            findLoadedClass(name) ?: run {
                var b = getResourceAsStream(name.replace('.', '/') + ".class")?.use { it.readBytes() } ?: throw ClassNotFoundException(name)
                if (name == "app.tubeless.engine.Sys") b = withClock(b)
                defineClass(name, b, 0, b.size)
            }
        }
    }
    return loader.loadClass("app.tubeless.streams.inapp.AppInside").getConstructor(File::class.java).newInstance(files) as App
}

/** the app's one place that asks the time (Sys), asking [Clock] instead: the class name swapped in its constant pool */
private fun withClock(b: ByteArray): ByteArray {
    val i = DataInputStream(ByteArrayInputStream(b)); val bytes = ByteArrayOutputStream(); val o = DataOutputStream(bytes)
    o.writeInt(i.readInt()); o.writeInt(i.readInt())
    val n = i.readUnsignedShort(); o.writeShort(n)
    var k = 1; var swapped = false
    while (k < n) {
        val tag = i.readUnsignedByte(); o.writeByte(tag)
        when (tag) {
            1 -> { val s = i.readUTF(); if (s == "java/lang/System") { o.writeUTF("app/tubeless/streams/Clock"); swapped = true } else o.writeUTF(s) }
            5, 6 -> { o.writeLong(i.readLong()); k++ }
            7, 8, 16, 19, 20 -> o.writeShort(i.readUnsignedShort())
            15 -> { o.writeByte(i.readUnsignedByte()); o.writeShort(i.readUnsignedShort()) }
            else -> o.writeInt(i.readInt())
        }
        k++
    }
    i.copyTo(o)
    check(swapped) { "Sys no longer asks java.lang.System for the time" }
    return bytes.toByteArray()
}
