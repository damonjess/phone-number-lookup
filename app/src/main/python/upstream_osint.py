"""Mobile adapters for the upstream Sherlock, Blackbird, and Tookie scan cores.

The upstream command-line interfaces are not launched. Their own Python scan
functions are called in-process and their results are normalized for Android.
"""
import asyncio
import contextlib
import io
import json
import os
import random
import sys
import tempfile
import threading
import time
import traceback
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from urllib.parse import urlparse

ROOT = os.path.dirname(os.path.abspath(__file__))
VENDOR = os.path.join(ROOT, "vendor")
SHERLOCK_DIR = os.path.join(VENDOR, "sherlock_project")
BLACKBIRD_DIR = os.path.join(VENDOR, "blackbird")
TOOKIE_DIR = os.path.join(VENDOR, "tookie_osint")
BLACKBIRD_EMAIL_URL = "https://raw.githubusercontent.com/p1ngul1n0/blackbird/main/data/email-data.json"
MAX_EMAIL_DATASET_BYTES = 8 * 1024 * 1024

DEAD_OR_BLOCKED_DOMAINS = (
    # Proof-of-work browser challenge: every automated probe gets HTTP 202, which
    # Sherlock reports as a claimed profile, while the real profile page 404s.
    "airliners.net",
    "aminoapps.com",
    "blip.fm",
    "forum.3dnews.ru",
    "3dnews.ru",
    "chaos.social",
    "bitcoinforum.com",
    "keakr.com",
    "motherless.com",
    "mapify.travel",
    "ogu.gg",
    "pocketstars.com",
    "hubpages.com",
    "ask.fm",
    "vine.co",
    "periscope.tv",
    "pscp.tv",
    "myspace.com",
    "fotolog.com",
    "weheartit.com",
    "tinychat.com",
    "ello.co",
    "smashcast.tv",
    "mixer.com",
    "angel.co",
    "voat.co",
    "gab.com",
    "icq.com",
    "cohost.org",
    "post.news",
    "raidforums.com",
    "breached.vc",
    "cafemom.com",
    "virgool.io",
    "8tracks.com",
    "authorstream.com",
    "babyblog.ru",
    "bodyspace.bodybuilding.com",
    "buymeacoff.ee",
    "colourlovers.com",
    "dating.ru",
    "irc-galleria.net",
    "lushstories.com",
    "parler.com",
    "taringa.net",
    # Adult sites behind bot walls, age checks or soft-404 homepages. Adult sites that
    # answer reliably are covered by the app's curated adult probes.
    "admireme.vip", "adultism.com", "allthingsworn.com", "apclips.com", "babepedia.com",
    "bdsmsingles.com", "beeg.com", "bentbox.co", "bongacams.com", "cam4.com", "camsoda.com",
    "chaturbate.com", "chyoa.com", "erome.com", "f-list.net", "fancentro.com", "fanslist.com",
    "fapello.com", "forumophilia.com", "hanime.tv", "heavy-r.com", "imagefap.com",
    "justfor.fans", "livejasmin.com", "manyvids.com", "modelhub.com", "myfreecams.com",
    "nonktube.com", "onlyfans.com", "pornopedia.com", "pussy.com", "redtube.com",
    "revealme.com", "rockettube.com", "seneporno.com", "sextpanther.com", "shemalestube.com",
    "shesfreaky.com", "showup.tv", "sofurry.com", "spankbang.com", "stars.avn.com",
    "subscribestar.adult", "thatpervert.com", "tryst.link", "watchmyfeed.com", "weasyl.com",
    "xrares.com", "babeshows.co.uk",
)

# Sites whose HTML cannot prove whether an account exists: Twitch renders its not-found page in
# JavaScript and still echoes the handle in canonical links / meta tags for missing accounts.
# The native curated GraphQL probe checks Twitch instead of Sherlock and Tookie.
HTML_UNRELIABLE_USERNAME_SITES = {"twitch.tv"}


def _is_dead_site(name: str, url: str) -> bool:
    lower_name = str(name or "").lower().strip()
    lower_url = str(url or "").lower()
    for dead in DEAD_OR_BLOCKED_DOMAINS:
        base = dead.split(".")[0]
        if dead in lower_url or lower_name == dead or lower_name == base:
            return True
    return False


def _json_result(sites_checked=0, hits=None, issues=None, error=None, answered=None):
    return {
        "sitesChecked": int(sites_checked or 0),
        "hits": hits or [],
        "discarded": [],
        "issues": issues or [],
        "answered": answered or [],
        **({"error": str(error)} if error else {}),
    }


def _clear_cli_modules():
    # Sherlock is separately namespaced. Blackbird and Tookie both use the
    # generic top-level package name `modules`, so they must be invoked
    # sequentially and imported from only one vendor tree at a time.
    for name in list(sys.modules):
        if name == "modules" or name.startswith("modules.") or name == "config":
            del sys.modules[name]
    sys.path[:] = [p for p in sys.path if p not in (BLACKBIRD_DIR, TOOKIE_DIR)]


def _site_key(url_or_host):
    """One rate-limit key per website: api.github.com and github.com are both github.com."""
    raw = str(url_or_host or "").strip().lower()
    if not raw:
        return ""
    try:
        host = urlparse(raw).netloc if "://" in raw else raw.split("/")[0]
    except ValueError:
        host = raw.split("/")[0]
    host = host.split("@")[-1].split(":")[0].strip(".")
    if host.startswith("www."):
        host = host[4:]
    labels = [part for part in host.split(".") if part]
    if len(labels) <= 2:
        key = ".".join(labels)
    elif len(labels[-1]) == 2 and labels[-2] in {"co", "com", "org", "net", "gov", "ac", "edu"}:
        key = ".".join(labels[-3:])
    else:
        key = ".".join(labels[-2:])
    return "google.com" if key == "google.co.uk" else key


def _normalise_skip_hosts(skip_hosts):
    """Accepts a comma-separated string or a list; returns registrable host keys."""
    if not skip_hosts:
        return set()
    parts = skip_hosts.split(",") if isinstance(skip_hosts, str) else list(skip_hosts)
    return {_site_key(part) for part in parts if str(part or "").strip()}


# Mirrors the module-name -> domain table in holehe/core.py (launch_module). It is used to
# match Holehe modules against the native email probes and to pace each module's own host.
HOLEHE_MODULE_DOMAINS = {
    'aboutme': 'about.me', 'adobe': 'adobe.com', 'amazon': 'amazon.com', 'anydo': 'any.do',
    'duolingo': 'duolingo.com', 'facebook': 'facebook.com',
    'archive': 'archive.org', 'armurerieauxerre': 'armurerie-auxerre.com',
    'atlassian': 'atlassian.com', 'babeshows': 'babeshows.co.uk',
    'badeggsonline': 'badeggsonline.com', 'biosmods': 'bios-mods.com',
    'biotechnologyforums': 'biotechnologyforums.com', 'bitmoji': 'bitmoji.com',
    'blablacar': 'blablacar.com', 'blackworldforum': 'blackworldforum.com', 'blip': 'blip.fm',
    'blitzortung': 'forum.blitzortung.org', 'bluegrassrivals': 'bluegrassrivals.com',
    'bodybuilding': 'bodybuilding.com', 'buymeacoffee': 'buymeacoffee.com',
    'cambridgemt': 'discussion.cambridge-mt.com', 'caringbridge': 'caringbridge.org',
    'chinaphonearena': 'chinaphonearena.com', 'clashfarmer': 'clashfarmer.com',
    'codecademy': 'codecademy.com', 'codeigniter': 'forum.codeigniter.com',
    'codepen': 'codepen.io', 'coroflot': 'coroflot.com', 'cpaelites': 'cpaelites.com',
    'cpahero': 'cpahero.com', 'cracked_to': 'cracked.to', 'crevado': 'crevado.com',
    'deliveroo': 'deliveroo.com', 'demonforums': 'demonforums.net', 'devrant': 'devrant.com',
    'diigo': 'diigo.com', 'discord': 'discord.com', 'docker': 'docker.com',
    'dominosfr': 'dominos.fr', 'ebay': 'ebay.com', 'ello': 'ello.co', 'envato': 'envato.com',
    'eventbrite': 'eventbrite.com', 'evernote': 'evernote.com', 'fanpop': 'fanpop.com',
    'firefox': 'firefox.com', 'flickr': 'flickr.com', 'freelancer': 'freelancer.com',
    'freiberg': 'drachenhort.user.stunet.tu-freiberg.de', 'garmin': 'garmin.com',
    'github': 'github.com', 'google': 'google.com', 'gravatar': 'gravatar.com',
    'imgur': 'imgur.com', 'instagram': 'instagram.com', 'issuu': 'issuu.com',
    'koditv': 'forum.kodi.tv', 'komoot': 'komoot.com', 'laposte': 'laposte.fr',
    'lastfm': 'last.fm', 'lastpass': 'lastpass.com', 'mail_ru': 'mail.ru',
    'mybb': 'community.mybb.com', 'myspace': 'myspace.com',
    'nattyornot': 'nattyornotforum.nattyornot.com', 'naturabuy': 'naturabuy.fr',
    'ndemiccreations': 'forum.ndemiccreations.com', 'nextpvr': 'forums.nextpvr.com',
    'nike': 'nike.com', 'odnoklassniki': 'ok.ru', 'office365': 'office365.com',
    'onlinesequencer': 'onlinesequencer.net', 'parler': 'parler.com', 'patreon': 'patreon.com',
    'pinterest': 'pinterest.com', 'plurk': 'plurk.com', 'pornhub': 'pornhub.com',
    'protonmail': 'protonmail.ch', 'quora': 'quora.com', 'rambler': 'rambler.ru',
    'redtube': 'redtube.com', 'replit': 'replit.com', 'rocketreach': 'rocketreach.co',
    'samsung': 'samsung.com', 'seoclerks': 'seoclerks.com', 'sevencups': '7cups.com',
    'smule': 'smule.com', 'snapchat': 'snapchat.com', 'soundcloud': 'soundcloud.com',
    'sporcle': 'sporcle.com', 'spotify': 'spotify.com', 'strava': 'strava.com',
    'taringa': 'taringa.net', 'teamtreehouse': 'teamtreehouse.com', 'tellonym': 'tellonym.me',
    'thecardboard': 'thecardboard.org', 'therianguide': 'forums.therian-guide.com',
    'thevapingforum': 'thevapingforum.com', 'tumblr': 'tumblr.com', 'tunefind': 'tunefind.com',
    'twitter': 'twitter.com', 'venmo': 'venmo.com', 'vivino': 'vivino.com',
    'voxmedia': 'voxmedia.com', 'vrbo': 'vrbo.com', 'vsco': 'vsco.co', 'wattpad': 'wattpad.com',
    'wordpress': 'wordpress.com', 'xing': 'xing.com', 'xnxx': 'xnxx.com',
    'xvideos': 'xvideos.com', 'yahoo': 'yahoo.com', 'hubspot': 'hubspot.com',
    'pipedrive': 'pipedrive.com', 'insightly': 'insightly.com', 'nutshell': 'nutshell.com',
    'zoho': 'zoho.com', 'axonaut': 'axonaut.com', 'amocrm': 'amocrm.com', 'nimble': 'nimble.com',
    'nocrm': 'nocrm.io', 'teamleader': 'teamleader.eu',
}


class _HostPacer:
    """Spaces request starts to one host for the thread-based tools (Sherlock, Tookie)."""

    def __init__(self, gap_seconds=0.3):
        self._gap = gap_seconds
        self._guard = threading.Lock()
        self._locks = {}
        self._last = {}

    def lock_for(self, url):
        key = _site_key(url)
        with self._guard:
            lock = self._locks.get(key)
            if lock is None:
                lock = threading.Lock()
                self._locks[key] = lock
            return key, lock

    def wait_locked(self, key):
        now = time.monotonic()
        delay = self._last.get(key, 0.0) + self._gap - now
        if delay > 0:
            time.sleep(delay)
        self._last[key] = time.monotonic()

    def delay(self, url):
        key, lock = self.lock_for(url)
        with lock:
            self.wait_locked(key)


class _AsyncHostPacer:
    """Spaces request starts to one host for Blackbird's asyncio engine."""

    def __init__(self, gap_seconds=0.25):
        self._gap = gap_seconds
        self._locks = {}
        self._last = {}

    async def wait(self, url):
        key = _site_key(url)
        lock = self._locks.get(key)
        if lock is None:
            lock = asyncio.Lock()
            self._locks[key] = lock
        async with lock:
            now = time.monotonic()
            delay = self._last.get(key, 0.0) + self._gap - now
            if delay > 0:
                await asyncio.sleep(delay)
            self._last[key] = time.monotonic()


class _HostCoolingDown(BaseException):
    """Raised inside Holehe's client when a host's cool-down is too long to wait out.

    It derives from BaseException so Holehe's launch_module (which catches Exception) cannot
    turn it into an ordinary error item; the Holehe loop records it as a 429 instead.
    """

    def __init__(self, host, wait_seconds):
        super().__init__("%s cooling down for %.1f s" % (host, wait_seconds))
        self.host = host
        self.wait_seconds = wait_seconds


def _holehe_domain(website):
    return HOLEHE_MODULE_DOMAINS.get(getattr(website, "__name__", ""), "")


_ORIGINAL_BLACKBIRD_REQUEST = None
_BLACKBIRD_PACER = None


async def _paced_blackbird_request(method, url, session, config, data=None, customHeaders=None):
    pacer = _BLACKBIRD_PACER
    if pacer is not None:
        await pacer.wait(url)
    return await _ORIGINAL_BLACKBIRD_REQUEST(
        method, url, session, config, data=data, customHeaders=customHeaders
    )


def _prepare_email_dataset():
    """Use the current upstream site list when reachable; never lose the bundled fallback."""
    bundled_path = os.path.join(BLACKBIRD_DIR, "data", "email-data.json")
    try:
        request = urllib.request.Request(
            BLACKBIRD_EMAIL_URL,
            headers={"User-Agent": "PhoneNumberLookup/1.0", "Accept": "application/json"},
        )
        with urllib.request.urlopen(request, timeout=8) as response:
            raw = response.read(MAX_EMAIL_DATASET_BYTES + 1)
        if len(raw) > MAX_EMAIL_DATASET_BYTES:
            return bundled_path
        dataset = json.loads(raw.decode("utf-8"))
        sites = dataset.get("sites") if isinstance(dataset, dict) else None
        if not isinstance(sites, list) or not sites:
            return bundled_path
        if any(not isinstance(site, dict) or not site.get("name") or not site.get("uri_check") for site in sites):
            return bundled_path
        fd, path = tempfile.mkstemp(prefix="blackbird-email-", suffix=".json")
        with os.fdopen(fd, "w", encoding="utf-8") as output:
            json.dump(dataset, output, ensure_ascii=False)
        return path
    except Exception:
        return bundled_path


def run_sherlock_python(username, max_sites=150, skip_hosts=None):
    username = str(username).strip().lstrip("@")
    if not username:
        return json.dumps(_json_result(error="Enter a username"))
    try:
        if VENDOR not in sys.path:
            sys.path.insert(0, VENDOR)
        from sherlock_project.sherlock import sherlock
        from sherlock_project.sites import SitesInformation
        from sherlock_project.notify import QueryNotify
        from sherlock_project.result import QueryStatus

        class SilentNotify(QueryNotify):
            def start(self, message=None):
                pass
            def update(self, result):
                pass
            def finish(self, message=None):
                pass

        sites_obj = SitesInformation(data_file_path=os.path.join(SHERLOCK_DIR, "resources", "data.json"))
        sites = {
            site.name: site.information
            for site in sites_obj
            if _site_key(site.information.get("urlProbe") or site.information.get("url") or "")
            not in HTML_UNRELIABLE_USERNAME_SITES
            and not _is_dead_site(site.name, site.information.get("urlProbe") or site.information.get("url") or "")
        }
        if max_sites and int(max_sites) > 0:
            sites = dict(list(sites.items())[:int(max_sites)])
        skip_keys = _normalise_skip_hosts(skip_hosts)
        if skip_keys:
            sites = {
                name: info for name, info in sites.items()
                if _site_key(info.get("urlProbe") or info.get("url") or "") not in skip_keys
            }

        # Pace at the HTTP adapter instead of replacing SherlockFuturesSession: the
        # vendored class calls super(SherlockFuturesSession, self), so replacing that
        # module name makes the lookup resolve to the subclass and recurses forever.
        import requests.adapters
        pacer = _HostPacer(0.3)
        original_send = requests.adapters.HTTPAdapter.send

        def _paced_send(adapter, request, *args, **kwargs):
            pacer.delay(request.url)
            return original_send(adapter, request, *args, **kwargs)

        requests.adapters.HTTPAdapter.send = _paced_send
        try:
            raw = sherlock(username=username, site_data=sites, query_notify=SilentNotify(), timeout=6)
        finally:
            requests.adapters.HTTPAdapter.send = original_send
        hits, issues, answered = [], [], []
        for name, info in raw.items():
            status = info.get("status")
            qstatus = getattr(status, "status", None)
            code = info.get("http_status") or 0
            url = info.get("url_user") or ""
            if qstatus == QueryStatus.CLAIMED:
                answered.extend([name, url])
                hits.append({"site": name, "category": "social", "source": "Python: Sherlock upstream",
                             "profileUrl": url, "statusCode": int(code or 200),
                             "evidence": "Sherlock upstream reported a claimed username"})
            elif qstatus == QueryStatus.AVAILABLE:
                answered.extend([name, url])
            elif qstatus == QueryStatus.WAF:
                issues.append({"site": name, "profileUrl": url, "code": 403,
                               "detail": "Blocked by WAF during Sherlock probe"})
            elif qstatus == QueryStatus.UNKNOWN:
                numeric_code = int(code) if str(code).isdigit() else 0
                if numeric_code in (404, 410):
                    answered.extend([name, url])
                else:
                    issues.append({"site": name, "profileUrl": url, "code": numeric_code,
                                   "detail": "Upstream Sherlock could not confirm this site"})
        return json.dumps(_json_result(len(sites), hits, issues, answered=answered))
    except Exception as exc:
        return json.dumps(_json_result(error="Sherlock upstream failed: " + str(exc)))


def _blackbird_config(is_email, target, max_sites, skip_hosts=None):
    import config
    from rich.console import Console

    data_dir = os.path.join(BLACKBIRD_DIR, "data")
    config.USERNAME_LIST_PATH = os.path.join(data_dir, "wmn-data.json")
    config.EMAIL_LIST_PATH = os.path.join(data_dir, "email-data.json")
    config.USERNAME_METADATA_LIST_PATH = os.path.join(data_dir, "wmn-metadata.json")
    config.USERNAME_LIST_URL = "https://raw.githubusercontent.com/WebBreacher/WhatsMyName/main/wmn-data.json"
    config.USERNAME_LIST_FILENAME = "wmn-data.json"
    config.USERNAME_METADATA_LIST_FILENAME = "wmn-metadata.json"
    config.EMAIL_LIST_FILENAME = "email-data.json"
    config.EMAIL_LIST_PATH = _prepare_email_dataset() if is_email else os.path.join(data_dir, "email-data.json")
    config.LOG_PATH = os.path.join(tempfile.gettempdir(), "blackbird.log")
    config.console = Console(file=io.StringIO(), force_terminal=False, no_color=True)
    config.max_concurrent_requests = 16
    config.timeout = 7
    config.proxy = None
    config.verbose = False
    config.filter = None
    config.no_nsfw = False
    config.dump = False
    config.ai = False
    config.aiModel = None
    config.currentUser = target if not is_email else None
    config.currentEmail = target if is_email else None
    config.userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    config.instagram_session_id = None
    config.api_url = None
    config.dateRaw = "mobile"
    config.datePretty = "Mobile app"
    config.saveDirectory = tempfile.gettempdir()
    config.metadata_params = {"sites": {}}
    config._mobile_dataset_path = None
    config._mobile_email_dataset_path = config.EMAIL_LIST_PATH if is_email and config.EMAIL_LIST_PATH != os.path.join(data_dir, "email-data.json") else None

    if not is_email:
        with open(config.USERNAME_LIST_PATH, "r", encoding="utf-8") as f:
            dataset = json.load(f)
        live_sites = [
            s for s in dataset.get("sites", [])
            if not _is_dead_site(s.get("name", ""), s.get("uri_check", ""))
        ]
        if max_sites and int(max_sites) > 0:
            live_sites = live_sites[:int(max_sites)]
        skip_keys = _normalise_skip_hosts(skip_hosts)
        if skip_keys:
            live_sites = [
                s for s in live_sites
                if _site_key(s.get("uri_check") or s.get("url") or "") not in skip_keys
            ]
        dataset["sites"] = live_sites
        fd, data_path = tempfile.mkstemp(prefix="wmn-mobile-", suffix=".json")
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(dataset, f)
        config.USERNAME_LIST_PATH = data_path
        config._mobile_dataset_path = data_path
    return config


def _clean_profile_url(site_name, raw_url):
    name_lower = str(site_name).lower()
    url_lower = str(raw_url).lower()
    if "twitter" in name_lower or name_lower == "x" or "twitter.com" in url_lower or "x.com" in url_lower:
        if any(k in url_lower for k in ["email_available", "/i/users/", "api.twitter.com", "api.x.com", ".json"]):
            return "https://x.com/"
        cleaned = str(raw_url).replace("{account}", "").rstrip('/')
        if cleaned in ("https://twitter.com", "https://x.com", "https://twitter.com/i", "https://x.com/i") or "/i/users" in cleaned:
            return "https://x.com/"
        return str(raw_url).replace("twitter.com", "x.com")
    if "spotify" in name_lower or "spotify.com" in url_lower:
        return "https://open.spotify.com/"
    if "firefox" in name_lower or "firefox.com" in url_lower:
        return "https://accounts.firefox.com/"
    if "chess.com" in name_lower or "chess.com" in url_lower:
        return "https://www.chess.com/"
    if "github" in name_lower or "github.com" in url_lower:
        return "https://github.com/"
    if "duolingo" in name_lower or "duolingo.com" in url_lower:
        return "https://www.duolingo.com/"
    if "gravatar" in name_lower or "gravatar.com" in url_lower:
        return "https://gravatar.com/"
    if "wordpress" in name_lower or "wordpress.com" in url_lower:
        return "https://wordpress.com/"
    if "keybase" in name_lower or "keybase.io" in url_lower:
        return "https://keybase.io/"
    if "mastodon" in name_lower or "mastodon" in url_lower:
        return "https://mastodon.social/"
    if "replit" in name_lower or "replit.com" in url_lower:
        return "https://replit.com/"
    if "gitlab" in name_lower or "gitlab.com" in url_lower:
        return "https://gitlab.com/"
    if "figma" in name_lower or "figma.com" in url_lower:
        return "https://www.figma.com/"
    if "docker" in name_lower or "docker.com" in url_lower:
        return "https://hub.docker.com/"
    if "substack" in name_lower or "substack.com" in url_lower:
        return "https://substack.com/"
    if "letterboxd" in name_lower or "letterboxd.com" in url_lower:
        return "https://letterboxd.com/"
    if "imgur" in name_lower or "imgur.com" in url_lower:
        return "https://imgur.com/"
    if "tumblr" in name_lower or "tumblr.com" in url_lower:
        return "https://www.tumblr.com/"
    if "atlassian" in name_lower or "atlassian.com" in url_lower:
        return "https://id.atlassian.com/"

    if any(k in url_lower for k in ["spclient", "/api/", "/v1/", "/v2/", "check_email", "validate="]):
        from urllib.parse import urlparse
        parsed = urlparse(raw_url)
        if parsed.netloc:
            host = parsed.netloc
            if host.startswith("spclient.wg."):
                host = "open.spotify.com"
            elif host.startswith("api."):
                host = host[4:]
            scheme = parsed.scheme or "https"
            return f"{scheme}://{host}/"
    return raw_url


def run_blackbird_python(target, is_email=False, max_sites=0, skip_hosts=None):
    target = str(target).strip()
    if not target:
        return json.dumps(_json_result(error="Enter an email address or username"))
    try:
        _clear_cli_modules()
        sys.path.insert(0, BLACKBIRD_DIR)
        config = _blackbird_config(bool(is_email), target, max_sites, skip_hosts)
        from modules.core.email import verifyEmail
        from modules.core.username import verifyUsername
        import modules.core.email as blackbird_email
        import modules.core.username as blackbird_username
        from modules.utils import http_client as blackbird_http
        global _ORIGINAL_BLACKBIRD_REQUEST, _BLACKBIRD_PACER
        _ORIGINAL_BLACKBIRD_REQUEST = blackbird_http.do_async_request
        blackbird_email.do_async_request = _paced_blackbird_request
        blackbird_username.do_async_request = _paced_blackbird_request
        _BLACKBIRD_PACER = _AsyncHostPacer(0.25)
        try:
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                found = verifyEmail(target, config) if is_email else verifyUsername(target, config)
        finally:
            _BLACKBIRD_PACER = None
        hits = []
        for item in found or []:
            url = str(item.get("url") or "")
            site_name = item.get("name", "Unknown")
            hits.append({"site": site_name,
                         "category": item.get("category", "general"),
                         "source": "Python: Blackbird upstream",
                         "profileUrl": _clean_profile_url(site_name, url),
                         "statusCode": int(item.get("status_code") or 200),
                         "evidence": "Blackbird upstream reported a match"})
        sites_checked = len(json.load(open(config.EMAIL_LIST_PATH if is_email else config.USERNAME_LIST_PATH, encoding="utf-8")).get("sites", []))
        output = json.dumps(_json_result(sites_checked, hits))
        if config._mobile_dataset_path:
            try:
                os.remove(config._mobile_dataset_path)
            except OSError:
                pass
        if config._mobile_email_dataset_path:
            try:
                os.remove(config._mobile_email_dataset_path)
            except OSError:
                pass
        return output
    except Exception as exc:
        return json.dumps(_json_result(error="Blackbird upstream failed: " + str(exc)))


def run_holehe_email(target, max_concurrent=8, skip_hosts=None):
    """Run Holehe's site checks without its CLI, update checks, or recovery-data output."""
    target = str(target).strip()
    if not target or "@" not in target:
        return json.dumps(_json_result(error="Enter a valid email address"))
    try:
        if VENDOR not in sys.path:
            sys.path.insert(0, VENDOR)
        import httpx
        import trio
        from holehe.core import get_functions, import_submodules, launch_module

        modules = import_submodules("holehe.modules")
        websites = get_functions(modules)
        skip_keys = _normalise_skip_hosts(skip_hosts)
        if skip_keys:
            # The native scan already probes these sites with a control check.
            websites = [w for w in websites if _site_key(_holehe_domain(w)) not in skip_keys]
        findings = []
        issues = []
        pacer = None
        limiter = trio.Semaphore(max(1, min(int(max_concurrent), 12)))

        class _HoleheHostPacer:
            """One request at a time per host, spaced out, honouring Retry-After cool-downs."""

            def __init__(self, gap_seconds=0.3, max_cooldown_seconds=5.0):
                self._gap = gap_seconds
                self.max_cooldown_seconds = max_cooldown_seconds
                self._locks = {}
                self._last = {}
                self._cool_until = {}

            def remaining_cooldown(self, url_or_host):
                key = _site_key(url_or_host)
                return max(0.0, self._cool_until.get(key, 0.0) - trio.current_time())

            async def run(self, url, send):
                key = _site_key(url)
                lock = self._locks.get(key)
                if lock is None:
                    lock = trio.Lock()
                    self._locks[key] = lock
                async with lock:
                    while True:
                        now = trio.current_time()
                        cool = self._cool_until.get(key, 0.0) - now
                        if cool > self.max_cooldown_seconds:
                            raise _HostCoolingDown(key, cool)
                        gap_wait = (self._last.get(key, 0.0) + self._gap) - now
                        wait = max(cool, gap_wait)
                        if wait <= 0:
                            break
                        await trio.sleep(wait)
                    self._last[key] = trio.current_time()
                    response = await send()
                    self._note_response(key, response)
                    return response

            def _note_response(self, key, response):
                if getattr(response, "status_code", 0) not in (429, 503):
                    return
                wait = 0.0
                headers = getattr(response, "headers", None)
                if headers is not None:
                    try:
                        wait = float(str(headers.get("retry-after", "")).strip())
                    except (TypeError, ValueError):
                        wait = 0.0
                if wait <= 0:
                    wait = 2.0
                wait = min(max(wait, 0.5), 60.0)
                self._cool_until[key] = max(self._cool_until.get(key, 0.0), trio.current_time() + wait)

        class _GatedHoleheClient:
            def __init__(self, client, host_pacer):
                self._client = client
                self._pacer = host_pacer

            async def get(self, url, **kwargs):
                return await self._pacer.run(url, lambda: self._client.get(url, **kwargs))

            async def head(self, url, **kwargs):
                return await self._pacer.run(url, lambda: self._client.head(url, **kwargs))

            async def post(self, url, **kwargs):
                return await self._pacer.run(url, lambda: self._client.post(url, **kwargs))

            def __getattr__(self, name):
                return getattr(self._client, name)

        async def check_one(website, client):
            async with limiter:
                domain = _holehe_domain(website)
                if domain and pacer.remaining_cooldown(domain) > pacer.max_cooldown_seconds:
                    issues.append({"site": getattr(website, "__name__", "Unknown"), "code": 429,
                                   "detail": "Holehe skipped this site: cooling down after a rate limit"})
                    return
                try:
                    await launch_module(website, target, client, findings)
                except _HostCoolingDown as exc:
                    issues.append({"site": getattr(website, "__name__", "Unknown"), "code": 429,
                                   "detail": "Holehe stopped this site: cooling down for %.0f s" % exc.wait_seconds})

        async def run_checks():
            nonlocal pacer
            pacer = _HoleheHostPacer(gap_seconds=0.3, max_cooldown_seconds=5.0)
            async with httpx.AsyncClient(timeout=12, follow_redirects=True) as client:
                gated_client = _GatedHoleheClient(client, pacer)
                async with trio.open_nursery() as nursery:
                    for website in websites:
                        nursery.start_soon(check_one, website, gated_client)

        trio.run(run_checks)
        hits = []
        for item in findings:
            if not isinstance(item, dict) or not item.get("exists"):
                if isinstance(item, dict) and (item.get("rateLimit") or item.get("error")):
                    name = str(item.get("name") or "Unknown")
                    issues.append({"site": name, "code": 429 if item.get("rateLimit") else 0})
                continue
            name = str(item.get("name") or item.get("domain") or "Unknown")
            domain = str(item.get("domain") or "")

            extras = []
            recovery_email = item.get("emailrecovery")
            if recovery_email and str(recovery_email).strip() not in ("None", "null", ""):
                extras.append(f"Recovery email: {recovery_email}")
            phone_num = item.get("phoneNumber")
            if phone_num and str(phone_num).strip() not in ("None", "null", ""):
                extras.append(f"Recovery phone: {phone_num}")
            others = item.get("others")
            if isinstance(others, dict):
                for k, v in others.items():
                    if v:
                        extras.append(f"{k}: {v}")
            elif others and str(others).strip() not in ("None", "null", ""):
                extras.append(str(others))

            evidence_text = "Holehe module reported exists=true"
            if extras:
                evidence_text += " • " + " | ".join(extras)

            hits.append({
                "site": name,
                "domain": domain,
                "profileUrl": "https://" + domain if domain else "",
                "statusCode": 200,
                "evidence": evidence_text,
            })
        return json.dumps({"sitesChecked": len(websites), "hits": hits, "discarded": [], "issues": issues})
    except Exception as exc:
        return json.dumps(_json_result(error="Holehe email scan failed: " + str(exc)))


def run_tookie_python(username, max_sites=150, skip_hosts=None):
    username = str(username).strip().lstrip("@")
    if not username:
        return json.dumps(_json_result(error="Enter a username"))
    try:
        _clear_cli_modules()
        sys.path.insert(0, TOOKIE_DIR)
        from modules.modules import load_sites, load_user_agents, scan_site
        sites = [
            e for e in load_sites()
            if _site_key(e.get("site", "")) not in HTML_UNRELIABLE_USERNAME_SITES
            and not _is_dead_site("", e.get("site", ""))
        ]
        if max_sites and int(max_sites) > 0:
            sites = sites[:int(max_sites)]
        skip_keys = _normalise_skip_hosts(skip_hosts)
        if skip_keys:
            sites = [e for e in sites if _site_key(e.get("site", "")) not in skip_keys]
        agents = load_user_agents(os.path.join(TOOKIE_DIR, "sites", "headers.txt"))
        hits, issues, answered = [], [], []
        pacer = _HostPacer(0.3)

        def paced_scan_site(entry):
            key, lock = pacer.lock_for(str(entry.get("site") or ""))
            with lock:
                pacer.wait_locked(key)
                return scan_site(entry, username, False, False, agents, True)

        with contextlib.redirect_stdout(io.StringIO()):
            with ThreadPoolExecutor(max_workers=12) as pool:
                filtered_sites = [
                    e for e in sites
                    if not (("flightradar24.com" in e.get("site", "") or "strava.com" in e.get("site", "")) and "." in username)
                ]
                futures = {pool.submit(paced_scan_site, entry): entry for entry in filtered_sites}
                for future in as_completed(futures):
                    entry = futures[future]
                    try:
                        result = future.result()
                    except Exception as exc:
                        issues.append({"site": entry.get("site", "Unknown"), "profileUrl": "", "code": 0, "detail": str(exc)})
                        continue
                    if result and result.get("found"):
                        url = result.get("url") or ""
                        answered.extend([entry.get("site", "Unknown"), url])
                        hits.append({"site": entry.get("site", "Unknown"), "category": "social",
                                     "source": "Python: Tookie-OSINT upstream", "profileUrl": url,
                                     "statusCode": int(result.get("status") or 200),
                                     "evidence": "Tookie upstream scan_site confirmed the profile"})
                    elif result and result.get("status"):
                        answered.extend([entry.get("site", "Unknown"), result.get("url") or ""])
                    elif result and not result.get("status"):
                        issues.append({"site": entry.get("site", "Unknown"),
                                       "profileUrl": result.get("url", ""), "code": 0,
                                       "detail": "Tookie upstream could not reach this site"})
        return json.dumps(_json_result(len(sites), hits, issues, answered=answered))
    except Exception as exc:
        return json.dumps(_json_result(error="Tookie upstream failed: " + str(exc)))


def run_all_python(username, max_sites=150, skip_hosts=None):
    username = str(username).strip().lstrip("@")
    limit = int(max_sites or 0)
    per_tool = max(1, limit // 3) if limit > 0 else 0
    results = [run_sherlock_python(username, per_tool, skip_hosts),
               run_tookie_python(username, per_tool, skip_hosts),
               run_blackbird_python(username, False, per_tool, skip_hosts)]
    return json.dumps([json.loads(result) for result in results])
