package app.tubeless.engine

import app.tubeless.Brand
import kotlinx.serialization.json.JsonPrimitive
import app.tubeless.engine.Volatile

/**
 * The app's one look outside YouTube, at most once a day and only when the setting is on:
 * GitHub, for two public files. Nothing about the user is sent.
 *
 * - clients.json: the InnerTube clients the player asks for streams. YouTube breaks clients
 *   by retiring their versions; with the list fetched here a fix reaches installed apps
 *   without a new release. The last good list is kept, and the built-in one is the fallback.
 * - the releases list: whether a newer version of this app is out.
 */
object Remote {
    // Tubeless's own repository (Brand.REPO); while it is null both looks are off and nothing is fetched.
    private val CLIENTS_URL: String? = Brand.REPO?.let { "https://raw.githubusercontent.com/$it/main/clients.json" }
    private val RELEASES_URL: String? = Brand.REPO?.let { "https://api.github.com/repos/$it/releases?per_page=30" }
    /** whether the update / "What's new" check has anywhere to look */
    val releasesOn: Boolean get() = RELEASES_URL != null
    /** the daily engine check sends its CI token: without one GitHub allows 60 requests an hour per address,
     *  and WARP's shared addresses run out of them */
    var githubToken: String? = null
    private fun ghHeaders() = mapOf("Accept" to "application/vnd.github+json") +
        (githubToken?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap())
    const val DAY = 86_400_000L

    /** where the last good client list is kept; set by the app */
    @Volatile var clientsFile: okio.Path? = null

    /** the list saved by an earlier check, if any; called once at start */
    fun restoreClients() {
        runCatching { clientsFile?.readTextOrNull()?.let(::clients) }?.getOrNull()?.let { Clients.PLAYERS = it }
    }

    /** fetches the client list; keeps the current one when the file is missing or doesn't make sense */
    suspend fun refreshClients() {
        val url = CLIENTS_URL ?: return
        val text = runCatching { Net.get(url) }.getOrNull() ?: return
        val list = runCatching { clients(text) }.getOrNull() ?: return
        Clients.PLAYERS = list
        runCatching { clientsFile?.writeText(text) }
    }

    /**
     * {"players": [{"name": "VISIONOS", "version": "1.02", "id": 101, "userAgent": "...",
     *               "extra": {"deviceMake": "Apple", ...}}, ...]}  (in the order they are tried)
     */
    private fun clients(text: String): List<Client>? {
        val list = parse(text).at("players").arr.mapNotNull { p ->
            Client(
                name = p.at("name").str ?: return@mapNotNull null,
                version = p.at("version").str ?: return@mapNotNull null,
                id = p.at("id").int ?: return@mapNotNull null,
                userAgent = p.at("userAgent").str ?: return@mapNotNull null,
                extra = p.at("extra").obj?.mapValues { (_, v) ->
                    val prim = v as? JsonPrimitive
                    if (prim != null && !prim.isString) prim.content.toIntOrNull() ?: prim.content else v.str ?: ""
                } ?: emptyMap(),
            )
        }
        return list.takeIf { it.isNotEmpty() }
    }

    /** [notes]: its "What's new" lines (see [whatsNew]) */
    data class Release(
        val version: String, val page: String, val download: String?, val notes: List<String> = emptyList(),
        /** every file of the release (the desktop updater picks its own and checks it against SHA256SUMS) */
        val assets: List<Asset> = emptyList(),
    )

    /** a release file; [digest]: GitHub's own "sha256:..." for it, when it gives one */
    data class Asset(val name: String, val url: String, val size: Long, val digest: String?)

    /**
     * Tests (desktop TUBELESS_UPDATE_FEED): the releases list (GitHub's JSON) from somewhere else, a local
     * folder or another address, so the updater can be tried without publishing anything
     */
    var feed: (suspend () -> String?)? = null

    /** one version's "What's new" lines */
    data class Notes(val version: String, val lines: List<String>)

    /** the releases of [tag]'s line on GitHub, newest first, with what each one changed; null when GitHub can't be reached */
    suspend fun releaseNotes(tag: String = "v"): List<Notes>? {
        val url = RELEASES_URL ?: return null
        val text = runCatching { Net.get(url, ghHeaders()) }.getOrNull() ?: return null
        val list = runCatching { parse(text).arr }.getOrNull() ?: return null
        return list.filter { it.at("draft").bool.not() && it.at("tag_name").str?.startsWith(tag) == true }
            .map { Notes(it.at("tag_name").str!!.removePrefix(tag), whatsNew(it.at("body").str ?: "")) }
            .filter { it.lines.isNotEmpty() }
            .sortedByDescending { version(it.version) }
    }

    /**
     * The "### What's new" part of a release's notes, a line each: "- " for a point, "  - " for
     * one under it, plain for a line between them. Links keep their text, code marks and
     * *italics* go; **bold** stays marked for the app to show.
     */
    fun whatsNew(body: String): List<String> {
        val lines = body.replace("\r", "").lines()
        val start = lines.indexOfFirst { it.trimStart().startsWith("#") && it.contains("What's new", ignoreCase = true) }
        if (start < 0) return emptyList()
        val out = mutableListOf<String>()
        for (raw in lines.drop(start + 1)) {
            if (raw.trimStart().startsWith("#")) break
            if (raw.isBlank()) continue
            val indent = raw.length - raw.trimStart().length
            val t = raw.trimStart()
            val point = t.startsWith("- ") || t.startsWith("* ")
            val text = clean(if (point) t.drop(2) else t)
            when {
                point && indent >= 2 -> out += "  - $text"
                point -> out += "- $text"
                // a line carried on from the point above
                indent >= 2 && out.isNotEmpty() -> out[out.lastIndex] = out.last() + " " + text
                else -> out += text
            }
        }
        return out
    }

    private val link = Regex("""\[([^\]]+)]\([^)]*\)""")
    private fun clean(s: String): String =
        s.replace(link, "$1").replace("`", "").replace("<br>", " ")
            .replace("**", "\u0001").replace("*", "").replace("\u0001", "**")
            .replace("> [!", "[!").trim()

    /** whether version [a] comes after [b] ("0.5.10" after "0.5.9") */
    fun newer(a: String, b: String) = version(a) > version(b)

    /**
     * The newest release for this app newer than [current], or null. [tag] is the release
     * line: "v", one release per version with every platform's file (apps up to 0.3.6
     * looked for "desktop-v" on the desktop); [asset] picks the file to offer (".apk", ".msi",
     * ".dmg"), and without one the release page is offered.
     */
    suspend fun newerRelease(tag: String, current: String, asset: String?): Release? =
        newerReleaseWhere(tag, current, asset?.let { a -> { name: String -> name.endsWith(a) } })

    /** the same, with [pick] choosing the file by its name */
    suspend fun newerReleaseWhere(tag: String, current: String, pick: ((String) -> Boolean)?): Release? {
        val text = feed?.let { f -> runCatching { f() }.getOrNull() ?: return null }
            ?: runCatching { Net.get(RELEASES_URL ?: return null, ghHeaders()) }.getOrNull() ?: return null
        val best = runCatching { parse(text).arr }.getOrNull().orEmpty()
            .filter { it.at("draft").bool.not() && it.at("tag_name").str?.startsWith(tag) == true }
            .maxByOrNull { version(it.at("tag_name").str!!.removePrefix(tag)) }
            ?: return null
        val v = best.at("tag_name").str!!.removePrefix(tag)
        if (version(v) <= version(Brand.PUBLIK_VERSION?.takeIf { newer(it, current) } ?: current)) return null // publik edition: a publik-only version (1.0.8.1) counts
        val file = pick?.let { p -> best.at("assets").arr.firstOrNull { it.at("name").str?.let(p) == true }?.at("browser_download_url").str }
        val assets = best.at("assets").arr.mapNotNull { a ->
            Asset(a.at("name").str ?: return@mapNotNull null, a.at("browser_download_url").str ?: return@mapNotNull null,
                a.at("size").long ?: 0L, a.at("digest").str)
        }
        return Release(v, best.at("html_url").str ?: "${Brand.PAGE}/releases", file, whatsNew(best.at("body").str ?: ""), assets)
    }

    /** "0.3.10" → comparable, so 0.3.10 sorts after 0.3.9 */
    private fun version(v: String): Long =
        // publik edition: four parts, so a publik-only version (1.0.8.1) comes after 1.0.8 and before 1.0.9
        v.split('.').take(4).map { it.takeWhile(Char::isDigit).toLongOrNull() ?: 0 }
            .let { p -> (p.getOrElse(0) { 0 } shl 48) + (p.getOrElse(1) { 0 } shl 32) + (p.getOrElse(2) { 0 } shl 16) + p.getOrElse(3) { 0 } }
}
