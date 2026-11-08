package com.example.phone_number_lookup

suspend fun runTest() {
    val report = GoogleMetadataExtractor.extract("alex.smith@gmail.com")
    println(report)
}
