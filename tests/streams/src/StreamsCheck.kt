package app.tubeless.streams

import app.tubeless.engine.Road
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.system.exitProcess

/**
 * Playing videos when YouTube cuts the links of a visitor short: what a person sees and hears, from opening the video
 * to its last second. Each case starts the app fresh against its own [FakeYouTube]. Exit 1 when one fails.
 */
private const val HOUR = 3_600_000L
private const val GENERATED_SEED = 20261222

private val pictures = listOf(
    Track(137, "video/mp4; codecs=\"avc1.640028\"", 2_400_000, 1080, 1920), Track(136, "video/mp4; codecs=\"avc1.4d401f\"", 1_200_000, 720, 1280),
)
private val aac = Track(140, "audio/mp4; codecs=\"mp4a.40.2\"", 128_000)
private val opus = Track(251, "audio/webm; codecs=\"opus\"", 136_000)

private val song = Clip("song0000001", "A song", 213, pictures + aac + opus)
private val talk = Clip("talk0000001", "A talk", 1800, pictures + aac + opus)
private val lecture = Clip("lecture0001", "A three hour lecture", 10_800, pictures + aac + opus)
private val short = Clip("short000001", "A Short", 34, listOf(Track(137, "video/mp4; codecs=\"avc1.640028\"", 2_400_000, 1920, 1080), aac, opus))
private val old = Clip("old00000001", "An old video", 240, listOf(Track(133, "video/mp4; codecs=\"avc1.4d400d\"", 240_000, 240, 320), aac))
private val dubbed = Clip("dubbed00001", "A Korean video with dubs", 600, pictures +
    Track(140, aac.mime, 128_000, lang = "en-US", default = true) + Track(251, opus.mime, 136_000, lang = "en-US", default = true) +
    Track(140, aac.mime, 128_000, lang = "ko", original = true) + Track(251, opus.mime, 136_000, lang = "ko", original = true))
private val noSizes = Clip("nosizes0001", "A video whose file sizes YouTube leaves out", 300, pictures + aac + opus, sizes = false)
private val liveList = Clip("livelist001", "A live stream", 0, emptyList(), live = true, hls = true)
private val liveBoth = Clip("liveboth001", "A live stream with files too", 0, pictures + aac + opus, live = true, hls = true)
private val all = listOf(song, talk, lecture, short, old, dubbed, noSizes, liveList, liveBoth)

private class Wrong(m: String) : Exception(m)
private fun expect(yes: Boolean, what: () -> String) { if (!yes) throw Wrong(what()) }

private val temp = File.createTempFile("tubeless-streams", "").apply { delete(); mkdirs() }

/** a person at the app, on a computer with its files, against one YouTube */
private class World : AutoCloseable {
    val files = File(temp, "files-${n++}").apply { mkdirs() }
    val yt = FakeYouTube(keys).apply { all.forEach { clips[it.id] = it } }
    var app: App

    init {
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(u: URI) = listOf(if (u.host == "127.0.0.1") Proxy.NO_PROXY else Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", yt.port)))
            override fun connectFailed(u: URI, a: SocketAddress, e: java.io.IOException) {}
        })
        Clock.ahead = 0
        app = startApp(files)
    }

    fun restart() { app = startApp(files) }
    override fun close() = yt.close()

    /** new visitors asked for beyond the one every start needs */
    val again get() = yt.visitorCalls.get() - 1

    /** SABR answers with its own, whole, links */
    fun sabr(yes: Boolean = true, tv: Boolean = false) = app.other(if (yes) { id -> yt.player("WEB", "page", id).toString() } else null, tv)

    fun open(c: Clip, withinMs: Long = 90_000): Opened = app.open(c.id).result(withinMs) ?: throw Wrong("\"${c.title}\" is still loading after ${withinMs / 1000} s")

    /** opens it and plays it through: each file from the start, past the first minute and to its last byte */
    fun watch(c: Clip) = play(c, open(c))

    fun play(c: Clip, o: Opened): Opened {
        expect(o.error == null) { "\"${c.title}\" does not play: $o" }
        expect(o.title == c.title) { "another video plays: $o" }
        expect(o.client == "WEB_SABR" || o.sound != null && o.picture != null) { "no sound or no picture: $o" }
        if (o.client == "WEB_SABR") return o      // its links are the app's own server, fed by YouTube's page
        for ((what, url) in listOf("sound" to o.sound!!, "picture" to o.picture!!)) {
            val rate = c.tracks.first { "&itag=${it.itag}&" in url }.bitrate / 8L
            val size = rate * c.seconds
            for (s in listOf(0, 30, 61, c.seconds / 2, c.seconds - 1).filter { it < c.seconds }.distinct()) {
                val from = rate * s
                val got = app.read(url, from, minOf(from + 65_535, size - 1))
                expect(got == 206) { "the $what of \"${c.title}\" stops at second $s of ${c.seconds} (${o.client}, answer $got)" }
            }
        }
        return o
    }

    fun failsAloud(c: Clip): Opened = open(c).also {
        expect(it.error != null) { "it \"plays\" what YouTube cuts short: $it" }
        expect(it.errorIsAppMessage && it.error!!.isNotBlank()) { "no message to show: $it" }
    }

    /** played with what the first client gave, the same visitor kept, nobody else asked */
    fun asBefore(o: Opened) {
        expect(o.error == null && o.client == "VISIONOS" && o.sound != null && o.picture != null) { "not played as before: $o" }
        expect(yt.visitorCalls.get() == 1) { "it asked for a new visitor" }
        expect(yt.asked.size == 1) { "it asked other clients: ${yt.asked}" }
    }

    companion object { private var n = 0; lateinit var keys: File }
}

private val cases = LinkedHashMap<String, World.() -> Unit>()
private fun case(name: String, f: World.() -> Unit) { check(cases.put(name, f) == null) { name } }

/** the visitors of [bad] are cut short by the usual client; the VR client's links always are */
private fun World.cutFor(vararg bad: Int) { yt.cut = { c, v -> c == "ANDROID_VR" || v.removePrefix("visitor-").toIntOrNull() in bad.toList() } }
private fun World.cutForEveryone() { yt.cut = { _, _ -> true } }

private fun cases() {
    // ---------------------------------------------------------------- the video that fell silent
    case("cut short for this visitor: the video plays whole, as a new visitor") {
        cutFor(1)
        val o = watch(song)
        expect("&who=visitor-2&" in o.sound!! && "&who=visitor-2&" in o.picture!!) { "still the old visitor's links: $o" }
        expect(again == 1) { "$again new visitors asked for" }
    }
    case("cut short: a three hour lecture plays to its last second") { cutFor(1); watch(lecture) }
    case("cut short: a dubbed video plays whole and in its own language") {
        cutFor(1)
        val o = watch(dubbed)
        expect(o.soundLang == "ko") { "it starts in ${o.soundLang}" }
        expect(o.languages.toSet() == setOf("ko", "en-US")) { "its languages: ${o.languages}" }
    }
    case("cut short: the videos after it use the new visitor and need no other") {
        cutFor(1)
        watch(song); val calls = yt.asked.size
        for (c in listOf(talk, short, old, song)) watch(c)
        expect(yt.asked.drop(calls).all { " visitor-2 " in it }) { "asked as ${yt.asked.drop(calls)}" }
        expect(again == 1) { "$again new visitors asked for" }
    }
    case("cut short: the app closed and started again still uses the new visitor") {
        cutFor(1)
        watch(song); restart(); watch(talk)
        expect(yt.asked.last() == "VISIONOS visitor-2 ${talk.id}") { "asked as ${yt.asked.last()}" }
        expect(again == 1) { "$again new visitors asked for" }
    }
    case("cut short in the middle of an evening: the next video still plays whole") {
        watch(song); watch(talk)
        expect(again == 0) { "a new visitor without a reason" }
        cutFor(1); Clock.ahead = 2 * HOUR
        watch(lecture)
    }
    case("cut short twice in an evening: the second new visitor is allowed") {
        cutFor(1); watch(song)
        cutFor(1, 2); Clock.ahead = HOUR; watch(talk)
        expect(again == 2) { "$again new visitors asked for" }
    }
    case("cut short on a slow network: it still plays whole") {
        cutFor(1); yt.trouble = { Trouble.Slow(2_500) }
        val o = open(song); yt.trouble = { null }; play(song, o)
    }

    // ---------------------------------------------------------------- when a new visitor is no help
    case("every visitor cut short: another way plays it, at most two new visitors in six hours") {
        cutForEveryone(); sabr()
        for (c in listOf(song, talk, lecture, dubbed, song, talk)) {
            val o = watch(c)
            expect(o.client == "WEB_SABR") { "a cut-off video plays: $o" }
        }
        expect(again in 1..2) { "$again new visitors asked for" }
        Clock.ahead = 6 * HOUR - 120_000
        watch(lecture)
        expect(again in 1..2) { "$again new visitors within six hours" }
    }
    case("every visitor cut short, the app started again and again: still at most two new visitors in six hours") {
        cutForEveryone(); sabr()
        repeat(3) { watch(song); restart(); sabr(); Clock.ahead += HOUR / 2 }
        expect(again <= 2) { "$again new visitors asked for in an hour and a half" }
    }
    case("six hours later a new visitor may be asked for again, and helps") {
        cutForEveryone(); sabr()
        repeat(3) { watch(song) }
        val before = again
        yt.cut = { c, v -> c == "ANDROID_VR" || v.removePrefix("visitor-").toInt() <= before + 1 }
        Clock.ahead = 6 * HOUR + 60_000
        val o = watch(talk)
        expect(o.client == "VISIONOS") { "not healed: $o" }
        expect(again == before + 1) { "${again - before} new visitors asked for" }
    }
    for ((what, set) in listOf<Pair<String, FakeYouTube.() -> Unit>>(
        "refused" to { visitorTrouble = Trouble.Status(403) }, "answered with an error" to { visitorTrouble = Trouble.Status(500) },
        "cut off" to { visitorTrouble = Trouble.Drop }, "answered with nobody" to { visitorBlank = true })) {
        case("the new visitor is $what: another way plays the video") {
            sabr(); watch(old)
            cutFor(1); yt.set()
            val o = watch(song)
            expect(o.client == "WEB_SABR") { "a cut-off video plays: $o" }
        }
    }
    case("every visitor cut short, no SABR here: the TV way plays it whole") {
        sabr(yes = false, tv = true); yt.cut = { c, _ -> c != "TVHTML5" }
        val o = watch(song)
        expect(o.client == "TVHTML5") { "played by ${o.client}" }
    }
    case("every visitor cut short, YouTube Kids has it: that plays it whole") {
        yt.says = { _, _, _ -> Says.OK }; yt.cut = { c, _ -> c != "ANDROID_KIDS" }
        val o = watch(song)
        expect(o.client == "ANDROID_KIDS") { "played by ${o.client}" }
    }
    case("every visitor cut short, on YouTube Kids too: the way after it plays the video") {
        yt.says = { _, _, _ -> Says.OK }; cutForEveryone(); sabr()
        val o = watch(song)
        expect(o.client == "WEB_SABR") { "a cut-off video plays: $o" }
    }
    case("the usual client doesn't have the video and the next one's links are cut short: another way plays it, the visitor stays") {
        yt.says = { c, _, _ -> if (c == "ANDROID_VR") Says.OK else Says.UNAVAILABLE }; sabr()
        val o = watch(song)
        expect(o.client == "WEB_SABR") { "a cut-off video plays: $o" }
        expect(again == 0) { "$again new visitors asked for" }
    }
    case("every visitor is cut short: the other client's links play the video, right away the next time") {
        yt.cut = { c, _ -> c != "IOS_PRODUCER" }
        expect(watch(song).client == "IOS_PRODUCER") { "not played by the other client" }
        val calls = yt.visitorCalls.get()
        expect(watch(talk).client == "IOS_PRODUCER" && yt.visitorCalls.get() == calls) { "it kept asking for new visitors" }
    }
    case("no way plays it: a message, not a silent picture, each time it is tried") {
        cutForEveryone()
        repeat(4) { failsAloud(song) }
        expect(again in 1..2) { "$again new visitors asked for" }
    }
    case("no way plays it, SABR and TV fail too: a message") {
        cutForEveryone(); app.other({ null }, tv = true); yt.says = { c, _, _ -> if (c == "VISIONOS" || c == "ANDROID_VR") Says.OK else Says.UNAVAILABLE }
        failsAloud(song)
    }
    case("after a message, trying again once YouTube is well plays it") {
        cutForEveryone(); failsAloud(song)
        yt.cut = { c, _ -> c == "ANDROID_VR" }
        watch(song)
    }

    // ---------------------------------------------------------------- the check can't tell
    case("the video servers can't be reached during the check: played as before") {
        yt.videoServersDown = true
        val o = open(song); asBefore(o)
        yt.videoServersDown = false; play(song, o)
    }
    case("the check's connection breaks: played as before") {
        yt.trouble = { Trouble.Drop }
        val o = open(song); asBefore(o)
        yt.trouble = { null }; play(song, o)
    }
    case("the check gets no answer for a long time: played as before") {
        yt.trouble = { Trouble.Slow(45_000) }
        val o = open(song); asBefore(o)
        yt.trouble = { null }; play(song, o)
    }
    for (code in listOf(200, 204, 400, 401, 404, 410, 416, 429, 451, 500, 502, 503)) case("the check is answered $code: played as before") {
        yt.trouble = { Trouble.Status(code) }
        val o = open(song); asBefore(o)
        expect(yt.videoRequests.any { it.sound && it.end && it.track.itag in listOf(140, 251) }) { "the end of the sound was never asked for" }
        yt.trouble = { null }; play(song, o)
    }

    // ---------------------------------------------------------------- everybody else
    for (c in listOf(song, lecture, short, old, noSizes)) case("not affected: ${c.title.replaceFirstChar { it.lowercase() }} plays as before") { asBefore(watch(c)) }
    case("not affected: a dubbed video plays, in its own language") {
        val o = watch(dubbed); asBefore(o)
        expect(o.soundLang == "ko" && o.languages.toSet() == setOf("ko", "en-US")) { "${o.soundLang} of ${o.languages}" }
    }
    for (c in listOf(liveList, liveBoth)) case("not affected: ${c.title.replaceFirstChar { it.lowercase() }} starts, with the same visitor") {
        val o = open(c)
        expect(o.error == null && o.live && o.hls != null && o.client == "VISIONOS") { "$o" }
        expect(again == 0) { "it asked for a new visitor" }
    }
    case("not affected: a visitor YouTube asks to sign in still gets a new one") {
        yt.says = { c, v, _ -> if (v == "visitor-1") Says.SIGN_IN else if (c == "ANDROID_KIDS") Says.UNAVAILABLE else Says.OK }
        watch(song); expect(again == 1) { "$again new visitors asked for" }
    }
    case("not affected: a video that isn't there says so and costs no new visitor") {
        val o = app.open("gone0000001").result()!!
        expect(o.error == "This video is not available") { "$o" }
        expect(again == 0) { "it asked for a new visitor" }
    }

    // ---------------------------------------------------------------- the method picked by hand
    for ((m, client) in listOf("VISIONOS" to "VISIONOS", "ANDROID_VR" to "ANDROID_VR", "KIDS" to "ANDROID_KIDS")) case("$m picked in Settings: used as picked, without the check") {
        yt.says = { _, _, _ -> Says.OK }; cutForEveryone(); sabr(tv = true)
        app.method = m
        repeat(2) {
            val o = open(song)
            expect(o.error == null && o.client == client) { "$o" }
        }
        expect(yt.videoRequests.isEmpty()) { "it checked the links" }
        expect(again == 0) { "it asked for a new visitor" }
        expect(yt.asked.all { it == "$client visitor-1 ${song.id}" }) { "${yt.asked}" }
    }
    case("SABR and TV picked in Settings: used as picked") {
        cutForEveryone(); sabr(tv = true)
        for ((m, client) in listOf("SABR" to "WEB_SABR", "TV" to "TVHTML5")) { app.method = m; val o = open(song); expect(o.client == client) { "$m: $o" } }
        expect(again == 0) { "it asked for a new visitor" }
    }
    case("a method picked, then the usual order again: the video plays whole") {
        cutFor(1); app.method = "VISIONOS"; expect(open(song).client == "VISIONOS") { "not as picked" }
        app.method = ""; watch(song)
    }

    // ---------------------------------------------------------------- impatient people
    case("the video closed while its links are checked: the next one plays whole") {
        cutFor(1); yt.trouble = { Trouble.Slow(3_000) }
        val o = app.open(song.id); waitFor("the check") { yt.videoRequests.isNotEmpty() }; o.cancel()
        yt.trouble = { null }
        watch(talk)
    }
    case("the video closed while a new visitor is on its way: the next one plays whole") {
        watch(old); cutFor(1); yt.visitorTrouble = Trouble.Slow(3_000)
        val o = app.open(song.id); waitFor("the new visitor") { again == 1 }; o.cancel()
        yt.visitorTrouble = null
        watch(talk); watch(song)
        expect(again <= 2) { "$again new visitors asked for" }
    }
    case("the same video opened twice at once, cut short: both play whole") {
        cutFor(1); sabr()
        val two = List(2) { app.open(song.id) }
        two.forEach { play(song, it.result() ?: throw Wrong("still loading")) }
        expect(again <= 2) { "$again new visitors asked for" }
    }
    // Shorts opens its first three together (ShortsWarm), all as the visitor of that moment
    case("three Shorts opened at once, cut short: all play whole") {
        watch(old); cutFor(1)
        val many = List(3) { i -> Clip("shorts0000$i", "Short $i", 90, short.tracks).also { yt.clips[it.id] = it } }
        many.map { it to app.open(it.id) }.forEach { (c, o) -> play(c, o.result() ?: throw Wrong("still loading")) }
        expect(again <= 2) { "$again new visitors asked for" }
    }

    // ---------------------------------------------------------------- made-up evenings
    case("a link is fetched over the address it was made for") {
        val v = "https://rr1---sn-ab.googlevideo.com/videoplayback?expire=1"
        for ((url, family) in listOf(
            "$v&ip=1.2.3.4&id=o-A" to 4, "$v&ip=2800%3Aa4%3Ac0e0%3A%3A1&id=o-A" to 6, "$v&ipbits=0&zip=1.2.3.4" to 0,
            "https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1/ip/1.2.3.4/file/index.m3u8" to 4,
            "https://rr1---sn-ab.googlevideo.com/videoplayback/ip/2800:a4::1/file/seg.ts" to 6,
            "https://example.com/feed.mp3?ip=1.2.3.4" to 0, "https://www.youtube.com/youtubei/v1/player" to Road.family,
        )) expect(Road.of(url) == family) { "$url: ${Road.of(url)}, not $family" }
        // through a proxy (as here) there is one address, the proxy's: nothing to change to
        yt.says = { c, _, _ -> if (c == "VISIONOS") Says.SIGN_IN else Says.UNAVAILABLE }
        open(song)
        expect(Road.family == 0) { "it changed to IPv${Road.family}" }
    }
    case("generated: 60 made-up evenings (seed $GENERATED_SEED)") { evenings() }
}

private fun waitFor(what: String, yes: () -> Boolean) {
    val until = System.currentTimeMillis() + 20_000
    while (!yes()) { expect(System.currentTimeMillis() < until) { "$what never came" }; Thread.sleep(20) }
}

/**
 * Random people: which visitors are cut short and by whom, which ways are there, how the hours pass. For every video v
 * opened at time t (the check working):
 *   it plays        => every byte of it can be read (nothing cut short ever plays)
 *   it doesn't play => a message, and no whole way was left: SABR absent and the usual client cut for the visitor kept
 *   the usual client is whole for the visitor in use => it plays, and that visitor stays
 *   | new visitors in (t - 6 h, t] | <= 2, counted from the app's start (a case of its own counts across starts)
 */
private fun evenings() {
    val r = Random(GENERATED_SEED)
    repeat(60) { e ->
        World().use { w ->
            val cut = (1..40).filter { r.nextInt(100) < 55 }.toSet()
            val kids = r.nextInt(4) == 0; val sabr = r.nextBoolean(); val tv = r.nextInt(4) == 0
            w.yt.cut = { c, v -> when (c) { "VISIONOS" -> v.removePrefix("visitor-").toInt() in cut; "ANDROID_VR" -> true; else -> false } }
            w.yt.says = { c, _, _ -> if (c == "ANDROID_KIDS" && !kids || c == "TVHTML5" && !tv) Says.UNAVAILABLE else Says.OK }
            w.sabr(sabr, tv)
            val story = StringBuilder("evening $e: cut $cut kids=$kids sabr=$sabr tv=$tv;")
            val given = ArrayList<Long>()
            repeat(1 + r.nextInt(8)) {
                Clock.ahead += listOf(0L, 60_000L, HOUR, 3 * HOUR, 6 * HOUR + 1000)[r.nextInt(5)]
                if (r.nextInt(5) == 0) { w.restart(); w.sabr(sabr, tv); given.clear(); story.append(" restart;") }
                val c = listOf(song, talk, lecture, short, old, dubbed)[r.nextInt(6)]
                val had = w.yt.visitors.size
                story.append(" +${Clock.ahead / 60_000} min ${c.id}")
                try {
                    val o = w.open(c)
                    story.append(" -> ${o.error ?: o.client};")
                    val now = w.yt.visitors.size
                    val minute = c.seconds <= FakeYouTube.MINUTE      // too short to be cut
                    if (o.error == null) w.play(c, o)
                    else {
                        expect(o.errorIsAppMessage && o.error.isNotBlank()) { "no message" }
                        expect(!sabr && !kids && !tv && !minute) { "a message although a whole way was there" }
                        expect(now in cut) { "a message although visitor-$now is not cut short" }
                    }
                    if (had > 0 && (had !in cut || minute)) expect(now == had && o.client == "VISIONOS") { "changed what worked: visitor $had to $now, ${o.client}" }
                    repeat(now - maxOf(had, 1)) { given += Clock.ahead }
                    expect(given.count { Clock.ahead - it < 6 * HOUR } <= 2) { "more than two new visitors in six hours" }
                } catch (x: Wrong) { throw Wrong("${x.message}\n       $story") }
            }
            expect(w.yt.surprises.isEmpty()) { "unexpected requests: ${w.yt.surprises}" }
        }
    }
}

fun main(args: Array<String>) {
    World.keys = FakeYouTube.makeKeys(temp)
    System.setProperty("javax.net.ssl.trustStore", File(temp, "trust.p12").path)
    System.setProperty("javax.net.ssl.trustStorePassword", FakeYouTube.PASS)
    cases()
    // a word of the names, or "2/4": the second of four parts, to run them side by side
    val part = args.firstOrNull()?.let { Regex("(\\d+)/(\\d+)").matchEntire(it) }?.destructured?.let { (i, n) -> i.toInt() - 1 to n.toInt() }
    val only = args.firstOrNull().takeIf { part == null }
    var pass = 0; var fail = 0
    for ((i, case) in cases.entries.withIndex()) {
        val (name, f) = case
        if (only != null && !name.contains(only, true)) continue
        if (part != null && i % part.second != part.first) continue
        val t0 = System.nanoTime()
        val wrong = try {
            World().use { w -> w.f(); expect(w.yt.surprises.isEmpty()) { "unexpected requests: ${w.yt.surprises}" } }; null
        } catch (e: Throwable) { if (e is Wrong) e.message else e.stackTraceToString() }
        val s = "%.1f s".format(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0) / 1000.0)
        if (wrong == null) { pass++; println("ok   $name ($s)") } else { fail++; println("FAIL $name ($s)\n       $wrong") }
    }
    temp.deleteRecursively()
    println("\n$pass passed, $fail failed")
    exitProcess(if (fail == 0 && pass > 0) 0 else 1)
}
