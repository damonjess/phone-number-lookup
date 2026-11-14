package com.example.phone_number_lookup

suspend fun printBreaches() {
    println(EmailAttributionEngine.analyze("alex.smith@gmail.com").timeline)
}
