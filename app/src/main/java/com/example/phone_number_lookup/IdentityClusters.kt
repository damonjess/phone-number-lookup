package com.example.phone_number_lookup

/** Profiles on several sites that carry the same display name, i.e. probably one person. */
data class IdentityCluster(
    val displayName: String,
    val sites: List<String>,
    val urls: List<String>,
    val locations: List<String> = emptyList(),
    val reason: String = ""
)

/**
 * Two hits for the same handle are not the same account, and two accounts are not necessarily the
 * same person. A shared display name across unrelated sites is the cheapest signal that they are:
 * this groups hits by the name each profile publishes, and only reports names seen on two or more
 * sites. It is a hint for the analyst, never proof.
 */
object IdentityClusters {

    private val GENERIC_NAMES = setOf(
        "unknown", "profile", "user", "none", "null", "anonymous", "n a",
        "telegram user", "github user", "roblox user", "steam user"
    )

    fun build(
        hits: List<UsernameHit>,
        profiles: List<EnrichedProfileCard> = emptyList(),
        handle: String = ""
    ): List<IdentityCluster> {
        data class Signal(val name: String, val site: String, val url: String, val location: String?)

        val handleKey = normalize(handle)
        val signals = ArrayList<Signal>()

        profiles.forEach { card ->
            val name = card.displayName?.takeIf { isUsable(it, handleKey) } ?: return@forEach
            signals += Signal(name.trim(), card.platform, card.profileUrl, card.location)
        }
        hits.forEach { hit ->
            val (name, location) = factsFromEvidence(hit.evidence)
            val usable = name?.takeIf { isUsable(it, handleKey) } ?: return@forEach
            signals += Signal(usable.trim(), hit.site, hit.profileUrl, location)
        }

        return signals
            .groupBy { normalize(it.name) }
            .mapNotNull { (_, group) ->
                val sites = group.map { it.site }.distinct()
                if (sites.size < 2) return@mapNotNull null
                val label = group.groupingBy { it.name }.eachCount()
                    .maxByOrNull { it.value }?.key ?: return@mapNotNull null
                IdentityCluster(
                    displayName = label,
                    sites = sites,
                    urls = group.map { it.url }.distinct(),
                    locations = group.mapNotNull { it.location?.takeIf(String::isNotBlank) }.distinct(),
                    reason = "Same display name on ${sites.size} sites"
                )
            }
            .sortedWith(
                compareByDescending<IdentityCluster> { it.sites.size }
                    .thenBy { it.displayName.lowercase() }
            )
    }

    /** The API checks put facts in evidence as "name: … · location: … · joined …". */
    internal fun factsFromEvidence(evidence: String): Pair<String?, String?> {
        var name: String? = null
        var location: String? = null
        evidence.split(" · ").forEach { part ->
            val trimmed = part.trim()
            when {
                name == null && trimmed.startsWith("name:", ignoreCase = true) ->
                    name = trimmed.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                location == null && trimmed.startsWith("location:", ignoreCase = true) ->
                    location = trimmed.substringAfter(':').trim().takeIf { it.isNotEmpty() }
            }
        }
        return name to location
    }

    private fun isUsable(name: String, handleKey: String): Boolean {
        val key = normalize(name)
        if (key.length < 3) return false
        if (key in GENERIC_NAMES) return false
        if (key == handleKey) return false
        if (name.startsWith("http", ignoreCase = true) || name.contains('@')) return false
        return true
    }

    private fun normalize(value: String): String =
        value.trim().lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
}
