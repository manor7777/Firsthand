package app.firsthand.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How hard one host may be hit: at least [minGapMs] between requests, and how long to stand down after it says "slow down". */
data class HostPolicy(val minGapMs: Long = 0, val backoffBaseMs: Long = 30_000, val backoffMaxMs: Long = 15 * 60_000)

/** Thrown instead of making a request while a host has asked us to back off. Callers treat it like any network failure (cached copy, else nothing). */
class HostCoolingDown(val host: String, val retryInMs: Long) : Exception("$host is rate limiting us; retry in ${retryInMs / 1000}s")

/**
 * Keeps the app polite so the user's IP isn't blocked (there is no server in between, so every request comes from the phone).
 * - Spacing: each host has a minimum gap between requests; callers wait their turn (first come, first served).
 * - Back-off: a 429/503 puts the host in a cool-down (its Retry-After, else 30s, doubling per repeat up to 15 min), during which
 *   [acquire] throws [HostCoolingDown] straight away instead of asking again.
 * The clock and sleeper are injectable so the logic is unit-tested without waiting.
 */
class RateLimiter(
    private val policy: (String) -> HostPolicy,
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val lock = Mutex()
    private val nextSlot = HashMap<String, Long>()
    private val coolUntil = HashMap<String, Long>()
    private val strikes = HashMap<String, Int>()

    /** Waits until this host may be asked again; throws [HostCoolingDown] if it told us to back off. */
    suspend fun acquire(host: String) {
        val wait = lock.withLock {
            val t = now()
            coolUntil[host]?.let { if (it > t) throw HostCoolingDown(host, it - t) }
            val gap = policy(host).minGapMs
            val slot = maxOf(t, nextSlot[host] ?: 0L)
            nextSlot[host] = slot + gap
            slot - t
        }
        if (wait > 0) sleep(wait)
    }

    /** Records an answer: 429/503 starts (or lengthens) a cool-down, anything else clears the host's strikes. */
    suspend fun report(host: String, code: Int, retryAfterSec: Long? = null) = lock.withLock {
        if (code == 429 || code == 503) {
            val n = (strikes[host] ?: 0) + 1
            strikes[host] = n
            val p = policy(host)
            val auto = p.backoffBaseMs * (1L shl (n - 1).coerceAtMost(20))
            val ms = (retryAfterSec?.times(1000) ?: auto).coerceIn(1_000L, p.backoffMaxMs)
            coolUntil[host] = now() + ms
        } else if (code in 200..399) {
            strikes.remove(host); coolUntil.remove(host)
        }
    }

    /** Milliseconds left in a host's cool-down (0 if free). */
    suspend fun coolingMs(host: String): Long = lock.withLock { maxOf(0L, (coolUntil[host] ?: 0L) - now()) }
}

/** A tiny in-memory cache with an expiry, so repeating a search within a few minutes costs no request. */
class TtlCache<V>(private val ttlMs: Long, private val now: () -> Long = System::currentTimeMillis, private val max: Int = 40) {
    private val map = LinkedHashMap<String, Pair<Long, V>>()

    @Synchronized fun get(key: String): V? = map[key]?.takeIf { now() - it.first < ttlMs }?.second

    @Synchronized fun put(key: String, value: V) {
        map.remove(key); map[key] = now() to value
        while (map.size > max) map.remove(map.keys.first())
    }
}
