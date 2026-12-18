package com.example.phone_number_lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Parser tests for the IP intelligence block in the Domain & Network tab. */
class DomainIpIntelTest {

    @Test
    fun readsCountryCityOrganisationAndAsnFromIpWhoIs() {
        val body = """
            {"ip":"8.8.8.8","success":true,"type":"IPv4","country":"United States",
             "region":"California","city":"San Jose",
             "connection":{"asn":15169,"org":"Google LLC","isp":"Google LLC"}}
        """.trimIndent()

        val info = DomainNetworkOsint.parseIpWho("8.8.8.8", body)

        assertEquals("8.8.8.8", info?.ip)
        assertEquals("United States", info?.country)
        assertEquals("California", info?.region)
        assertEquals("San Jose", info?.city)
        assertEquals("Google LLC", info?.org)
        assertEquals("Google LLC", info?.isp)
        assertEquals("15169", info?.asn)
    }

    @Test
    fun failedLookupReturnsNull() {
        assertNull(DomainNetworkOsint.parseIpWho("10.0.0.1", """{"success":false,"message":"Reserved range"}"""))
        assertNull(DomainNetworkOsint.parseIpWho("10.0.0.1", "not json"))
    }

    @Test
    fun locationOnlyResponseStillCounts() {
        val info = DomainNetworkOsint.parseIpWho("1.1.1.1", """{"success":true,"country":"Australia","connection":{}}""")
        assertEquals("Australia", info?.country)
        assertNull(info?.org)
        assertEquals("Australia", info?.placeLabel())
    }

    @Test
    fun jsonNullFieldsBecomeNullNotTheTextNull() {
        val body = """
            {"success":true,"country":"United Kingdom","region":null,"city":"London",
             "connection":{"org":null,"isp":"BT","asn":null}}
        """.trimIndent()

        val info = DomainNetworkOsint.parseIpWho("2.2.2.2", body)

        assertEquals("London, United Kingdom", info?.placeLabel())
        assertEquals("BT", info?.isp)
        assertNull(info?.org)
        assertNull(info?.asn)
    }
}
