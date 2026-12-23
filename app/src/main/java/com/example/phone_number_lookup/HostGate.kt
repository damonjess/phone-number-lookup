package com.example.phone_number_lookup

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * One request at a time per website, spaced out. Several entries can point at one host (GitHub
 * User and GitHub Gists, many blogs on one domain), and firing them together is a quick way to
 * be rate-limited. Requests to different hosts are not affected.
 *
 * A host that answers 429 or 503 can be put on cool-down from its Retry-After header (see
 * [ScanHttp]). A request that would have to wait longer than the allowed cool-down fails fast
 * instead of stalling the scan: [runOrNull] returns null, and [run] throws [CoolingDownException].
 */
object HostGate {

    private val locks = ConcurrentHashMap<String, Mutex>()
    private val lastStart = ConcurrentHashMap<String, Long>()
    private val cooldownUntil = ConcurrentHashMap<String, Long>()

    /** Cool-downs longer than this are not waited out; the request fails fast instead. */
    const val DEFAULT_MAX_COOLDOWN_WAIT_MS = 5_000L

    /** Upper bound for a header-driven cool-down, so a bad clock cannot stall the app for hours. */
    private const val MAX_COOLDOWN_MS = 5 * 60_000L

    /** Two domains that serve the same service share one rate-limit bucket. */
    private val KEY_ALIASES = mapOf("google.co.uk" to "google.com")

    private val SECOND_LEVEL = setOf("co", "com", "org", "net", "gov", "ac", "edu")

    class CoolingDownException(val hostKey: String, val waitMs: Long) :
        Exception("$hostKey is cooling down for $waitMs ms")

    /** "https://{account}.tumblr.com/x" and "https://www.tumblr.com/{account}" both give "tumblr.com". */
    internal fun hostKey(urlTemplate: String): String {
        val url = urlTemplate.replace("{account}", "x").replace("{}", "x")
        val host = try {
            URI(if ("://" in url) url else "https://$url").host?.lowercase()
        } catch (_: Exception) {
            null
        } ?: return url.lowercase()

        val bare = host.removePrefix("www.")
        val labels = bare.split('.')
        if (labels.size <= 2) return labels.joinToString(".")
        if (labels.all { label -> label.all { it.isDigit() } }) return bare
        val takeThree = labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVEL
        return labels.takeLast(if (takeThree) 3 else 2).joinToString(".")
    }

    /** Key for the gate and cool-down maps: registrable domain, with site aliases merged. */
    internal fun canonicalKey(urlOrKey: String): String {
        val key = hostKey(urlOrKey)
        return KEY_ALIASES[key] ?: key
    }

    /**
     * Runs [block] while holding this host's lock, so only one request to the host is in flight.
     * Waits until [minGapMs] has passed since the previous request started and until any
     * cool-down has ended. Returns null without running [block] when the cool-down would last
     * longer than [maxCooldownWaitMs].
     */
    suspend fun <T> runOrNull(
        key: String,
        minGapMs: Long = 250,
        maxCooldownWaitMs: Long = DEFAULT_MAX_COOLDOWN_WAIT_MS,
        block: suspend () -> T
    ): T? {
        val host = canonicalKey(key)
        val mutex = locks.getOrPut(host) { Mutex() }
        mutex.withLock {
            while (true) {
                val now = System.currentTimeMillis()
                val coolWait = (cooldownUntil[host] ?: 0L) - now
                if (coolWait > maxCooldownWaitMs) return null
                val gapWait = (lastStart[host] ?: 0L) + minGapMs - now
                val wait = maxOf(coolWait, gapWait)
                if (wait <= 0L) break
                delay(wait)
            }
            lastStart[host] = System.currentTimeMillis()
            return block()
        }
    }

    /**
     * Like [runOrNull], but fails with [CoolingDownException] when the host's cool-down is too
     * long to wait out. Callers that can report a rate-limited result should use [runOrNull].
     */
    suspend fun <T> run(
        key: String,
        minGapMs: Long = 250,
        maxCooldownWaitMs: Long = DEFAULT_MAX_COOLDOWN_WAIT_MS,
        block: suspend () -> T
    ): T = runOrNull(key, minGapMs, maxCooldownWaitMs, block)
        ?: throw CoolingDownException(canonicalKey(key), cooldownLeftMs(key))

    /** Puts [key] on cool-down for [waitMs] from now; a longer existing cool-down is kept. */
    internal fun coolDown(key: String, waitMs: Long) {
        if (waitMs <= 0L) return
        val host = canonicalKey(key)
        val until = System.currentTimeMillis() + waitMs.coerceAtMost(MAX_COOLDOWN_MS)
        cooldownUntil.merge(host, until) { old, new -> maxOf(old, new) }
    }

    /** Drops any cool-down for [key]. Used by tests so one local-server case cannot leak into another. */
    internal fun clearCooldown(key: String) {
        cooldownUntil.remove(canonicalKey(key))
    }

    /** Milliseconds left in this host's cool-down; 0 when it is not cooling down. */
    internal fun cooldownLeftMs(key: String): Long {
        val host = canonicalKey(key)
        val until = cooldownUntil[host] ?: return 0L
        val left = until - System.currentTimeMillis()
        if (left <= 0L) {
            cooldownUntil.remove(host, until)
            return 0L
        }
        return left
    }
}
