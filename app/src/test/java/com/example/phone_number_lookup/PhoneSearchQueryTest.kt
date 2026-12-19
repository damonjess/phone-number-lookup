package com.example.phone_number_lookup

import com.example.phone_number_lookup.ui.viewmodels.PhoneLookupViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSearchQueryTest {
    @Test
    fun createsExactSpamAndCallerDirectorySearches() {
        val queries = SearchRepository.buildPhoneInvestigationQueries(
            listOf("020 3688 7393", "02036887393", "+442036887393")
        )
        assertEquals(3, queries.size)
        assertTrue(queries[0].contains("\"020 3688 7393\""))
        assertTrue(queries[0].contains("\"02036887393\""))
        assertTrue(queries[1].contains("spam OR scam"))
        assertTrue(queries[2].contains("site:tellows.co.uk"))
        assertTrue(queries[2].contains("site:who-called.co.uk"))
        assertTrue(queries[2].contains("site:whosringing.co.uk/number"))
    }

    @Test
    fun emptyInputDoesNotCreateQueries() {
        assertTrue(SearchRepository.buildPhoneInvestigationQueries(emptyList()).isEmpty())
        assertTrue(SearchRepository.buildPhoneInvestigationQueries(listOf(" ")).isEmpty())
    }

    @Test
    fun searchesDoNotProbeAccountSignupServices() {
        val queries = SearchRepository.buildPhoneInvestigationQueries(listOf("+442036887393"))
        val all = queries.joinToString(" ").lowercase()
        assertFalse(all.contains("signup"))
        assertFalse(all.contains("register"))
        assertFalse(all.contains("account"))
    }

    @Test
    fun buildsPrefixFallbackQueriesForUkNumbers() {
        val viewModel = PhoneLookupViewModel(android.app.Application())
        assertEquals(
            listOf("020 7946", "0207946", "+44 20 7946"),
            viewModel.buildPrefixFallbackQueries("+442079460958", "02079460958")
        )
        assertEquals(
            listOf("0121 234", "0121234"),
            viewModel.buildPrefixFallbackQueries("+441212345678", "01212345678")
        )
        assertTrue(viewModel.buildPrefixFallbackQueries("+14155552671", "14155552671").isEmpty())
    }

    @Test
    fun reputationSummaryAndThreatScoreUseRealReports() {
        val spam = SpamReport(
            source = "tellows.co.uk",
            number = "+447700900123",
            score = 9,
            searches = 60,
            comments = 4,
            location = null,
            country = "GB",
            callerType = "Scam",
            callerName = "Fake Bank"
        )
        val reports = listOf(
            ReputationReport(
                source = "Who Called UK",
                url = "https://who-called.co.uk/Number/07700900123",
                hasReports = true,
                reportCount = 3,
                callTypes = listOf("Scam", "Telemarketer"),
                samples = listOf("Said they were from my bank")
            )
        )
        val summary = PhoneReputationAndOsintEngine.buildReputationSummary(spam, reports)
        assertEquals(SpamSeverity.SCAM_FRAUD, summary.severity)
        assertEquals(7, summary.totalUserReports)
        assertEquals(60, summary.totalLookups)
        assertEquals("High", summary.interestTrend)
        assertTrue(summary.communityCallerNames.any { it.value == "Fake Bank" })
        assertTrue(summary.userComments.any { it.comment.contains("bank") })

        val telecom = PhoneReputationAndOsintEngine.buildTelecomProfile("+447700900123", "GB")
        val (score, grade) = PhoneReputationAndOsintEngine.computeThreatScore(telecom, summary)
        assertTrue(score >= 75)
        assertEquals("F", grade)
    }

    @Test
    fun phoneNumberMatchKeepsRealMentionsAndDropsSearchNoise() {
        val e164 = "+447795504158"
        val local = "07795504158"
        assertTrue(OpenWebOsintScraper.matchesPhoneNumber("Call 07795 504 158 today", e164, local))
        assertTrue(OpenWebOsintScraper.matchesPhoneNumber("Phone: +44 7795 504158", e164, local))
        assertTrue(OpenWebOsintScraper.matchesPhoneNumber("https://example.com/447795504158", e164, local))
        assertTrue(OpenWebOsintScraper.matchesPhoneNumber("Call (415) 555-2671", "+14155552671", "14155552671"))
        assertFalse(OpenWebOsintScraper.matchesPhoneNumber("Outlook.com - Microsoft free personal email", e164, local))
        assertFalse(OpenWebOsintScraper.matchesPhoneNumber("FMovies : Watch Movies Online in HD", e164, local))
        assertFalse(OpenWebOsintScraper.matchesPhoneNumber("Different number 020 7946 0958", e164, local))
        assertFalse(OpenWebOsintScraper.matchesPhoneNumber("Ticket 795504158", e164, local))
    }

    @Test
    fun chatLinkOnlyEntriesAreNotShownAsFindings() {
        val link = MessagingAppLinkage(
            platform = "Skype",
            status = "Chat link only",
            checkUrl = "skype:447795504158?chat",
            verifiedPresence = false,
            linkOnly = true
        )
        assertEquals("CHAT LINK", link.statusLabel)
        assertEquals("VERIFIED", link.copy(verifiedPresence = true, linkOnly = false).statusLabel)
        assertEquals("NOT VERIFIED", link.copy(linkOnly = false).statusLabel)
        assertEquals("NOT LINKED", link.copy(linkOnly = false, absentConfirmed = true).statusLabel)
    }
}
