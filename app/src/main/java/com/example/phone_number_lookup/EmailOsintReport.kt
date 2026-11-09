package com.example.phone_number_lookup

data class UnifiedEmailOsintReport(
    val email: String,
    val riskGrade: String,
    val riskScore: Int,
    val firstSeen: String? = null,
    val lastSeen: String? = null,
    val registrations: List<RegistrationHit> = emptyList(),
    val breaches: List<BreachDetail> = emptyList(),
    val timelineEvents: List<TimelineEvent> = emptyList(),
    val locations: List<AttributedValue> = emptyList(),
    val googleProfile: GoogleAccountMetadata? = null
)
