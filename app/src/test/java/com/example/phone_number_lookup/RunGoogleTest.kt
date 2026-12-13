package com.example.phone_number_lookup

import kotlinx.coroutines.runBlocking
import org.junit.Test

import org.junit.Assert.assertNotNull

class RunGoogleTest {
    @Test
    fun doRun() {
        runBlocking {
            val email = "damonkirby86@gmail.com"
            val google = GoogleMetadataExtractor.extract(email)
            println("EXTRACTED GOOGLE META: $google")
            assertNotNull(google)
        }
    }
}
