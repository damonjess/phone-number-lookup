package com.example.phone_number_lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class ShodanHostReport(
    val ip: String,
    val ports: List<Int>,
    val hostnames: List<String>,
    val cpes: List<String>,
    val vulns: List<String>,
    val tags: List<String>
)

data class RdapDomainSummary(
    val handle: String?,
    val registrar: String?,
    val registeredDate: String?,
    val expirationDate: String?,
    val status: List<String>,
    val nameservers: List<String>
)

data class IpGeoSummary(
    val ip: String,
    val country: String? = null,
    val region: String? = null,
    val city: String? = null,
    val org: String? = null,
    val isp: String? = null,
    val asn: String? = null,
    val reverseDns: List<String> = emptyList()
) {
    /** "City, Region, Country" for display, skipping empty parts. */
    fun placeLabel(): String = listOfNotNull(city, region, country).distinct().joinToString(", ")
}

data class DomainOsintReport(
    val domain: String,
    val aRecords: List<String> = emptyList(),
    val aaaaRecords: List<String> = emptyList(),
    val mxRecords: List<String> = emptyList(),
    val nsRecords: List<String> = emptyList(),
    val txtRecords: List<String> = emptyList(),
    val rdap: RdapDomainSummary? = null,
    val subdomains: List<String> = emptyList(),
    val shodanHost: ShodanHostReport? = null,
    val ipInfo: IpGeoSummary? = null,
    val wayback: WaybackSummary? = null,
    val passiveDns: List<PassiveDnsRecord> = emptyList(),
    val passiveDnsReverse: List<PassiveDnsRecord> = emptyList(),
    val websiteChecks: WebsiteChecksReport? = null,
    val emailSecurity: EmailDnsSecurity? = null,
    val networkRegistry: NetworkRegistryInfo? = null,
    val certSpotter: CertSpotterSummary? = null,
    val commonCrawl: CommonCrawlSummary? = null,
    val ipRdap: IpRdapOwner? = null,
    val greyNoise: GreyNoiseSummary? = null,
    val hackerTarget: HackerTargetSummary? = null,
    val error: String? = null
)

object DomainNetworkOsint {

    fun cleanDomain(raw: String): String {
        var d = raw.trim().lowercase()
        if ("@" in d) d = d.substringAfterLast('@')
        d = d.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        d = d.substringBefore('/').substringBefore('?').substringBefore(':')
        return d.trim('.')
    }

    suspend fun scan(
        rawInput: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): DomainOsintReport = withContext(Dispatchers.IO) {
        val domain = cleanDomain(rawInput)
        if (domain.isBlank() || '.' !in domain) {
            return@withContext DomainOsintReport(domain, error = "Enter a valid domain name (e.g. example.com)")
        }

        val totalChecks = 20
        val checksDone = java.util.concurrent.atomic.AtomicInteger(0)
        suspend fun <T> tracked(block: suspend () -> T): T = try {
            block()
        } finally {
            onProgress(checksDone.incrementAndGet(), totalChecks)
        }

        val aDef = async { tracked { queryDns(domain, "A") } }
        val aaaaDef = async { tracked { queryDns(domain, "AAAA") } }
        val mxDef = async { tracked { queryDns(domain, "MX") } }
        val nsDef = async { tracked { queryDns(domain, "NS") } }
        val txtDef = async { tracked { queryDns(domain, "TXT") } }
        val rdapDef = async { tracked { fetchRdap(domain) } }
        val crtDef = async { tracked { fetchCrtSubdomains(domain) } }
        val waybackDef = async { tracked { IdentityEnricher.queryWaybackCdx(domain) } }

        val aRecords = aDef.await()
        val primaryIp = aRecords.firstOrNull { it.matches(Regex("""\d+\.\d+\.\d+\.\d+""")) }
        val shodanDef = async { tracked { primaryIp?.let { fetchShodanInternetDb(it) } } }
        val ipInfoDef = async { tracked { primaryIp?.let { fetchIpInfo(it) } } }
        val passiveDef = async {
            tracked { withTimeoutOrNull(12_000L) { MnemonicPassiveDns.lookup(domain) }.orEmpty() }
        }
        val passiveReverseDef = async {
            tracked {
                if (primaryIp == null) emptyList()
                else withTimeoutOrNull(12_000L) { MnemonicPassiveDns.lookup(primaryIp) }.orEmpty()
            }
        }
        val websiteDef = async {
            tracked { withTimeoutOrNull(25_000L) { WebsiteInspector.inspect(domain) } }
        }
        val registryDef = async {
            tracked { primaryIp?.let { withTimeoutOrNull(20_000L) { NetworkRegistry.inspect(it) } } }
        }
        val emailSecurityDef = async {
            tracked { withTimeoutOrNull(20_000L) { EmailDnsSecurityInspector.inspect(domain) } }
        }
        val certSpotterDef = async {
            tracked { withTimeoutOrNull(16_000L) { CertSpotter.lookup(domain) } }
        }
        val commonCrawlDef = async {
            tracked { withTimeoutOrNull(32_000L) { CommonCrawlIndex.lookup(domain) } }
        }
        val ipRdapDef = async {
            tracked { primaryIp?.let { withTimeoutOrNull(15_000L) { IanaRdap.lookup(it) } } }
        }
        val greyNoiseDef = async {
            tracked { primaryIp?.let { withTimeoutOrNull(10_000L) { GreyNoiseCommunity.lookup(it) } } }
        }
        val hackerTargetDef = async {
            tracked { withTimeoutOrNull(22_000L) { HackerTarget.lookup(domain, primaryIp) } }
        }

        DomainOsintReport(
            domain = domain,
            aRecords = aRecords,
            aaaaRecords = aaaaDef.await(),
            mxRecords = mxDef.await(),
            nsRecords = nsDef.await(),
            txtRecords = txtDef.await(),
            rdap = rdapDef.await(),
            subdomains = crtDef.await(),
            shodanHost = shodanDef.await(),
            ipInfo = ipInfoDef.await(),
            wayback = waybackDef.await(),
            passiveDns = passiveDef.await(),
            passiveDnsReverse = passiveReverseDef.await(),
            websiteChecks = websiteDef.await(),
            emailSecurity = emailSecurityDef.await(),
            networkRegistry = registryDef.await(),
            certSpotter = certSpotterDef.await(),
            commonCrawl = commonCrawlDef.await(),
            ipRdap = ipRdapDef.await(),
            greyNoise = greyNoiseDef.await(),
            hackerTarget = hackerTargetDef.await()
        )
    }

    /**
     * Where the domain's IPv4 address is hosted: reverse DNS, network owner and an approximate
     * city/country. The location belongs to the server, not to a person.
     */
    private fun fetchIpInfo(ip: String): IpGeoSummary? {
        val reverse = runCatchingCancellable { queryDns("$ip.in-addr.arpa", "PTR") }.getOrDefault(emptyList())
        val response = ScanHttp.get(
            "https://ipwho.is/${ScanHttp.encode(ip)}",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        val parsed = if (response.isOk && response.body.isNotBlank()) {
            parseIpWho(ip, response.body)
        } else {
            null
        }
        if (parsed == null && reverse.isEmpty()) return null
        return (parsed ?: IpGeoSummary(ip)).copy(reverseDns = reverse)
    }

    /** Parses the ipwho.is response for one address. */
    internal fun parseIpWho(ip: String, body: String): IpGeoSummary? {
        return try {
            val root = JSONObject(body)
            if (!root.optBoolean("success", false)) return null
            val connection = root.optJSONObject("connection")
            val summary = IpGeoSummary(
                ip = ip,
                country = root.optCleanString("country"),
                region = root.optCleanString("region"),
                city = root.optCleanString("city"),
                org = connection?.optCleanString("org"),
                isp = connection?.optCleanString("isp"),
                asn = connection?.optCleanString("asn")?.takeIf { it != "0" }
            )
            if (summary.country == null && summary.org == null && summary.isp == null) null else summary
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDns(domain: String, type: String): List<String> {
        val url = "https://cloudflare-dns.com/dns-query?name=${ScanHttp.encode(domain)}&type=$type"
        val response = ScanHttp.get(url, timeoutMs = 8_000, headers = mapOf("Accept" to "application/dns-json"))
        if (!response.isOk || response.body.isBlank()) return emptyList()
        return runCatchingCancellable {
            val answers = JSONObject(response.body).optJSONArray("Answer") ?: return emptyList()
            (0 until answers.length()).mapNotNull { i ->
                answers.optJSONObject(i)?.optString("data")?.trim('"', '.')?.takeIf { it.isNotBlank() }
            }.distinct()
        }.getOrDefault(emptyList())
    }

    private fun fetchRdap(domain: String): RdapDomainSummary? {
        val response = ScanHttp.get(
            "https://rdap.org/domain/${ScanHttp.encode(domain)}",
            timeoutMs = 12_000,
            headers = mapOf("Accept" to "application/rdap+json,application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null

        return runCatchingCancellable {
            val root = JSONObject(response.body)
            val handle = root.optString("handle").takeIf { it.isNotBlank() }

            var registered: String? = null
            var expiration: String? = null
            val events = root.optJSONArray("events")
            if (events != null) {
                for (i in 0 until events.length()) {
                    val ev = events.optJSONObject(i) ?: continue
                    val action = ev.optString("eventAction").lowercase()
                    val date = ev.optString("eventDate").substringBefore('T').takeIf { it.isNotBlank() } ?: continue
                    if (action == "registration") registered = date
                    if (action == "expiration") expiration = date
                }
            }

            var registrar: String? = null
            val entities = root.optJSONArray("entities")
            if (entities != null) {
                for (i in 0 until entities.length()) {
                    val ent = entities.optJSONObject(i) ?: continue
                    val roles = ent.optJSONArray("roles")
                    val isRegistrar = roles != null && (0 until roles.length()).any {
                        roles.optString(it).equals("registrar", ignoreCase = true)
                    }
                    if (isRegistrar) {
                        val vcard = ent.optJSONArray("vcardArray")?.optJSONArray(1)
                        if (vcard != null) {
                            for (j in 0 until vcard.length()) {
                                val item = vcard.optJSONArray(j) ?: continue
                                if (item.optString(0) == "fn") {
                                    registrar = item.optString(3).takeIf { it.isNotBlank() }
                                }
                            }
                        }
                    }
                }
            }

            val statuses = mutableListOf<String>()
            val statusArr = root.optJSONArray("status")
            if (statusArr != null) {
                for (i in 0 until statusArr.length()) {
                    statusArr.optString(i).takeIf { it.isNotBlank() }?.let { statuses += it }
                }
            }

            val nsList = mutableListOf<String>()
            val nsArr = root.optJSONArray("nameservers")
            if (nsArr != null) {
                for (i in 0 until nsArr.length()) {
                    nsArr.optJSONObject(i)?.optString("ldhName")?.lowercase()?.takeIf { it.isNotBlank() }?.let {
                        nsList += it
                    }
                }
            }

            RdapDomainSummary(
                handle = handle,
                registrar = registrar,
                registeredDate = registered,
                expirationDate = expiration,
                status = statuses.distinct(),
                nameservers = nsList.distinct()
            )
        }.getOrNull()
    }

    private fun fetchCrtSubdomains(domain: String): List<String> {
        val url = "https://crt.sh/?q=${ScanHttp.encode("%.$domain")}&output=json"
        val response = ScanHttp.get(url, timeoutMs = 15_000, headers = mapOf("Accept" to "application/json"))
        if (!response.isOk || response.body.isBlank()) return emptyList()

        return runCatchingCancellable {
            val arr = JSONArray(response.body)
            val subs = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val nameValue = obj.optString("name_value")
                for (line in nameValue.lineSequence()) {
                    val clean = line.trim().lowercase().removePrefix("*.")
                    if (clean.endsWith(".$domain") && clean != domain && !clean.contains(' ')) {
                        subs += clean
                    }
                }
                if (subs.size >= 40) break
            }
            subs.sorted()
        }.getOrDefault(emptyList())
    }

    private fun fetchShodanInternetDb(ip: String): ShodanHostReport? {
        val response = ScanHttp.get(
            "https://internetdb.shodan.io/$ip",
            timeoutMs = 10_000,
            headers = mapOf("Accept" to "application/json")
        )
        if (!response.isOk || response.body.isBlank()) return null

        return runCatchingCancellable {
            val root = JSONObject(response.body)
            val ports = root.optJSONArray("ports").toIntList()
            val hostnames = root.optJSONArray("hostnames").toStringList()
            val cpes = root.optJSONArray("cpes").toStringList()
            val vulns = root.optJSONArray("vulns").toStringList()
            val tags = root.optJSONArray("tags").toStringList()
            ShodanHostReport(
                ip = root.optString("ip", ip),
                ports = ports,
                hostnames = hostnames,
                cpes = cpes,
                vulns = vulns,
                tags = tags
            )
        }.getOrNull()
    }

    private fun JSONArray?.toStringList(): List<String> {
        val arr = this ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }

    private fun JSONArray?.toIntList(): List<Int> {
        val arr = this ?: return emptyList()
        return (0 until arr.length()).mapNotNull {
            val v = arr.optInt(it, -1)
            if (v > 0) v else null
        }
    }
}
