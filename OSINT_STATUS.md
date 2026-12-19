# OSINT feature status

The app contains several different kinds of OSINT features. They are intentionally not all presented as verified identity lookups.

## Live in-app checks

- **PhoneInfoga-compatible native modules:** the local scanner is automatic; public footprint results use the app's native web-search request. The app has no paid API key lookups.
- **Tellows:** the app requests the public caller-reputation response and parses its score, report count, location, and caller type when returned.
- **Keyless caller reports:** the app checks whocalls.app and ShadyCall without a key. It shows their verdict, report and complaint counts, number type and region. These are community and complaint-data leads, not proof of wrongdoing. For +1 numbers it also reads the NANPA area-code file for allocation and in-service data. These sources have no signed key, so results are unverified. whocalls.app data is CC BY 4.0 for non-commercial use; commercial use needs a paid whocalls.app plan. ShadyCall asks for a link back to its report page, and the app shows that link.
- **DuckDuckGo web search:** the app requests exact-number, spam-term, and caller-directory-focused public HTML searches and extracts result titles, snippets, and links. Directory-focused terms include Tellows, Who Called UK, Should I Answer, WhoCallsMe, and Who’s Ringing. Results may be blocked, incomplete, or absent from the search index.
- **GitHub OSINT:** the app uses GitHub's public REST endpoints for usernames and repositories. Unauthenticated requests are rate-limited.
- **Username scanner:** the native merged database loads WhatsMyName, Maigret, Social Analyzer, Sherlock, Tookie-OSINT, the Consensus-OSINT catalogue (forums and community sites) and curated probes, and calls a set of official profile APIs (GitHub, GitLab, Bluesky, Mastodon, Hacker News, Keybase and others). The Bluesky check also shows followed and follower handles, and crates.io shows a linked account when the profile publishes one. The app also embeds upstream Sherlock, Tookie-OSINT, and Blackbird Python scan cores through Chaquopy. The selected tool or all three can be run in-process; results are rendered by the Android UI rather than the upstream terminal interface.
- **Email account discovery:** the app runs its native registration probes (curated checks plus the Blackbird email list) and the embedded Holehe modules (about 146 services) at the same time. The email's local part is also checked against public username profiles using the selected upstream Python scanner.
- **Domain and network checks:** DNS records, RDAP registration data, certificate transparency subdomains (crt.sh and Cert Spotter), Shodan InternetDB host data, Wayback snapshots, Common Crawl indexed URLs, mnemonic PassiveDNS history, RIPEstat and PeeringDB network data, website security checks (MDN Observatory, SSL Labs, headers, robots.txt, sitemap and security.txt), and IP intelligence for the primary IPv4 address (reverse DNS plus hosting location, organisation and ASN from ipwho.is). It also checks the IP owner through the IANA RDAP bootstrap, GreyNoise Community scanner-noise data, and HackerTarget reverse-IP and host search. Hosting location is approximate and belongs to the server, not to a person. Cert Spotter, Common Crawl, GreyNoise and HackerTarget have low anonymous rate limits, so a missing result may mean the source did not answer.
- **Email DNS security:** the app checks DKIM TXT records for a list of common selectors, MTA-STS TXT and policy mode, CAA records, and DNSSEC (DS/DNSKEY) through Cloudflare and Google DNS-over-HTTPS. A missing DKIM selector only means that common selectors did not answer.
- **OpenPGP keys:** the app queries Ubuntu's keyserver, keys.openpgp.org for verified email keys, and the email domain's Web Key Directory (WKD). WKD sends only the Z-Base-32 SHA-1 hash of the local part and checks the domain's published key file.
- **Public name registries:** for a plausible real name, the app checks the ICIJ Offshore Leaks reconciliation API, SEC EDGAR full-text search, the US NPPES NPI Registry and Wikidata. Name screening also queries public Interpol Red Notices with no key. A name match is an investigative lead, not proof of identity. SEC EDGAR and Wikidata require a descriptive User-Agent header.
- **Property sales:** when a postcode in England or Wales is found, the app adds a summary from HM Land Registry Price Paid Data through its free linked-data SPARQL service. It shows the latest sale, a median and a range from at most 100 recent records, not individual addresses. The filing includes the required attribution: Contains HM Land Registry data © Crown copyright and database right 2021. This data is licensed under the Open Government Licence v3.0.
- **Password exposure check:** the Password tab checks one password against Have I Been Pwned Pwned Passwords using k-anonymity. Only the first five characters of the password's SHA-1 hash leave the device. The password is not stored or logged. A no-match result is not proof that a password is safe.
- **Google public-calendar check:** reports only whether the email-specific public calendar URL returned a readable calendar and, if present, its calendar display name. This does not prove that the email owns an active Google account.
- **Email breach check:** the app sends the entered email to XposedOrNot, LeakCheck (public endpoint), HudsonRock Cavalier, ProxyNova COMB, Orelys and indexed web snippets. It shows breach names, exposed data classes, password-storage metrics, leaked credential pairs and recovery hints. Disify adds disposable, role, DNS and free-provider signals for the email address. Kickbox Open and DeBounce add keyless disposable-domain checks. The old Psbdmp paste archive is offline and is not queried. A negative response is not proof that the address has never appeared in a breach.

These scan cores are the actual upstream Python projects, not a Termux shell or subprocess. Their Android adapters normalize results for the app and use the projects' bundled datasets. Tookie's optional Selenium/ChromeDriver scraper is excluded because this app does not ship a compatible browser driver. GitHub OSINT uses GitHub's REST API directly.

The bundled Blackbird core is GPLv3; the source tree includes its license, upstream notices, and vendored corresponding source. Sherlock and Tookie-OSINT are MIT-licensed. WhatsMyName data is CC BY-SA 4.0.

## Native-only UI rule

The current UI does not expose Google dorks, PhoneInfoga/Phonia/IntelBase launchers, WhatsApp/Telegram links, or third-party reverse-lookup buttons. Unsupported providers are not represented by fake cards or simulated results. Google Gaia IDs, service activity, owner names, locations, Maps reviews, and Play Games profiles are not synthesized from an email hash; only values actually returned by a public endpoint may be shown. If a native request is blocked, times out, rate-limited, or has no supported API, the app shows an error, an unreachable count, or an empty result with an explanation.

Result cards may still offer an optional link to the exact public profile or source record that was found. That link is evidence follow-up, not a second search and not a claim of verified ownership.

Phonia-style WhatsApp, Telegram, Viber, and Truecaller shortcuts are not native public APIs and are not represented as successful checks. IntelBase has no supported public API in this project, so it is not queried or simulated.

Who’s Ringing UK is included in the indexed web query and as an optional manual lookup link. Its public pages returned HTTP 403 to the app-style automated request during development, so the app does not scrape or report it as an automatically checked reputation source.

## Estimates

Country, area, time zone, and line type are derived from public numbering metadata and prefixes. They are not live carrier verification and do not prove where a caller is located.

## Interpretation rule

Treat an exact-number report from a named source as evidence about that source's user reports only. Treat no result as "not found by the checked source," not as proof that the number is safe or unassociated with a person.
