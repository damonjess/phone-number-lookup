package com.example.phone_number_lookup

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Exercises the per-site scan flow (control checks, recovery, progress) against a local server. */
class UsernameScanSitesTest {

    private fun probe(host: String, port: Int, name: String, kind: String, knownAccount: String? = null) = SiteProbe(
        name = name,
        category = "social",
        source = "Test",
        method = "GET",
        urlTemplate = "http://$host:$port/$kind/{account}",
        accountMode = AccountMode.RAW,
        profileTemplate = "http://$host:$port/$kind/{account}",
        headers = emptyMap(),
        bodyTemplate = null,
        foundCodes = setOf(200),
        foundStrings = listOf("Profile of"),
        missingCodes = setOf(404),
        missingStrings = emptyList(),
        missingUrls = emptyList(),
        knownAccount = knownAccount
    )

    private fun reply(ex: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray()
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    @Test
    fun scanSitesHandlesHitsControlsRecoveryAndProgress() = runBlocking {
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val server = HttpServer.create(InetSocketAddress("0.0.0.0", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/") { ex ->
            val parts = ex.requestURI.path.trim('/').split('/')
            val kind = parts[0]
            val account = parts.getOrElse(1) { "" }
            counts.getOrPut(kind) { AtomicInteger() }.incrementAndGet()
            when (kind) {
                "found" -> if (account == "alice") reply(ex, 200, "Profile of alice") else reply(ex, 404, "nope")
                "always" -> reply(ex, 200, "Profile of $account")
                "missing" -> reply(ex, 404, "nope")
                "forbidden" -> reply(ex, 403, "Forbidden")
                "challenge" -> reply(ex, 403, "<title>Just a moment...</title><div id=\"cf-chl-widget\"></div>")
                "soft" -> if (account == "knownuser") reply(ex, 200, "Profile of knownuser")
                else reply(ex, 200, "Welcome to the site")
                else -> reply(ex, 404, "?")
            }
        }
        server.start()
        try {
            val port = server.address.port
            // Separate loopback addresses give each test site its own host, so one site's
            // answer does not settle another site's host key and host pacing stays separate.
            val sites = listOf(
                probe("127.0.0.1", port, "FoundSite", "found"),
                probe("127.0.0.2", port, "AlwaysSite", "always"),
                probe("127.0.0.3", port, "MissingSite", "missing"),
                probe("127.0.0.4", port, "ForbiddenSite", "forbidden"),
                probe("127.0.0.5", port, "ChallengeSite", "challenge"),
                probe("127.0.0.6", port, "SoftSite", "soft", knownAccount = "knownuser")
            )
            val progress = mutableListOf<Pair<Int, Int>>()
            val scan = UsernameScanner.scanSites(sites, "alice", concurrency = 16) { done, total ->
                synchronized(progress) { progress += done to total }
            }

            assertEquals(listOf("FoundSite"), scan.hits.map { it.site })
            assertEquals(listOf("AlwaysSite"), scan.discarded)
            assertEquals(
                "issues=${scan.issues}",
                1,
                scan.issues.count { it.site == "ForbiddenSite" && it.reason == ProbeFailure.FORBIDDEN }
            )
            assertEquals(
                1,
                scan.issues.count { it.site == "ChallengeSite" && it.reason == ProbeFailure.CHALLENGE }
            )
            assertTrue("soft site should settle as a real miss", scan.issues.none { it.site == "SoftSite" })
            assertEquals(0, scan.issues.count { it.site == "MissingSite" })
            assertEquals("forbidden site gets a UA retry and one same-site retry", 3, counts["forbidden"]?.get())
            assertEquals("bot-check pages are not retried", 1, counts["challenge"]?.get())
            assertTrue(progress.isNotEmpty())
            assertTrue(progress.all { it.second == sites.size })
            assertEquals((1..sites.size).toList(), progress.map { it.first }.sorted())
        } finally {
            server.stop(0)
            (server.executor as? java.util.concurrent.ExecutorService)?.shutdownNow()
        }
    }

    @Test
    fun retryWithRunsTheScanPipelineAndSettlesRetryableSites() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("0.0.0.0", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/") { ex ->
            val parts = ex.requestURI.path.trim('/').split('/')
            val kind = parts[0]
            val account = parts.getOrElse(1) { "" }
            when (kind) {
                "found" -> if (account == "alice") reply(ex, 200, "Profile of alice") else reply(ex, 404, "nope")
                "always" -> reply(ex, 200, "Profile of $account")
                "missing" -> reply(ex, 404, "nope")
                "forbidden" -> reply(ex, 403, "Forbidden")
                else -> reply(ex, 404, "?")
            }
        }
        server.start()
        try {
            val port = server.address.port
            val sites = listOf(
                probe("127.0.0.11", port, "FoundSite", "found"),
                probe("127.0.0.12", port, "ForbiddenSite", "forbidden"),
                probe("127.0.0.13", port, "MissingSite", "missing"),
                probe("127.0.0.14", port, "AlwaysSite", "always")
            )
            val issues = sites.map { SiteIssue(it.name, it.profileTemplate, ProbeFailure.NETWORK) } +
                SiteIssue("GhostSite", "https://ghost.example/alice", ProbeFailure.NETWORK) +
                SiteIssue("ChallengeSite", "https://challenge.example/alice", ProbeFailure.CHALLENGE)

            val outcome = UsernameScanner.retryWith(sites, "alice", issues, concurrency = 8)

            assertEquals(listOf("FoundSite"), outcome.confirmed.map { it.site })
            assertEquals("matched", outcome.confirmed.single().verificationStatus.lowercase())
            assertEquals(listOf("AlwaysSite"), outcome.discarded)
            assertEquals(setOf("ForbiddenSite", "GhostSite"), outcome.issues.map { it.site }.toSet())
            assertEquals(
                ProbeFailure.FORBIDDEN,
                outcome.issues.first { it.site == "ForbiddenSite" }.reason
            )
        } finally {
            server.stop(0)
            (server.executor as? java.util.concurrent.ExecutorService)?.shutdownNow()
        }
    }

    @Test
    fun scanSitesChecksDifferentHostsInParallel() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("0.0.0.0", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val firstArrived = CountDownLatch(1)
        val secondArrived = CountDownLatch(1)
        val bothInFlight = AtomicBoolean(false)
        server.createContext("/a") { ex ->
            firstArrived.countDown()
            bothInFlight.set(secondArrived.await(2, TimeUnit.SECONDS))
            reply(ex, 404, "nope")
        }
        server.createContext("/b") { ex ->
            firstArrived.await(2, TimeUnit.SECONDS)
            secondArrived.countDown()
            reply(ex, 404, "nope")
        }
        server.start()
        try {
            val port = server.address.port
            val sites = listOf(
                probe("127.0.0.1", port, "HostA", "a"),
                probe("127.0.0.2", port, "HostB", "b")
            )
            UsernameScanner.scanSites(sites, "alice", concurrency = 2)
            assertTrue("two different hosts should be probed at the same time", bothInFlight.get())
        } finally {
            server.stop(0)
            (server.executor as? java.util.concurrent.ExecutorService)?.shutdownNow()
        }
    }
}
