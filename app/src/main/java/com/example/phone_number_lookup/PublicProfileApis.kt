package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Official, key-free profile APIs. These are queried alongside the HTML site lists because a
 * username can exist on a platform without that platform being part of the merged Sherlock /
 * Tookie / WhatsMyName database, and because an API answer carries facts a status code cannot:
 * display name, location, avatar and join date.
 */
object PublicProfileApis {

    suspend fun lookup(handle: String): List<UsernameHit> = withContext(Dispatchers.IO) {
        val clean = handle.trim().removePrefix("@")
        if (clean.length < 2) return@withContext emptyList()

        listOf(
            async { github(clean) },
            async { gitlab(clean) },
            async { codeberg(clean) },
            async { dockerHub(clean) },
            async { stackExchange(clean) },
            async { mastodon(clean) },
            async { huggingFace(clean) },
            async { mixcloud(clean) },
            async { cratesIo(clean) },
            async { tryHackMe(clean) },
            async { bluesky(clean) },
            async { telegram(clean) },
            async { devTo(clean) },
            async { chessCom(clean) },
            async { lichess(clean) },
            async { steam(clean) },
            async { roblox(clean) },
            async { codewars(clean) },
            async { aniList(clean) },
            async { hackerNews(clean) },
            async { wayback(clean) },
        ).awaitAll().filterNotNull()
    }

    private fun hit(
        site: String,
        category: String,
        url: String,
        handle: String,
        evidence: String,
    ) = UsernameHit(
        site = site,
        category = category,
        source = "Official API",
        profileUrl = url,
        evidence = evidence,
        confidence = "High (official API)",
        verificationStatus = "Matched",
        queriedName = handle,
    )

    private fun github(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://api.github.com/users/${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/vnd.github+json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val login = root.optString("login").takeIf { it.isNotBlank() } ?: return null
            val facts = buildList {
                root.optString("name").takeIf { it.isNotBlank() && it != "null" }?.let { add("name: $it") }
                root.optString("company").takeIf { it.isNotBlank() && it != "null" }?.let { add("company: ${it.trim()}") }
                root.optString("location").takeIf { it.isNotBlank() && it != "null" }?.let { add("location: $it") }
                root.optString("created_at").substringBefore('T').takeIf { it.isNotBlank() }
                    ?.let { add("joined $it") }
                add("${root.optInt("public_repos", 0)} public repos")
            }
            hit(
                site = "GitHub",
                category = "developer",
                url = root.optString("html_url", "https://github.com/$login"),
                handle = login,
                evidence = facts.joinToString(" · "),
            )
        }.getOrNull()
    }

    private fun gitlab(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://gitlab.com/api/v4/users?username=${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val users = JSONArray(response.body)
            if (users.length() == 0) return null
            val user = users.optJSONObject(0) ?: return null
            val username = user.optString("username").takeIf { it.isNotBlank() } ?: return null
            val facts = buildList {
                user.optString("name").takeIf { it.isNotBlank() }?.let { add("name: $it") }
                user.optString("created_at").substringBefore('T').takeIf { it.isNotBlank() }
                    ?.let { add("joined $it") }
            }
            hit(
                site = "GitLab",
                category = "developer",
                url = user.optString("web_url", "https://gitlab.com/$username"),
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by GitLab API" },
            )
        }.getOrNull()
    }

    private fun codeberg(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://codeberg.org/api/v1/users/${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: return null
            val facts = buildList {
                root.optString("full_name").takeIf { it.isNotBlank() }?.let { add("name: $it") }
                root.optString("location").takeIf { it.isNotBlank() }?.let { add("location: $it") }
                root.optString("created").substringBefore('T').takeIf { it.isNotBlank() }?.let { add("joined $it") }
            }
            hit(
                site = "Codeberg",
                category = "developer",
                url = root.optString("html_url", "https://codeberg.org/$username"),
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Codeberg API" },
            )
        }.getOrNull()
    }

    private fun dockerHub(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://hub.docker.com/v2/users/${ScanHttp.encode(handle)}/",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: return null
            val facts = buildList {
                root.optString("full_name").takeIf { it.isNotBlank() }?.let { add("name: $it") }
                root.optString("company").takeIf { it.isNotBlank() }?.let { add("company: $it") }
                root.optString("location").takeIf { it.isNotBlank() }?.let { add("location: $it") }
                root.optString("date_joined").substringBefore('T').takeIf { it.isNotBlank() }
                    ?.let { add("joined $it") }
            }
            hit(
                site = "Docker Hub",
                category = "developer",
                url = "https://hub.docker.com/u/$username",
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Docker Hub API" },
            )
        }.getOrNull()
    }

    private fun stackExchange(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://api.stackexchange.com/2.3/users?inname=${ScanHttp.encode(handle)}&site=stackoverflow",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val items = JSONObject(response.body).optJSONArray("items") ?: return null
            for (i in 0 until items.length()) {
                val user = items.optJSONObject(i) ?: continue
                val display = user.optString("display_name").takeIf { it.isNotBlank() } ?: continue
                // inname is a fuzzy search, so only an exact (case-insensitive) handle counts.
                if (!display.equals(handle, ignoreCase = true)) continue
                val facts = buildList {
                    user.optString("location").takeIf { it.isNotBlank() }?.let { add("location: $it") }
                    user.optLong("creation_date", 0L).takeIf { it > 0 }?.let { add("joined ${dateOf(it)}") }
                    add("reputation ${user.optInt("reputation", 0)}")
                }
                return hit(
                    site = "Stack Overflow",
                    category = "developer",
                    url = user.optString("link", "https://stackoverflow.com/users/${user.optInt("user_id")}"),
                    handle = display,
                    evidence = facts.joinToString(" · "),
                )
            }
            null
        }.getOrNull()
    }

    private fun mastodon(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://mastodon.social/api/v1/accounts/lookup?acct=${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: return null
            val facts = buildList {
                root.optString("display_name").takeIf { it.isNotBlank() }?.let { add("name: $it") }
                root.optString("created_at").substringBefore('T').takeIf { it.isNotBlank() }
                    ?.let { add("joined $it") }
                root.optInt("followers_count", 0).takeIf { it > 0 }?.let { add("$it followers") }
            }
            hit(
                site = "Mastodon",
                category = "social",
                url = root.optString("url", "https://mastodon.social/@$username"),
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Mastodon API" },
            )
        }.getOrNull()
    }

    private fun huggingFace(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://huggingface.co/api/users/${ScanHttp.encode(handle)}/overview",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val user = root.optString("user").takeIf { it.isNotBlank() } ?: handle
            val fullname = root.optString("fullname").takeIf { it.isNotBlank() && it != "null" }
            val org = root.optString("org").takeIf { it.isNotBlank() && it != "null" }
            val models = root.optInt("numModels", 0)
            val datasets = root.optInt("numDatasets", 0)
            val facts = buildList {
                fullname?.let { add("name: $it") }
                org?.let { add("org: $it") }
                if (models > 0) add("$models models")
                if (datasets > 0) add("$datasets datasets")
            }
            hit(
                site = "HuggingFace",
                category = "tech",
                url = "https://huggingface.co/$user",
                handle = user,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by HuggingFace API" },
            )
        }.getOrNull()
    }

    private fun mixcloud(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://api.mixcloud.com/${ScanHttp.encode(handle)}/",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: handle
            val name = root.optString("name").takeIf { it.isNotBlank() }
            val city = root.optString("city").takeIf { it.isNotBlank() }
            val country = root.optString("country").takeIf { it.isNotBlank() }
            val location = listOfNotNull(city, country).joinToString(", ").takeIf { it.isNotBlank() }
            val facts = buildList {
                name?.let { add("name: $it") }
                location?.let { add("location: $it") }
            }
            hit(
                site = "Mixcloud",
                category = "music",
                url = "https://www.mixcloud.com/$username/",
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Mixcloud API" },
            )
        }.getOrNull()
    }

    private fun cratesIo(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://crates.io/api/v1/users/${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val user = JSONObject(response.body).optJSONObject("user") ?: return null
            val login = user.optString("login").takeIf { it.isNotBlank() } ?: return null
            val name = user.optString("name").takeIf { it.isNotBlank() && it != "null" }
            val facts = buildList {
                name?.let { add("name: $it") }
            }
            hit(
                site = "Crates.io",
                category = "tech",
                url = user.optString("url", "https://crates.io/users/$login"),
                handle = login,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Crates.io API" },
            )
        }.getOrNull()
    }

    private fun tryHackMe(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://tryhackme.com/api/v2/public-profile?username=${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val status = root.optString("status")
            if (status != "success" && !root.optBoolean("success", false)) return null
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: handle
            val rank = root.optString("rank").takeIf { it.isNotBlank() }
            val points = root.optInt("points", 0).takeIf { it > 0 }
            val facts = buildList {
                rank?.let { add("rank: $it") }
                points?.let { add("$it pts") }
            }
            hit(
                site = "TryHackMe",
                category = "tech",
                url = "https://tryhackme.com/r/p/$username",
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by TryHackMe API" },
            )
        }.getOrNull()
    }

    /**
     * Bluesky handles are domains, so only the default `handle.bsky.social` form can be guessed.
     * A profile there is real, but it is not proof that it belongs to this person, hence Low.
     */
    private fun bluesky(handle: String): UsernameHit? {
        val actor = "$handle.bsky.social"
        val response = ScanHttp.get(
            "https://public.api.bsky.app/xrpc/app.bsky.actor.getProfile?actor=${ScanHttp.encode(actor)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val resolved = root.optString("handle").takeIf { it.isNotBlank() } ?: return null
            val facts = buildList {
                root.optString("displayName").takeIf { it.isNotBlank() }?.let { add("name: $it") }
                root.optString("createdAt").substringBefore('T').takeIf { it.isNotBlank() }
                    ?.let { add("joined $it") }
                root.optInt("followersCount", 0).takeIf { it > 0 }?.let { add("$it followers") }
                add("default @$actor handle")
            }
            hit(
                site = "Bluesky",
                category = "social",
                url = "https://bsky.app/profile/$resolved",
                handle = resolved,
                evidence = facts.joinToString(" · "),
            ).copy(confidence = "Low (default handle)")
        }.getOrNull()
    }

    /** A t.me page for a missing account has no profile title block at all. */
    private fun telegram(handle: String): UsernameHit? {
        val response = ScanHttp.get("https://t.me/${ScanHttp.encode(handle)}", timeoutMs = 8_000)
        if (!response.isOk || response.body.isBlank()) return null
        if (!response.body.contains("tgme_page_title")) return null
        return runCatching {
            val stripTags = Regex("<[^>]+>")
            val title = Regex("<div class=\"tgme_page_title\"[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(response.body)?.groupValues?.getOrNull(1)
                ?.replace(stripTags, "")?.trim()?.takeIf { it.isNotBlank() } ?: handle
            val extra = Regex("<div class=\"tgme_page_extra\">([^<]+)<")
                .find(response.body)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
            val bio = Regex("<div class=\"tgme_page_description\"[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
                .find(response.body)?.groupValues?.getOrNull(1)
                ?.replace(stripTags, "")?.trim()?.take(100)?.takeIf { it.isNotBlank() }
            val facts = buildList {
                if (!title.equals(handle, ignoreCase = true)) add("name: $title")
                extra?.let { add(it) }
                bio?.let { add(it) }
            }
            hit(
                site = "Telegram",
                category = "messaging",
                url = "https://t.me/$handle",
                handle = handle,
                evidence = facts.joinToString(" · ").ifBlank { "Public t.me profile page exists" },
            )
        }.getOrNull()
    }

    private fun devTo(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://dev.to/api/users/by_username?url=${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: return null
            if (!username.equals(handle, ignoreCase = true)) return null
            val facts = buildList {
                root.optString("name").takeIf { it.isNotBlank() }?.let { add("name: $it") }
                root.optString("location").takeIf { it.isNotBlank() }?.let { add("location: $it") }
                root.optString("joined_at").substringBefore('T').takeIf { it.isNotBlank() }
                    ?.let { add("joined $it") }
                root.optString("github_username").takeIf { it.isNotBlank() }?.let { add("GitHub: $it") }
                root.optString("twitter_username").takeIf { it.isNotBlank() }?.let { add("X: $it") }
            }
            hit(
                site = "Dev.to",
                category = "developer",
                url = "https://dev.to/$username",
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Dev.to API" },
            )
        }.getOrNull()
    }

    private fun chessCom(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://api.chess.com/pub/player/${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: return null
            if (!username.equals(handle, ignoreCase = true)) return null
            val facts = buildList {
                root.optString("name").takeIf { it.isNotBlank() }?.let { add("name: $it") }
                root.optLong("joined", 0L).takeIf { it > 0 }?.let { add("joined ${dateOf(it)}") }
                root.optInt("followers", 0).takeIf { it > 0 }?.let { add("$it followers") }
            }
            hit(
                site = "Chess.com",
                category = "gaming",
                url = "https://www.chess.com/member/$username",
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Chess.com API" },
            )
        }.getOrNull()
    }

    private fun lichess(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://lichess.org/api/user/${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: return null
            val profile = root.optJSONObject("profile")
            val facts = buildList {
                profile?.optString("realName")?.takeIf { it.isNotBlank() }?.let { add("name: $it") }
                profile?.optString("location")?.takeIf { it.isNotBlank() }?.let { add("location: $it") }
                root.optLong("createdAt", 0L).takeIf { it > 0 }?.let { add("joined ${dateOf(it / 1000)}") }
                root.optJSONObject("count")?.optInt("all", 0)?.takeIf { it > 0 }
                    ?.let { add("$it games") }
            }
            hit(
                site = "Lichess",
                category = "gaming",
                url = "https://lichess.org/@/$username",
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Lichess API" },
            )
        }.getOrNull()
    }

    /** Steam returns a 200 error page for unknown custom URLs, but only real profiles carry a steamID64. */
    private fun steam(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://steamcommunity.com/id/${ScanHttp.encode(handle)}/?xml=1",
            timeoutMs = 8_000
        )
        if (!response.isOk || response.body.isBlank()) return null
        if (!Regex("<steamID64>\\d+</steamID64>").containsMatchIn(response.body)) return null
        return runCatching {
            fun tag(name: String): String? = Regex("<$name>([\\s\\S]*?)</$name>")
                .find(response.body)?.groupValues?.getOrNull(1)
                ?.removePrefix("<![CDATA[")?.removeSuffix("]]>")
                ?.trim()?.takeIf { it.isNotBlank() && it != "null" }
            val facts = buildList {
                tag("steamID")?.let { add("name: $it") }
                tag("location")?.let { add("location: $it") }
                tag("summary")?.take(100)?.let { add(it) }
            }
            hit(
                site = "Steam",
                category = "gaming",
                url = "https://steamcommunity.com/id/$handle",
                handle = handle,
                evidence = facts.joinToString(" · ").ifBlank { "Steam profile exists" },
            )
        }.getOrNull()
    }

    private fun roblox(handle: String): UsernameHit? {
        val payload = JSONObject()
            .put("usernames", JSONArray().put(handle))
            .put("excludeBannedUsers", true)
            .toString()
        val response = ScanHttp.post(
            "https://users.roblox.com/v1/usernames/users",
            body = payload,
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val data = JSONObject(response.body).optJSONArray("data") ?: return null
            val user = (0 until data.length()).mapNotNull { data.optJSONObject(it) }
                .firstOrNull { it.optString("name").equals(handle, ignoreCase = true) } ?: return null
            val id = user.optLong("id", 0L)
            val display = user.optString("displayName").takeIf { it.isNotBlank() }
            val facts = buildList {
                display?.takeIf { !it.equals(handle, ignoreCase = true) }?.let { add("name: $it") }
                if (id > 0) add("user id $id")
            }
            hit(
                site = "Roblox",
                category = "gaming",
                url = "https://www.roblox.com/users/$id/profile",
                handle = handle,
                evidence = facts.joinToString(" · ").ifBlank { "Username returned by Roblox API" },
            )
        }.getOrNull()
    }

    private fun codewars(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://www.codewars.com/api/v1/users/${ScanHttp.encode(handle)}",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val root = JSONObject(response.body)
            val username = root.optString("username").takeIf { it.isNotBlank() } ?: return null
            val facts = buildList {
                root.optString("name").takeIf { it.isNotBlank() }?.let { add("name: $it") }
                root.optString("clan").takeIf { it.isNotBlank() && it != "None" }?.let { add("clan: $it") }
                root.optJSONObject("ranks")?.optJSONObject("overall")?.optString("name")
                    ?.takeIf { it.isNotBlank() }?.let { add("rank: $it") }
                root.optInt("honor", 0).takeIf { it > 0 }?.let { add("$it honor") }
                root.optJSONObject("codeChallenges")?.optInt("totalCompleted", 0)?.takeIf { it > 0 }
                    ?.let { add("$it katas") }
            }
            hit(
                site = "Codewars",
                category = "developer",
                url = "https://www.codewars.com/users/$username",
                handle = username,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Codewars API" },
            )
        }.getOrNull()
    }

    private fun aniList(handle: String): UsernameHit? {
        val payload = JSONObject()
            .put("query", "query (\$name: String) { User(name: \$name) { name siteUrl createdAt about } }")
            .put("variables", JSONObject().put("name", handle))
            .toString()
        val response = ScanHttp.post(
            "https://graphql.anilist.co",
            body = payload,
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val user = JSONObject(response.body).optJSONObject("data")?.optJSONObject("User") ?: return null
            val name = user.optString("name").takeIf { it.isNotBlank() } ?: return null
            if (!name.equals(handle, ignoreCase = true)) return null
            val facts = buildList {
                user.optLong("createdAt", 0L).takeIf { it > 0 }?.let { add("joined ${dateOf(it)}") }
                user.optString("about").replace(Regex("[#*\\[\\]]"), " ").trim().take(100)
                    .takeIf { it.isNotBlank() }?.let { add(it) }
            }
            hit(
                site = "AniList",
                category = "hobby",
                url = user.optString("siteUrl").ifBlank { "https://anilist.co/user/$name" },
                handle = name,
                evidence = facts.joinToString(" · ").ifBlank { "Profile returned by AniList API" },
            )
        }.getOrNull()
    }

    /** Evidence that an X/Twitter profile existed at some point, useful when the profile is gone. */
    private fun wayback(handle: String): UsernameHit? {
        val target = "twitter.com/$handle"
        val response = ScanHttp.get(
            "https://web.archive.org/cdx/search/cdx?url=${ScanHttp.encode(target)}" +
                "&output=json&limit=20&filter=statuscode:200",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return runCatching {
            val rows = JSONArray(response.body)
            // Row 0 is the column header; every further row is one archived snapshot.
            if (rows.length() <= 1) return null
            val first = rows.optJSONArray(1) ?: return null
            val timestamp = first.optString(1).takeIf { it.length >= 4 } ?: return null
            val original = first.optString(2).ifBlank { "https://$target" }
            val snapshots = rows.length() - 1
            hit(
                site = "Wayback Machine",
                category = "archive",
                url = "https://web.archive.org/web/$timestamp/$original",
                handle = handle,
                evidence = "${if (snapshots >= 20) "20+" else snapshots} archived X/Twitter " +
                    "snapshots since ${timestamp.take(4)}",
            ).copy(confidence = "Medium (archive record)")
        }.getOrNull()
    }

    private fun hackerNews(handle: String): UsernameHit? {
        val response = ScanHttp.get(
            "https://hacker-news.firebaseio.com/v0/user/${ScanHttp.encode(handle)}.json",
            timeoutMs = 8_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null
        return parseHackerNewsUser(handle, response.body)
    }

    /** Hacker News answers with the user object, or the text `null` when no account has that name. */
    internal fun parseHackerNewsUser(handle: String, body: String): UsernameHit? = runCatching {
        val root = JSONObject(body)
        val id = root.optCleanString("id") ?: return@runCatching null
        if (!id.equals(handle.trim(), ignoreCase = true)) return@runCatching null
        val facts = buildList {
            root.optLong("created", 0L).takeIf { it > 0 }?.let { add("joined ${dateOf(it)}") }
            root.optInt("karma", 0).takeIf { it > 0 }?.let { add("$it karma") }
            root.optCleanString("about")?.replace(Regex("<[^>]+>"), " ")
                ?.replace(Regex("\\s+"), " ")?.trim()?.take(100)
                ?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
        hit(
            site = "Hacker News",
            category = "community",
            url = "https://news.ycombinator.com/user?id=$id",
            handle = id,
            evidence = facts.joinToString(" · ").ifBlank { "Profile returned by Hacker News API" },
        )
    }.getOrNull()

    private fun dateOf(epochSeconds: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date(epochSeconds * 1000L))
}
