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

def normalized_result(product: str, result: dict[str, Any]) -> str:
    if product in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}:
        value = ",".join(result["mainNumbers"])
        if result.get("specialNumber") is not None:
            value += "|S:" + result["specialNumber"]
        return value
    return "|".join(
        name + ":" + ",".join(result["prizeGroups"][name])
        for name in sorted(result["prizeGroups"])
    )


def parse_3d_rows(table: Tag, source: str, product: str) -> dict[str, list[str]]:
    groups: dict[str, list[str]] = {}
    for row in table.select("tr"):
        cells = row.find_all("td", recursive=False)
        if len(cells) < 2:
            continue
        label = compact(cells[0]).lower()
        if cells[0].has_attr("colspan") or "trùng" in label or "max 3d+" in label or label.startswith("g. phụ đb") or "đb phụ" in label or "phụ đb" in label:
            continue
        if source == "XSKT_COM_VN":
            if product == "MAX_3D":
                markers = (("giải nhất", "SPECIAL"), ("giải nhì", "FIRST"), ("giải ba", "SECOND"), ("giải tư", "THIRD"))
            else:
                markers = (("giải đb", "SPECIAL"), ("đb", "SPECIAL"), ("giải nhất", "FIRST"), ("giải nhì", "SECOND"), ("giải ba", "THIRD"))
        else:
            markers = (("đặc biệt", "SPECIAL"), ("giải nhất", "FIRST"), ("giải nhì", "SECOND"), ("giải ba", "THIRD"))
        group = next((name for marker, name in markers if marker in label or label == marker), None)
        if not group:
            continue
        values = THREE_DIGIT_RE.findall(compact(cells[1]))
        if values:
            if group in groups:
                raise ParseError(f"{source} {product} has a duplicate 3D prize group {group}.")
            groups[group] = values
    return groups


def append_card_rejection(
    rejections: list[dict[str, Any]] | None,
    source: str,
    product: str,
    identity_text: str,
    error: ParseError,
) -> None:
    if rejections is None:
        return
    match = DRAW_ID_RE.search(identity_text or "")
    rejected_id = None
    if match:
        try:
            rejected_id = normalize_draw_id(match.group(1))
        except ParseError:
            pass
    rejections.append({
        "source": source,
        "product": product,
        "drawId": rejected_id,
        "providerLabel": (identity_text or "")[:300],
        "reason": str(error),
        "canonicalAdmission": False,
    })


def parse_xskt_page(
    raw_html: bytes, source_url: str, product_scope: str,
    rejections: list[dict[str, Any]] | None = None,
) -> list[dict[str, Any]]:
    soup = BeautifulSoup(raw_html, "html.parser")
    heading = compact(soup.select_one("#center-content > .box-kq-toanquoc > h1"))
    page_product = product_from_text(heading)
    if page_product and page_product != product_scope:
        raise ParseError(f"XSKT page heading identifies {page_product}, not {product_scope}.")
    records: list[dict[str, Any]] = []

    def append_record(identity_text: str, context: str, table: Tag, date_element: Tag, product: str, slot: str):
        did = draw_id(identity_text)
        day = xskt_issue_date(date_element, source_url) or draw_date(context)
        if product == "LOTTO_5_35":
            cells = table.select("td.megaresult")
            values = TWO_DIGIT_RE.findall(compact(cells[0])) if cells else []
            if len(values) != 6:
                raise ParseError("XSKT Lotto requires five main numbers and one bonus.")
            result = number_result(product, values[:5], values[-1])
        elif product in {"MEGA_6_45", "POWER_6_55"}:
            cells = table.select("td.megaresult")
            main_cell = next((cell for cell in cells if not (cell.parent and "jp2" in (cell.parent.get("class") or []))), None)
            if main_cell is None:
                raise ParseError(f"XSKT {product} main-number cell is missing.")
            main = TWO_DIGIT_RE.findall(compact(main_cell))
            if product == "MEGA_6_45":
                result = number_result(product, main, None)
            else:
                special_cell = table.select_one("tr.jp2 td.megaresult")
                specials = TWO_DIGIT_RE.findall(compact(special_cell))
                if len(specials) != 1:
                    raise ParseError("XSKT Power requires exactly one separate special number.")
                result = number_result(product, main, specials[0])
        else:
            result = three_digit_result(product, parse_3d_rows(table, "XSKT_COM_VN", product))
        records.append({"product_id": product, "draw_id": did, "draw_date": day, "draw_slot": slot, "result": result})

    if product_scope == "LOTTO_5_35":
        for table in soup.select("table.result"):
            meta = compact(table.select_one(".kmt"))
            container = table.find_parent("div", class_="box-ketqua")
            context = compact(container) if container else compact(table)
            card_product = page_product or product_from_text(context)
            if card_product != product_scope:
                continue
            try:
                slot = lotto_slot(meta + " " + context)
                append_record(meta, context, table, table, product_scope, slot)
            except ParseError as exc:
                append_card_rejection(rejections, "XSKT_COM_VN", product_scope, meta, exc)
    else:
        for container in soup.select("div.box-ketqua"):
            context = compact(container)
            card_product = page_product or product_from_text(context)
            if card_product != product_scope:
                continue
            table = container.select_one("table.max3d") if product_scope in {"MAX_3D", "MAX_3D_PRO"} else container.select_one("table.result")
            if table is None:
                append_card_rejection(rejections, "XSKT_COM_VN", product_scope, compact(container.select_one(".kmt")), ParseError("XSKT result table is missing."))
                continue
            meta = compact(table.select_one(".kmt"))
            try:
                append_record(meta, context, table, container, product_scope, "EVENING")
            except ParseError as exc:
                append_card_rejection(rejections, "XSKT_COM_VN", product_scope, meta, exc)
    return records


def parse_minh_chinh_page(
    raw_html: bytes, product_scope: str | None = None,
    rejections: list[dict[str, Any]] | None = None,
) -> list[dict[str, Any]]:
    soup = BeautifulSoup(raw_html, "html.parser")
    records: list[dict[str, Any]] = []
    for content in soup.select("div.content_vl"):
        parent = content.parent
        title = compact(parent.select_one(".title")) if parent else ""
        product = product_from_text(title)
        if product not in PRODUCTS or (product_scope and product != product_scope):
            continue
        meta = compact(content.select_one(".ngay"))
        try:
            did, day = draw_id(meta), draw_date(meta)
            slot = lotto_slot(meta) if product == "LOTTO_5_35" else "EVENING"
            box = content.select_one(".box_ketqua")
            if product in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"} and box is None:
                raise ParseError(f"Minh Chính {product} result-ball container is missing.")
            if product == "MEGA_6_45":
                main = [n.get_text(strip=True) for n in box.select("span.ball_mega")]
                result = number_result(product, main, None)
            elif product == "POWER_6_55":
                main = [n.get_text(strip=True) for n in box.select("span.ball_power")]
                special = [n.get_text(strip=True) for n in box.select("span.ball_power2")]
                if len(special) != 1:
                    raise ParseError("Minh Chính Power requires one special number.")
                result = number_result(product, main, special[0])
            elif product == "LOTTO_5_35":
                main = [n.get_text(strip=True) for n in box.select("span.ball_lotto")]
                special = [n.get_text(strip=True) for n in box.select("span.ball_lotto_2")]
                if len(special) != 1:
                    raise ParseError("Minh Chính Lotto requires one special number.")
                result = number_result(product, main, special[0])
            else:
                table = content.select_one("table.table_max3d")
                if table is None:
                    raise ParseError(f"Minh Chính {product} 3D result table is missing.")
                result = three_digit_result(product, parse_3d_rows(table, "MINH_CHINH", product))
            records.append({"product_id": product, "draw_id": did, "draw_date": day, "draw_slot": slot, "result": result})
        except ParseError as exc:
            append_card_rejection(rejections, "MINH_CHINH", product, meta, exc)
