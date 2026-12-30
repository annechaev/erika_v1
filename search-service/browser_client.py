"""Минимальный клиент для получения HTML через уже запущенный CDP-браузер."""

import json
import os
import socket
import time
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


# Короткий таймаут ожидания результатов: Java-клиент ждёт 20 с, поэтому
# Python должен вернуть (полный или частичный) HTML заметно раньше.
SELECTOR_TIMEOUT_MS = 6000
# Первый появившийся из этих селекторов достаточно: #search/#rso — контейнер
# результатов Google, div[data-hveid] — карточка результата, div#search a h3 —
# заголовок первого результата. state="attached" не требует видимости.
RESULT_SELECTORS = "#search, #rso, div[data-hveid], div#search a h3"


def fetch_page(url: str, timeout_ms: int = 20000) -> str:
    with sync_playwright() as p:
        browser = p.chromium.connect_over_cdp(_get_ws_url(os.environ.get("CDP_URL", "http://127.0.0.1:9222")))
        page = browser.new_page()
        try:
            # domcontentloaded вместо load: не ждём все подресурсы, а затем
            # явно дожидаемся контейнера результатов (или таймаута 6 с).
            start = time.perf_counter()
            page.goto(url, timeout=max(timeout_ms, 20000), wait_until="domcontentloaded")
            goto_ms = round((time.perf_counter() - start) * 1000)
            try:
                start = time.perf_counter()
                page.wait_for_selector(RESULT_SELECTORS, state="attached", timeout=SELECTOR_TIMEOUT_MS)
                wait_ms = round((time.perf_counter() - start) * 1000)
                print(f"[browser] goto={goto_ms}ms wait_selector={wait_ms}ms selector={RESULT_SELECTORS}")
            except PlaywrightTimeoutError:
                wait_ms = round((time.perf_counter() - start) * 1000)
                print(f"[browser] goto={goto_ms}ms wait_selector={wait_ms}ms")
                print("[browser] wait_selector timeout, returning partial content")
                # Диагностика: что реально пришло — результаты, капча, consent или пусто.
                try:
                    print(f"[browser] timeout content[:2000]: {page.content()[:2000]}")
                except Exception as exc:  # noqa: BLE001 - диагностика не должна ронять поиск
                    print(f"[browser] timeout content unavailable: {exc}")
                # Небольшая пауза, чтобы поздно отрендеренные результаты успели появиться.
                page.wait_for_timeout(1000)
            return page.content()
        finally:
            page.close()


if __name__ == "__main__":
    print(fetch_page("https://example.com")[:500])
