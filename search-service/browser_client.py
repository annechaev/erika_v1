"""Минимальный клиент для получения HTML через уже запущенный CDP-браузер."""

import json
import os
import socket
import urllib.parse
import urllib.request

from playwright.sync_api import sync_playwright, TimeoutError as PlaywrightTimeoutError


def _get_ws_url(cdp_url: str) -> str:
    """Получить ws:// адрес CDP, минуя проверку Host у Chrome.

    Chrome отклоняет запросы с Host вида `browser:9222` (допустимы только
    IP или localhost), поэтому /json/version запрашиваем по IP-адресу,
    а затем подключаемся напрямую по ws://.
    """
    if cdp_url.startswith("ws://") or cdp_url.startswith("wss://"):
        return cdp_url
    parsed = urllib.parse.urlparse(cdp_url)
    host = parsed.hostname or "127.0.0.1"
    port = parsed.port or 9222
    ip = socket.gethostbyname(host)
    with urllib.request.urlopen(f"http://{ip}:{port}/json/version", timeout=5) as resp:
        ws_url = json.load(resp)["webSocketDebuggerUrl"]
    ws_parsed = urllib.parse.urlparse(ws_url)
    return urllib.parse.urlunparse(ws_parsed._replace(netloc=f"{ip}:{ws_parsed.port or port}"))


def fetch_page(url: str, timeout_ms: int = 10000) -> str:
    with sync_playwright() as p:
        browser = p.chromium.connect_over_cdp(_get_ws_url(os.environ.get("CDP_URL", "http://127.0.0.1:9222")))
        page = browser.new_page()
        try:
            page.goto(url)
            try:
                page.wait_for_load_state("networkidle", timeout=timeout_ms)
            except PlaywrightTimeoutError:
                pass
            return page.content()
        finally:
            page.close()


if __name__ == "__main__":
    print(fetch_page("https://example.com")[:500])
