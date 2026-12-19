package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class ComplaintTally(val label: String, val count: Int)

/**
 * US regulator complaint counts for a phone number. Both sources are free and need no key:
 *  - FTC Do Not Call complaints, through the public USACallerLookup JSON endpoint.
 *  - FCC unwanted-call complaints, through the FCC open-data API (Socrata).
 * Complaints are unverified consumer reports, not proof of wrongdoing.
 */
data class UsPhoneComplaintsReport(
    val checked: Boolean = false,
    val ftcChecked: Boolean = true,
    val fccChecked: Boolean = true,
    val ftcTotal: Int = 0,
    val ftcRobocalls: Int = 0,
    val ftcFirstSeen: String? = null,
    val ftcLastSeen: String? = null,
    val ftcStatesReporting: Int = 0,
    val ftcTopSubjects: List<ComplaintTally> = emptyList(),
    val fccTotal: Int = 0,
    val fccTopIssues: List<ComplaintTally> = emptyList(),
    val fccFirstSeen: String? = null,
    val fccLastSeen: String? = null,
    val sourceNote: String = ""
) {
    val hasComplaints: Boolean get() = ftcTotal > 0 || fccTotal > 0
}

object UsPhoneComplaints {

    suspend fun lookup(e164: String): UsPhoneComplaintsReport? = withContext(Dispatchers.IO) {
        val digits = e164.filter { it.isDigit() }
        if (!digits.startsWith("1") || digits.length != 11) return@withContext null
        val national = digits.drop(1)
        val formatted = "${national.substring(0, 3)}-${national.substring(3, 6)}-${national.substring(6)}"

        coroutineScope {
            val ftcDef = async { withTimeoutOrNull(10_000L) { fetchFtc(formatted) } }
            val fccDef = async { withTimeoutOrNull(12_000L) { fetchFcc(formatted, national) } }
            val ftc = ftcDef.await()
            val fcc = fccDef.await()
            if (ftc == null && fcc == null) {
                return@coroutineScope UsPhoneComplaintsReport(
                    checked = false,
                    sourceNote = "FTC and FCC complaint sources did not answer"
                )
            }
            UsPhoneComplaintsReport(
                checked = true,
                ftcChecked = ftc != null,
                fccChecked = fcc != null,
                ftcTotal = ftc?.total ?: 0,
                ftcRobocalls = ftc?.robocalls ?: 0,
                ftcFirstSeen = ftc?.firstSeen,
                ftcLastSeen = ftc?.lastSeen,
                ftcStatesReporting = ftc?.statesReporting ?: 0,
                ftcTopSubjects = ftc?.topSubjects.orEmpty(),
                fccTotal = fcc?.total ?: 0,
                fccTopIssues = fcc?.topIssues.orEmpty(),
                fccFirstSeen = fcc?.firstSeen,
                fccLastSeen = fcc?.lastSeen,
                sourceNote = buildString {
                    append("FTC Do Not Call complaints (USACallerLookup) and FCC unwanted-call complaints (opendata.fcc.gov). Consumer reports are unverified.")
                    if (ftc == null) append(" The FTC source did not answer this time.")
                    if (fcc == null) append(" The FCC source did not answer this time.")
                }
            )
        }
    }

    /** Returns (total, robocalls, firstSeen, lastSeen, statesReporting, topSubjects) or null. */
    private fun fetchFtc(formatted: String): FtcResult? {
        val response = ScanHttp.get(
            url = "https://usacallerlookup.com/wp-json/ucl/v1/number/${ScanHttp.encode(formatted)}",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 100_000
        )
        if (!response.isOk || response.body.isBlank()) return null
        return parseFtc(response.body)
    }

    internal data class FtcResult(
        val total: Int,
        val robocalls: Int,
        val firstSeen: String?,
        val lastSeen: String?,
        val statesReporting: Int,
        val topSubjects: List<ComplaintTally>
    )

    internal fun parseFtc(body: String): FtcResult? = runCatchingCancellable {
        val complaints = JSONObject(body).optJSONObject("complaints") ?: return null
        val subjects = mutableListOf<ComplaintTally>()
        complaints.optJSONArray("top_subjects")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val subject = item.optString("subject").trim().takeIf { it.isNotBlank() } ?: continue
                subjects += ComplaintTally(subject.take(70), item.optInt("complaints", 0))
            }
        }
        FtcResult(
            total = complaints.optInt("total", 0),
            robocalls = complaints.optInt("robocalls", 0),
            firstSeen = complaints.optString("first_seen").takeIf { it.isNotBlank() },
            lastSeen = complaints.optString("last_seen").takeIf { it.isNotBlank() },
            statesReporting = complaints.optInt("states_reporting", 0),
            topSubjects = subjects.take(4)
        )
    }.getOrNull()

    /** Returns (total, topIssues, firstSeen, lastSeen) or null. */
    private fun fetchFcc(formatted: String, national: String): FccResult? {
        val where = ScanHttp.encode("caller_id_number in('$formatted','$national','1$national')")
        val base = "https://opendata.fcc.gov/resource/vakf-fz8e.json"
        val countResponse = ScanHttp.get(
            url = "$base?\$select=count(*)&\$where=$where",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 20_000
        )
        if (!countResponse.isOk || countResponse.body.isBlank()) return null
        val total = runCatchingCancellable {
            JSONArray(countResponse.body).optJSONObject(0)?.optString("count")?.toIntOrNull() ?: 0
        }.getOrDefault(0)

        val rowsResponse = ScanHttp.get(
            url = "$base?\$select=issue,issue_date&\$where=$where&\$order=issue_date DESC&\$limit=200",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json"),
            maxBodyChars = 200_000
        )
        if (!rowsResponse.isOk || rowsResponse.body.isBlank()) {
            return FccResult(total, emptyList(), null, null)
        }
        return parseFccRows(total, rowsResponse.body)
    }

    internal data class FccResult(
        val total: Int,
        val topIssues: List<ComplaintTally>,
        val firstSeen: String?,
        val lastSeen: String?
    )

    internal fun parseFccRows(total: Int, body: String): FccResult? = runCatchingCancellable {
        val arr = JSONArray(body)
        val counts = LinkedHashMap<String, Int>()
        var newest: String? = null
        var oldest: String? = null
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val issue = item.optString("issue").trim().takeIf { it.isNotBlank() } ?: "Other"
            counts[issue] = (counts[issue] ?: 0) + 1
            val date = item.optString("issue_date").substringBefore('T').takeIf { it.length >= 10 }
            if (date != null) {
                if (newest == null || date > newest) newest = date
                if (oldest == null || date < oldest) oldest = date
            }
        }
        FccResult(
            total = total,
            topIssues = counts.entries.sortedByDescending { it.value }
                .take(4)
                .map { ComplaintTally(it.key.take(70), it.value) },
            // The query only returns the newest 200 rows, so the oldest date is a true first only when all rows fit.
            firstSeen = if (total <= arr.length()) oldest else null,
            lastSeen = newest
        )
    }.getOrNull()
}
