package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parser tests for the Hacker News profile API. */
class PublicProfileApisTest {

    @Test
    fun hackerNewsProfileIsReadFromTheUserObject() {
        val body = """
            {"about":"Bug fixer.","created":1160418092,"id":"pg","karma":157316}
        """.trimIndent()

        val hit = PublicProfileApis.parseHackerNewsUser("pg", body)

        assertNotNull(hit)
        assertEquals("Hacker News", hit?.site)
        assertEquals("https://news.ycombinator.com/user?id=pg", hit?.profileUrl)
        assertEquals("High (official API)", hit?.confidence)
        assertTrue(hit?.evidence.orEmpty().contains("157316 karma"))
        assertTrue(hit?.evidence.orEmpty().contains("joined 2006-10-09"))
    }

    @Test
    fun hackerNewsNullBodyMeansNoAccount() {
        assertNull(PublicProfileApis.parseHackerNewsUser("nobody", "null"))
        assertNull(PublicProfileApis.parseHackerNewsUser("nobody", """{"id":"someoneelse"}"""))
    }

    @Test
    fun hackerNewsSkipsJsonNullFields() {
        val body = """{"id":"pg","about":null,"created":null,"karma":null}"""

        val hit = PublicProfileApis.parseHackerNewsUser("pg", body)

        assertNotNull(hit)
        assertFalse(hit?.evidence.orEmpty().contains("null"))
        assertEquals("Profile returned by Hacker News API", hit?.evidence)
    }
}
