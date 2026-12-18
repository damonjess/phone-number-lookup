# Third-party scan engines and data

This application bundles Python scan code from the upstream projects below. Android adapters in `app/src/main/python/upstream_osint.py` call each project's scan logic and convert results for the app UI. The app-specific integration is adapted for Android and does not launch the upstream terminal interface.

## Sherlock

- Project: https://github.com/sherlock-project/sherlock
- Vendored commit: `e40a45ec2a074b90703b3b4b842c8a3adbd6ada3`
- Source: `app/src/main/python/vendor/sherlock_project/`
- License: MIT; license text is included in that directory.
- Android adaptation: pandas is optional and only required by Sherlock's desktop export path; the in-app scanner does not use those exports.

## Blackbird

- Project: https://github.com/antoniaci/blackbird
- Vendored commit: `c8329b2e83f20e3f74b218e68200389d838a6832`
- Source: `app/src/main/python/vendor/blackbird/`
- License: GNU General Public License v3.0; text is included as `app/src/main/python/vendor/blackbird/LICENSE` and at the repository root.
- Android adaptation: the upstream username/email verification functions are called directly with a non-interactive console and local dataset paths. Optional terminal exports, AI features, and file-based command-line flows are not invoked.

## Tookie-OSINT

- Project: https://github.com/Alfredredbird/tookie-osint
- Vendored commit: `ba947ff93ea73b5425a0ee0e7e7a40c1011497f9`
- Source: `app/src/main/python/vendor/tookie_osint/`
- License: MIT; license text is included in that directory.
- Android adaptation: Tookie's normal `scan_site` username scanner is invoked in-process. Import-time SIGINT registration is guarded for worker-thread use. Selenium/ChromeDriver web scraping is optional in the upstream project and is not included as an app feature because this app does not ship a compatible browser driver.

## Holehe

- Project: https://github.com/megadose/holehe
- Vendored commit: `14da70f588538936b20d238783c5e28a0772a2b3`
- Source: `app/src/main/python/vendor/holehe/`
- License: GNU General Public License v3.0; text is included as `app/src/main/python/vendor/holehe/LICENSE.md` and at the repository root.
- Android adaptation: the in-process async site modules are called with concurrency limited to twelve requests and a 60-second overall limit. CLI update checks and terminal output are not used. The adapter keeps the service name/domain/existence status and any recovery hint Holehe returns in the evidence text (recovery email, recovery phone, other metadata). Holehe-only results are labeled unverified unless the app's independent native probes also confirm them.

## WhatsMyName data

The bundled `wmn-data.json` and Blackbird's WhatsMyName integration use data from https://github.com/WebBreacher/WhatsMyName. Blackbird's upstream documentation identifies WhatsMyName data as licensed under Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0). Preserve the upstream attribution and license when redistributing or updating that dataset.

## Consensus-OSINT site catalogue

- Project: https://github.com/OSINT-Experts-Society/Consensus-OSINT
- Data: `consensus_osint/data/sites.json`, downloaded at runtime (not bundled). It is a modified merged catalogue of username definitions from 19 open tools: Sherlock, Maigret, WhatsMyName, Nexfil, Gosearch, Vesper, FindMe, Linkook, SherlockV2, DetectDee, Aliens_eye, UserJoo, Sreg, user-scanner and others. Per-entry `sources` fields record the origin of each row.
- License: the combined source work is GPL-3.0-or-later (full text is the same GPL-3.0 already shipped for Blackbird and Holehe). Included upstream data keeps its own notices: WhatsMyName data is CC BY-SA 4.0; Sherlock, Maigret, Nexfil and the other listed tools publish their own licenses (MIT, Apache-2.0 and others) as recorded in the project's `THIRD_PARTY_NOTICES.txt`.
- Android adaptation: `OsintDatasets.parseConsensus` reads only the username site entries with `message`, `status_code` or `response_url` checks. Disabled entries, non-username IDs and `profile_api` contracts are skipped. The app credits Consensus-OSINT as the source of those rows.

## Coil

- Project: https://github.com/coil-kt/coil
- Dependency: `io.coil-kt:coil-compose:2.7.0`
- License: Apache License 2.0.
- Use: asynchronously renders public avatar URLs in the email-intelligence dashboard; the app does not upload image data to Coil.
