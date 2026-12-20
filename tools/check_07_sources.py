#!/usr/bin/env python3
"""Выборочная сетевая диагностика первых восьми адресов 07.m3u.

Проверяет только HTTP-ответ из среды CI; это не тест декодирования и не
предсказывает доступность канала в сети зрителя. Адреса и токены не выводятся.
"""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen


def probe(url: str) -> str:
    try:
        request = Request(url, headers={"User-Agent": "VLC/3.0 DF-IPTV"})
        with urlopen(request, timeout=8) as response:
            response.read(128)
            return str(response.status)
    except HTTPError as error:
        return str(error.code)
    except Exception:
        return "нет ответа"


lines = Path("07.m3u").read_text(encoding="utf-8").splitlines()
urls = [line.strip() for line in lines if line.strip().startswith(("http://", "https://"))][:8]
with ThreadPoolExecutor(max_workers=8) as pool:
    statuses = list(pool.map(probe, urls))
accepted = sum(status.isdigit() and 200 <= int(status) < 300 for status in statuses)
message = (
    f"Из первых {len(urls)} источников 07.m3u HTTP 2xx ответили {accepted}; "
    f"результаты по порядку: {', '.join(statuses)}. "
    "Это не проверка воспроизведения; доступность зависит от сети и времени."
)
print(message)
print(f"::notice title=Доступность источников 07.m3u::{message}")
