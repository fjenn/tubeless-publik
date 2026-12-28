package app.tubeless.engine

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Which of this device's two addresses YouTube sees, IPv6 or IPv4. It judges the two apart: measured 2026-12-28 on
 * one home connection with one visitor, VISIONOS got "Sign in to confirm you're not a bot" over IPv6 for videos that
 * played over IPv4. So a refused video is asked for again from the other address, and what follows stays there.
 *
 * A stream link belongs to the address that asked for it, and names it: one made over IPv4 answers 403 over IPv6
 * where IPv6 is refused. So links are fetched the way they were made ([of]), whoever fetches them.
 */
object Road {
    /** 4 or 6: asked over that one; 0: what the system picks */
    @Volatile var family = 0
        private set
    private var changedAt = 0L
    private val lock = Mutex()

    /** with both refused, going to and fro would only add requests */
    private const val CHANGE_EVERY = 60_000L

    /** the family to fetch [url] over: a stream link's own, [family] for YouTube's sites, 0 (any) for the rest */
    fun of(url: String): Int {
        val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':')
        return when {
            host.endsWith(".googlevideo.com") -> madeOver(url)
            host.endsWith(".youtube.com") -> family
            else -> 0
        }
    }

    /** a link names its asker as "ip=1.2.3.4", a list and its pieces as "/ip/1.2.3.4/" */
    private fun madeOver(url: String): Int {
        val ip = Regex("[?&/]ip[=/]([^&/?]+)").find(url)?.groupValues?.get(1) ?: return 0
        return when { ip.contains(':') || ip.contains("%3A", true) -> 6; ip.count { it == '.' } == 3 -> 4; else -> 0 }
    }

    /** YouTube refused what was asked with [from] as [family]: true when the next request leaves by the other address */
    suspend fun leave(from: Int): Boolean = lock.withLock {
        if (family != from) return@withLock true        // refused together with another one, which changed it
        val now = Sys.nowMs()
        if (changedAt > 0 && now - changedAt in 0 until CHANGE_EVERY) return@withLock false
        val other = Net.otherFamily(from)
        if (other == 0) return@withLock false
        family = other
        changedAt = now
        app.tubeless.ui.E2E.log("road", "ipv" to other)
        true
    }
}
