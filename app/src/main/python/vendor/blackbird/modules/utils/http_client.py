import requests
import sys
import os
import chardet

sys.path.append(os.path.join(os.path.dirname(__file__), "."))

from log import logError

requests.packages.urllib3.disable_warnings()


def _default_browser_headers(user_agent):
    is_mobile = "Mobile" in (user_agent or "") or "Android" in (user_agent or "")
    return {
        "User-Agent": user_agent,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,application/json;q=0.8,*/*;q=0.7",
        "Accept-Language": "en-GB,en-US;q=0.9,en;q=0.8",
        "Sec-CH-UA": '"Google Chrome";v="131", "Chromium";v="131", "Not_A Brand";v="24"',
        "Sec-CH-UA-Mobile": "?1" if is_mobile else "?0",
        "Sec-CH-UA-Platform": '"Android"' if is_mobile else '"Windows"',
        "Upgrade-Insecure-Requests": "1",
        "Sec-Fetch-Dest": "document",
        "Sec-Fetch-Mode": "navigate",
        "Sec-Fetch-Site": "none",
        "Sec-Fetch-User": "?1",
    }


# Perform a Sync Request and return response details
def do_sync_request(method, url, config, data=None, customHeaders=None, cookies=None):
    headers = _default_browser_headers(config.userAgent)
    if customHeaders:
        headers.update(customHeaders)
    # Only set proxies parameter if actually needed to avoid performance overhead
    request_kwargs = {
        "method": method,
        "url": url,
        "timeout": (3.5, min(float(config.timeout or 7), 7.0)),
        "verify": False,
        "headers": headers,
        "data": data,
        "cookies": cookies,
    }
    
    # Only add proxies parameter if a proxy is actually configured
    if config.proxy:
        request_kwargs["proxies"] = {"http": config.proxy, "https": config.proxy}
    try:
        response = requests.request(**request_kwargs)
        if config.verbose:
            config.console.print(
                f"  🆗 Sync HTTP Request completed [{method} - {response.status_code}] {url}"
            )
        return response
    except Exception as e:
        if config.verbose:
            config.console.print(f"  ❌ Error in Sync HTTP Request [{method}] {url}")
        logError(e, f"Error in Sync HTTP Request [{method}] {url}", config)
        return None


# Perform an Async Request and return response details
async def do_async_request(method, url, session, config, data=None, customHeaders=None):
    headers = _default_browser_headers(config.userAgent)
    if customHeaders:
        headers.update(customHeaders)
    proxy = config.proxy if config.proxy else None
    try:
        response = await session.request(
            method,
            url,
            proxy=proxy,
            timeout=config.timeout,
            allow_redirects=True,
            ssl=False,
            data=data,
            headers=headers,
            max_redirects=6,
        )

        json = None
        try:
            content = await response.text()
        except:
            binaryContent = await response.read()
            encode = chardet.detect(binaryContent)["encoding"]
            content = binaryContent.decode(encode)

        if "Content-Type" in response.headers:
            if "application/json" in response.headers["Content-Type"]:
                json = await response.json()

        responseData = {
            "url": url,
            "status_code": response.status,
            "headers": response.headers,
            "content": content,
            "json": json,
        }

        if config.verbose:
            config.console.print(
                f"  🆗 Async HTTP Request completed [{method} - {response.status}] {url}"
            )
        return responseData
    except Exception as e:
        if config.verbose:
            config.console.print(f"  ❌ Error in Async HTTP Request [{method}] {url}")
        logError(e, f"Error in Async HTTP Request [{method}] {url}", config)
        return None
