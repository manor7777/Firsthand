package app.firsthand.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RateLimiterTest {
    private var clock = 1_000_000L
    private val slept = ArrayList<Long>()
    private fun limiter(p: HostPolicy = HostPolicy(minGapMs = 2_000)) =
        RateLimiter({ p }, now = { clock }, sleep = { ms -> slept += ms; clock += ms })

    @Test fun spacesRequestsToOneHost() = runBlocking {
        val l = limiter()
        l.acquire("a.com"); l.acquire("a.com"); l.acquire("a.com")
        assertEquals(listOf(2_000L, 2_000L), slept) // first goes straight away
    }

    @Test fun hostsAreIndependent() = runBlocking {
        val l = limiter()
        l.acquire("a.com"); l.acquire("b.com")
        assertTrue(slept.isEmpty())
    }

    @Test fun noGapMeansNoWaiting() = runBlocking {
        val l = limiter(HostPolicy())
        repeat(5) { l.acquire("a.com") }
        assertTrue(slept.isEmpty())
    }

    @Test fun backsOffAfter429AndRecovers() = runBlocking {
        val l = limiter(HostPolicy(minGapMs = 0, backoffBaseMs = 30_000))
        l.report("a.com", 429)
        val e = runCatching { l.acquire("a.com") }.exceptionOrNull()
        assertTrue(e is HostCoolingDown)
        assertEquals(30_000L, (e as HostCoolingDown).retryInMs)
        clock += 30_001
        l.acquire("a.com") // cool-down over
    }

    @Test fun repeatedRefusalsBackOffLonger() = runBlocking {
        val l = limiter(HostPolicy(minGapMs = 0, backoffBaseMs = 30_000, backoffMaxMs = 100_000))
        l.report("a.com", 503); assertEquals(30_000L, l.coolingMs("a.com"))
        clock += 30_001; l.report("a.com", 503); assertEquals(60_000L, l.coolingMs("a.com"))
        clock += 60_001; l.report("a.com", 503); assertEquals(100_000L, l.coolingMs("a.com")) // capped
    }

    @Test fun retryAfterWinsAndSuccessClearsStrikes() = runBlocking {
        val l = limiter(HostPolicy(minGapMs = 0, backoffBaseMs = 30_000))
        l.report("a.com", 429, retryAfterSec = 5); assertEquals(5_000L, l.coolingMs("a.com"))
        clock += 5_001; l.report("a.com", 200)
        l.report("a.com", 429); assertEquals(30_000L, l.coolingMs("a.com")) // strikes were reset
    }

    @Test fun otherErrorsDoNotCoolDown() = runBlocking {
        val l = limiter(HostPolicy())
        l.report("a.com", 404); l.report("a.com", 500)
        assertEquals(0L, l.coolingMs("a.com"))
    }

    @Test fun ttlCacheExpires() {
        var t = 0L
        val c = TtlCache<String>(1_000, now = { t }, max = 2)
        c.put("a", "1"); assertEquals("1", c.get("a"))
        t = 1_001; assertNull(c.get("a"))
        t = 0; c.put("a", "1"); c.put("b", "2"); c.put("c", "3")
        assertNull(c.get("a")); assertEquals("3", c.get("c")) // oldest dropped beyond max
    }
}
