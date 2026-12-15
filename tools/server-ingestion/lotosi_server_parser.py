#!/usr/bin/env python3
"""Server-side LOTOSI provider parser and exact 2-of-3 reconciliation.

Reads only immutable raw captures from the LOTOSI RAW Evidence Lake archive.
It writes content-addressed V4 source-evidence records and a reconciliation
report, but never writes Canonical SQLite or starts AI training.
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import re
import struct
import sys
import zipfile
from collections import defaultdict
from dataclasses import dataclass, asdict
from datetime import date, datetime, time, timezone
from pathlib import Path, PurePosixPath
from typing import Any
from urllib.parse import urljoin, urlsplit
from zoneinfo import ZoneInfo

from bs4 import BeautifulSoup, Tag

import lotosi_raw_lake as raw

ACTIVE_SOURCES = {"XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN"}
PRODUCTS = {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35", "MAX_3D", "MAX_3D_PRO"}
STREAMS = {
    "POWER_6_55::EVENING": ("POWER_6_55", {"EVENING"}),
    "MAX_3D_PRO::EVENING": ("MAX_3D_PRO", {"EVENING"}),
    "MEGA_6_45::EVENING": ("MEGA_6_45", {"EVENING"}),
    "MAX_3D::EVENING": ("MAX_3D", {"EVENING"}),
    "LOTTO_5_35::ALL_SESSIONS": ("LOTTO_5_35", {"DAY_13", "NIGHT_21"}),
}
SOURCE_HOSTS = {
    "XSKT_COM_VN": {"xskt.com.vn"},
    "MINH_CHINH": {"minhchinh.com"},
    "MINH_NGOC_NET_VN": {"xosominhngoc.net.vn"},
}
MN_CLASSES = {
    "MEGA_6_45": "vkt-mega",
    "POWER_6_55": "vkt-power",
    "LOTTO_5_35": "vkt-lotto",
    "MAX_3D": "vkt-max3d",
    "MAX_3D_PRO": "vkt-max3dpro",
}
TZ = ZoneInfo("Asia/Ho_Chi_Minh")
PARSER_VERSION = "approved-html-dom-v2"
MAGIC_EVIDENCE = 0x4C4F5445
EVIDENCE_FORMAT_VERSION = 4
MINIMUM_DRAWS_PER_STREAM = 161
DRAW_ID_RE = re.compile(r"#\s*([0-9]+)")
DATE_RE = re.compile(r"(?<!\d)(\d{1,2})[/-](\d{1,2})[/-](\d{4})(?!\d)")
TWO_DIGIT_RE = re.compile(r"(?<!\d)\d{1,2}(?!\d)")
THREE_DIGIT_RE = re.compile(r"(?<!\d)\d{3}(?!\d)")


class ParseError(RuntimeError):
    pass


@dataclass(frozen=True)
class ParsedDraw:
    source: str
    product_id: str
    draw_id: str
    draw_date: str
    draw_slot: str
    result: dict[str, Any]
    normalized_result: str
    draw_at_utc: str
    retrieved_at_utc: str
    raw_sha256: str
    raw_bytes: int
    requested_url: str
    final_url: str
    http_status: int
    response_headers: dict[str, str]
    capture_id: str
    evidence_record_id: str

    @property
    def key(self) -> tuple[str, str, str, str]:
        return self.product_id, self.draw_id, self.draw_date, self.draw_slot


@dataclass(frozen=True)
class DrawAudit:
    product_id: str
    draw_id: str
    draw_date: str
    draw_slot: str
    status: str
    agreeing_sources: tuple[str, ...]
    dissenting_sources: tuple[str, ...]
    unusable_sources: tuple[str, ...]
    observed_sources: tuple[str, ...]
    result: dict[str, Any] | None
    evidence_record_ids_by_source: dict[str, tuple[str, ...]]
    detail: str


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def compact(node: Tag | None) -> str:
    return " ".join(node.get_text(" ", strip=True).split()) if node else ""


def normalize_draw_id(value: str) -> str:
    if not re.fullmatch(r"[0-9]{1,12}", value or "") or int(value) <= 0:
        raise ParseError(f"Provider Draw ID is not a positive natural number: {value!r}")
    return str(int(value)).zfill(5)


def product_from_text(value: str) -> str | None:
    text = (value or "").lower().replace("max3d", "max 3d")
    if "max 3d pro" in text:
        return "MAX_3D_PRO"
    if "max 3d" in text:
        return "MAX_3D"
    if "mega 6/45" in text:
        return "MEGA_6_45"
    if "power 6/55" in text:
        return "POWER_6_55"
    if "lotto 5/35" in text:
        return "LOTTO_5_35"
    return None


def draw_id(text: str) -> str:
    match = DRAW_ID_RE.search(text or "")
    if not match:
        raise ParseError("Provider Draw ID is missing.")
    return normalize_draw_id(match.group(1))


def draw_date(text: str) -> str:
    match = DATE_RE.search(text or "")
    if not match:
        raise ParseError(f"Provider draw date is missing or ambiguous: {(text or '')[:180]!r}")
    day, month, year = (int(x) for x in match.groups())
    try:
        return date(year, month, day).isoformat()
    except ValueError as exc:
        raise ParseError("Provider draw date is invalid.") from exc


def lotto_slot(text: str) -> str:
    match = re.search(r"(?i)(?:lúc\s*)?(13|21)\s*(?::00|h|giờ)", text or "")
    if not match:
        raise ParseError("Lotto source does not label a 13:00 or 21:00 draw slot.")
    return "DAY_13" if int(match.group(1)) == 13 else "NIGHT_21"


def slot_anchor_utc(draw_date_value: str, slot: str) -> datetime:
    local_time = time(13, 0) if slot == "DAY_13" else time(21, 0) if slot == "NIGHT_21" else time(18, 0)
    return datetime.combine(date.fromisoformat(draw_date_value), local_time, TZ).astimezone(timezone.utc)


def approved_url(source: str, url: str) -> None:
    parsed = urlsplit(url)
    host = (parsed.hostname or "").lower()
    allowed = SOURCE_HOSTS[source]
    if (parsed.scheme.lower() != "https" or not host or
            not any(host == item or host.endswith("." + item) for item in allowed) or
            parsed.username or parsed.password or parsed.port not in (None, 443) or parsed.fragment):
        raise ParseError(f"Source URL is outside the approved HTTPS host: {url}")


def xskt_issue_date(element: Tag, source_url: str) -> str | None:
    link = element.select_one(".kmt a[href]")
    if not link:
        return None
    target = urljoin(source_url, link.get("href", ""))
    approved_url("XSKT_COM_VN", target)
    match = re.search(r"(?:^|/)ngay-(\d{1,2})-(\d{1,2})-(\d{4})$", urlsplit(target).path)
    if not match:
        return None
    day, month, year = (int(x) for x in match.groups())
    try:
        return date(year, month, day).isoformat()
    except ValueError:
        return None


def canonical_number(raw_value: str, maximum: int) -> str:
    if not re.fullmatch(r"\d{1,3}", raw_value or ""):
        raise ParseError(f"Number token is malformed: {raw_value!r}")
    value = int(raw_value)
    if not 1 <= value <= maximum:
        raise ParseError(f"Number token outside range 1..{maximum}: {raw_value!r}")
    return str(value)


def number_result(product: str, raw_main: list[str], raw_special: str | None) -> dict[str, Any]:
    expected = {
        "MEGA_6_45": (6, 45, None),
        "POWER_6_55": (6, 55, 55),
        "LOTTO_5_35": (5, 35, 12),
    }
    if product not in expected:
        raise ParseError(f"Not a number-draw product: {product}")
    count, maximum, special_max = expected[product]
    if len(raw_main) != count:
        raise ParseError(f"{product} requires exactly {count} main numbers; got {len(raw_main)}.")
    main = sorted((canonical_number(x, maximum) for x in raw_main), key=int)
    if len(set(main)) != count:
        raise ParseError(f"{product} has duplicate main numbers.")
    special = canonical_number(raw_special, special_max) if raw_special is not None and special_max is not None else None
    if (special_max is None) != (special is None):
        raise ParseError(f"{product} special-number presence is invalid.")
    if product == "POWER_6_55" and special in main:
        raise ParseError("Power 6/55 special number must differ from all six main numbers.")
    return {"mainNumbers": main, "specialNumber": special}


def three_digit_result(product: str, groups: dict[str, list[str]]) -> dict[str, Any]:
    expected = {"SPECIAL": 2, "FIRST": 4, "SECOND": 6, "THIRD": 8}
    if set(groups) != set(expected):
        raise ParseError(f"{product} requires exactly four 3D groups; got {sorted(groups)}")
    normalized: dict[str, list[str]] = {}
    for name, count in expected.items():
        values = groups[name]
        if len(values) != count or any(not re.fullmatch(r"\d{3}", value) for value in values):
            raise ParseError(f"{product} {name} requires exactly {count} three-digit strings.")
        normalized[name] = sorted(values)
    return {"prizeGroups": normalized}
