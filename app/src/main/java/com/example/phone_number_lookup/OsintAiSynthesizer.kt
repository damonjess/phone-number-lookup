package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Optional summary step for a Pilot report.
 *
 * The summary is commentary, not evidence. When a model answers (Gemini or the configured PC
 * bridge), the UI shows it as an AI summary. When no model answers, a fixed rule-based summary
 * is shown and labelled as such. The summary is never added to the sourced findings list.
 */
object OsintAiSynthesizer {
    // Reads the Gemini key from the untracked secrets.properties via BuildConfig (debug only).
    private val LOCAL_GEMINI_API_KEY = BuildConfig.GEMINI_API_KEY

    suspend fun enrichReportWithAi(report: PilotInvestigationReport): PilotInvestigationReport {
        val modelResult = withTimeoutOrNull(12_000L) {
            withContext(Dispatchers.IO) { requestAiSummary(report) }
        }
        return applySummary(report, modelResult)
    }

    /** Pure step that adds the summary row, labels it honestly, and never counts it as a sourced finding. */
    internal fun applySummary(
        report: PilotInvestigationReport,
        modelResult: Pair<String, String>?
    ): PilotInvestigationReport {
        val usedModel = modelResult != null
        val (summary, risk) = modelResult ?: buildLocalFallbackSummary(report)

        val summaryLabel = if (usedModel) "AI Summary" else "Rule-based Summary"
        val summaryAgentStatus = PilotAgentStatus(
            agentId = "agent_ai",
            agentName = summaryLabel,
            question = "What is the overall intelligence verdict?",
            statusText = summary,
            countBadge = if (usedModel) "AI: $risk" else "Rules: $risk",
            isRunning = false,
            isComplete = true,
            timeAgo = formatPilotDuration(System.currentTimeMillis() - report.startedAt),
            findingsCount = 0
        )

        return report.copy(
            aiSummary = summary,
            aiRiskLevel = risk,
            aiSummaryIsModelGenerated = usedModel,
            // The summary is commentary, not a sourced finding, so the findings list is unchanged.
            agentStatuses = listOf(summaryAgentStatus) + report.agentStatuses
        )
    }

    private fun buildLocalFallbackSummary(report: PilotInvestigationReport): Pair<String, String> {
        val risk = when {
            report.totalBreachCount >= 5 -> "HIGH"
            report.totalBreachCount >= 1 || report.linkedAccounts.size >= 15 -> "MEDIUM"
            else -> "LOW"
        }
        val primaryName = report.resolvedNames.firstOrNull()?.value ?: report.target
        val summary = "Target '${report.target}' ($primaryName) matched ${report.linkedAccounts.size} linked platforms " +
            "with ${report.totalBreachCount} breach records and ${report.publicRecords.size} public records. " +
            "Overall exposure level: $risk. This summary uses fixed rules; no AI model answered."
        return summary to risk
    }

    private fun requestAiSummary(report: PilotInvestigationReport): Pair<String, String>? {
        val namesStr = report.resolvedNames.take(5).joinToString(", ") { "${it.value} (${it.source})" }.ifBlank { "None" }
        val accountsStr = report.linkedAccounts.take(15).joinToString(", ") { it.platform }.ifBlank { "None" }
        val breachesStr = report.breachRecords.take(8).joinToString(", ") { it.name }.ifBlank { "None" }
        val locationsStr = report.locations.take(5).joinToString(", ") { it.value }.ifBlank { "None" }
        val topFindingsStr = report.findings.take(10).joinToString("; ") { "${it.sourceName}: ${it.claim}" }

        // 1. Try direct Gemini API if LOCAL_GEMINI_API_KEY is set
        if (LOCAL_GEMINI_API_KEY.isNotBlank()) {
            runCatchingCancellable {
                val prompt = "You are an OSINT analyst. Write a concise 2-to-3 sentence intelligence summary of this target " +
                    "based strictly on the findings below, then state a risk/exposure level (LOW, MEDIUM, or HIGH).\n" +
                    "Target: ${report.target} (${report.detectedType})\n" +
                    "Resolved Names: $namesStr\n" +
                    "Confirmed Accounts (${report.linkedAccounts.size}): $accountsStr\n" +
                    "Breaches (${report.totalBreachCount}): $breachesStr\n" +
                    "Locations: $locationsStr\n" +
                    "Findings: $topFindingsStr"

                val bodyJson = org.json.JSONObject().apply {
                    put("contents", org.json.JSONArray().put(
                        org.json.JSONObject().put("parts", org.json.JSONArray().put(
                            org.json.JSONObject().put("text", prompt)
                        ))
                    ))
                }.toString()

                val url = java.net.URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("x-goog-api-key", LOCAL_GEMINI_API_KEY)
                }
                try {
                    conn.outputStream.use { it.write(bodyJson.toByteArray()) }
                    val code = conn.responseCode
                    if (code == 200) {
                        val respText = conn.inputStream.bufferedReader().readText()
                        val json = org.json.JSONObject(respText)
                        val text = json.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text", "")
                            ?.trim()
                            .orEmpty()
                        if (text.isNotBlank()) {
                            val upper = text.uppercase()
                            val risk = if ("HIGH" in upper) "HIGH" else if ("MEDIUM" in upper) "MEDIUM" else "LOW"
                            android.util.Log.d("OsintAiSynthesizer", "Gemini synthesis succeeded (risk=$risk)")
                            return text to risk
                        }
                    } else {
                        val errText = conn.errorStream?.bufferedReader()?.readText() ?: ""
                        android.util.Log.w("OsintAiSynthesizer", "Gemini API HTTP $code: $errText")
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }

        // 2. Otherwise query the configured PC bridge (see BridgeSettings).
        return runCatchingCancellable {
            val payload = org.json.JSONObject().apply {
                put("target", report.target)
                put("target_type", report.detectedType.name)
                put("names", namesStr)
                put("account_count", report.linkedAccounts.size)
                put("accounts", accountsStr)
                put("breach_count", report.totalBreachCount)
                put("breaches", breachesStr)
                put("locations", locationsStr)
                put("top_findings", topFindingsStr)
            }.toString()

            val url = java.net.URL(BridgeSettings.aiSynthesisUrl())
            val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4000
                readTimeout = 6000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                BridgeSettings.headers().forEach { (name, value) -> setRequestProperty(name, value) }
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray()) }
                if (conn.responseCode == 200) {
                    val respText = conn.inputStream.bufferedReader().readText()
                    val json = org.json.JSONObject(respText)
                    if (json.optBoolean("enabled", false)) {
                        val summary = json.optString("summary", "").trim()
                        val risk = json.optString("risk_level", "LOW").trim()
                        if (summary.isNotBlank()) return summary to risk
                    }
                }
                null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
