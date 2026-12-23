package com.example.phone_number_lookup

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class HostGateTest {

    @Test
    fun hostKeyIgnoresSubdomainsAndPaths() {
        assertEquals("tumblr.com", HostGate.hostKey("https://{account}.tumblr.com"))
        assertEquals("tumblr.com", HostGate.hostKey("https://www.tumblr.com/{account}"))
        assertEquals("github.com", HostGate.hostKey("https://api.github.com/users/{account}"))
        assertEquals("github.com", HostGate.hostKey("https://github.com/{account}"))
        assertEquals("brave.com", HostGate.hostKey("https://search.brave.com/search?q=x"))
    }

    @Test
    fun countrySecondLevelDomainsKeepThreeLabels() {
        assertEquals("example.co.uk", HostGate.hostKey("https://www.example.co.uk/u/{account}"))
        assertEquals("site.com.au", HostGate.hostKey("https://site.com.au/{account}"))
    }

    @Test
    fun googleDomainsShareOneGateKey() {
        assertEquals("google.com", HostGate.canonicalKey("https://www.google.co.uk/search?q=x"))
        assertEquals("google.com", HostGate.canonicalKey("https://www.google.com/search?q=x"))
        assertEquals("google.com", HostGate.canonicalKey("google.co.uk"))
    }

    @Test
    fun localIpAddressesStayWhole() {
        assertEquals("127.0.0.1", HostGate.hostKey("http://127.0.0.1:8080/api"))
    }

    @Test
    fun requestsToOneHostAreSpacedOut() = runBlocking {
        val key = "spacing-test-${System.nanoTime()}.com"
        val starts = (1..3).map { async { HostGate.run(key, minGapMs = 120) { System.currentTimeMillis() } } }
            .awaitAll().sorted()
        assertTrue("gap 1 was ${starts[1] - starts[0]}", starts[1] - starts[0] >= 100)
        assertTrue("gap 2 was ${starts[2] - starts[1]}", starts[2] - starts[1] >= 100)
    }

    @Test
    fun differentHostsDoNotWaitForEachOther() = runBlocking {
        val a = "a-${System.nanoTime()}.com"
        val b = "b-${System.nanoTime()}.com"
        val begin = System.currentTimeMillis()
        listOf(a, b).map { async { HostGate.run(it, minGapMs = 500) { } } }.awaitAll()
        assertTrue(System.currentTimeMillis() - begin < 300)
    }

    @Test
    fun oneRequestPerHostRunsAtATime() = runBlocking {
        val key = "single-flight-${System.nanoTime()}.com"
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        (1..4).map {
            async {
                HostGate.run(key, minGapMs = 0) {
                    val now = inFlight.incrementAndGet()
                    maxInFlight.accumulateAndGet(now) { old, new -> maxOf(old, new) }
                    delay(60)
                    inFlight.decrementAndGet()
                }
            }
        }.awaitAll()
        assertEquals(1, maxInFlight.get())
    }

    @Test
    fun aCoolDownHoldsBackTheNextRequest() = runBlocking {
        val key = "cool-${System.nanoTime()}.com"
        HostGate.coolDown(key, 250)
        val begin = System.currentTimeMillis()
        HostGate.run(key, minGapMs = 0) { }
        assertTrue(System.currentTimeMillis() - begin >= 200)
        assertEquals(0L, HostGate.cooldownLeftMs(key))
    }

    @Test
    fun aLongCoolDownFailsFastInsteadOfWaiting() = runBlocking {
        val key = "long-cool-${System.nanoTime()}.com"
        HostGate.coolDown(key, 60_000)
        val begin = System.currentTimeMillis()
        val ran = HostGate.runOrNull(key, maxCooldownWaitMs = 5_000) { "ran" }
        assertNull(ran)
        assertTrue(System.currentTimeMillis() - begin < 1_000)
        assertTrue(HostGate.cooldownLeftMs(key) > 50_000)
    }

    @Test(expected = HostGate.CoolingDownException::class)
    fun runThrowsWhenTheCoolDownIsTooLong() = runBlocking {
        val key = "throw-cool-${System.nanoTime()}.com"
        HostGate.coolDown(key, 60_000)
        HostGate.run(key, maxCooldownWaitMs = 5_000) { }
    }
}
