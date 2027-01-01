#!/usr/bin/env python3
"""Server-side LOTOSI provider parser and exact 2-of-4 reconciliation.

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
import unicodedata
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

ACTIVE_SOURCES = {"XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN", "VIETVUDANH_GITHUB"}
# VietVuDanh is a JSONL dataset provider, not an HTML discovery-index page.
DISCOVERY_INDEX_SOURCES = {"XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN"}
PRODUCTS = {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35", "MAX_3D", "MAX_3D_PRO"}
STREAMS = {
    "POWER_6_55": ("POWER_6_55", {"EVENING"}),
    "MAX_3D_PRO": ("MAX_3D_PRO", {"EVENING"}),
    "MEGA_6_45": ("MEGA_6_45", {"EVENING"}),
    "MAX_3D": ("MAX_3D", {"EVENING"}),
    # Both daily sessions remain metadata in the single Lotto product stream.
    "LOTTO_5_35": ("LOTTO_5_35", {"DAY_13", "NIGHT_21"}),
}
SOURCE_HOSTS = {
    "XSKT_COM_VN": {"xskt.com.vn"},
    "MINH_CHINH": {"minhchinh.com"},
    "MINH_NGOC_NET_VN": {"xosominhngoc.net.vn"},
    "VIETVUDANH_GITHUB": {"raw.githubusercontent.com"},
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
TRAINING_WINDOW_DRAWS = 161
RAW_DRAW_WINDOW_SIZE = 200
PARSED_CAPTURE_CACHE_SCHEMA = 1
RECONCILIATION_RECEIPT_SCHEMA = 2
LEGACY_RECONCILIATION_RECEIPT_SCHEMA = 1
VIETVUDANH_PARSED_CACHE_SCHEMA = 1
VIETVUDANH_PARSER_VERSION = "vietvudanh-jsonl-v1"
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
    metadata_status: str = "PENDING"
    metadata_agreeing_sources: tuple[str, ...] = ()
    metadata_unusable_sources: tuple[str, ...] = ()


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


def result_available_at_utc(draw_date_value: str, slot: str) -> datetime:
    """Return the earliest time a draw is eligible for source-quorum evaluation.

    These are result-publication gates, not prediction or draw-day schedules:
    Lotto 5/35 has distinct 13:10/21:10 release times; evening products are
    not due until the 18:30 draw window has ended.
    """
    available_at = {
        "DAY_13": time(13, 10),
        "NIGHT_21": time(21, 10),
        "EVENING": time(18, 30),
    }
    local_time = available_at.get(slot)
    if local_time is None:
        raise ParseError(f"Unknown LOTOSI draw slot for readiness: {slot!r}")
    return datetime.combine(
        date.fromisoformat(draw_date_value), local_time, TZ
    ).astimezone(timezone.utc)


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
        "POWER_6_55": (6, 55, None),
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
        normalized[name] = list(values)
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
                # Power payload contains six main numbers only; ignore Jackpot 2 markup.
                result = number_result(product, main, None)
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
                card_slot = None
                route_slot = None
                try:
                    card_slot = lotto_slot(meta + " " + context)
                except ParseError:
                    pass
                try:
                    route_slot = lotto_slot(source_url)
                except ParseError:
                    pass
                if card_slot and route_slot and card_slot != route_slot:
                    raise ParseError("XSKT Lotto result-card session disagrees with its product/session result URL.")
                slot = card_slot or route_slot
                if slot is None:
                    raise ParseError("XSKT Lotto result card and source URL do not identify a 13:00 or 21:00 slot.")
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
        # Minh Chính's dated page can place several product blocks under one
        # shared <center>. The product label belongs to the immediately
        # preceding sibling title, not the first .title in the shared parent.
        title_node = content.find_previous_sibling("div", class_="title")
        title = compact(title_node)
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
                # Ignore provider Jackpot 2; it is not part of LOTOSI Power payload.
                result = number_result(product, main, None)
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
    return records


def parse_minh_ngoc_page(
    raw_html: bytes, product: str,
    rejections: list[dict[str, Any]] | None = None,
) -> list[dict[str, Any]]:
    soup = BeautifulSoup(raw_html, "html.parser")
    css = MN_CLASSES[product]
    records: list[dict[str, Any]] = []
    for article in soup.select(f"article.vk-niemyet.{css}"):
        text = compact(article)
        try:
            did, day = draw_id(text), draw_date(text)
            slot = lotto_slot(text) if product == "LOTTO_5_35" else "EVENING"
            if product in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}:
                balls = article.select(".vk-so ul li")
                if product == "MEGA_6_45":
                    tokens = [node.get_text(strip=True) for node in balls]
                    result = number_result(product, tokens, None)
                else:
                    main = [node.get_text(strip=True) for node in balls if "db" not in (node.get("class") or [])]
                    special = [node.get_text(strip=True) for node in balls if "db" in (node.get("class") or [])]
                    if len(special) != 1:
                        raise ParseError(f"Minh Ngọc {product} requires one special number.")
                    result = number_result(product, main, special[0])
                    if "số cuối là số đặc biệt" not in text.lower():
                        raise ParseError(f"Minh Ngọc {product} special-number label is missing.")
            else:
                table = article.select_one("table.vk-bo")
                if table is None:
                    raise ParseError(f"Minh Ngọc {product} prize-group table is missing.")
                groups: dict[str, list[str]] = {}
                for row in table.select("tbody tr"):
                    heading = row.select_one("th")
                    value_cell = row.select_one("td")
                    if not heading or not value_cell:
                        continue
                    label = compact(heading).lower()
                    group = next((name for marker, name in (("đặc biệt", "SPECIAL"), ("giải nhất", "FIRST"), ("nhất", "FIRST"), ("giải nhì", "SECOND"), ("nhì", "SECOND"), ("giải ba", "THIRD"), ("ba", "THIRD")) if label == marker or marker in label), None)
                    if not group:
                        continue
                    if group in groups:
                        raise ParseError(f"Minh Ngọc {product} has duplicate prize group {group}.")
                    groups[group] = [span.get("data") or span.get_text(strip=True) for span in value_cell.select("span") if span.get("data") or span.get_text(strip=True)]
                result = three_digit_result(product, groups)
            records.append({"product_id": product, "draw_id": did, "draw_date": day, "draw_slot": slot, "result": result})
        except ParseError as exc:
            append_card_rejection(rejections, "MINH_NGOC_NET_VN", product, text, exc)

    # Parse the visible history result cards in this captured page. The
    # provider-issued ID, date, slot and payload are present in each .vlitem;
    # href attributes are deliberately ignored and never requested.
    existing = {
        (row["product_id"], row["draw_id"], row["draw_date"], row["draw_slot"]):
            normalized_result(row["product_id"], row["result"])
        for row in records
    }
    for item in soup.select("a.vlitem"):
        title = item.get("title") or ""
        if product_from_text(title) != product:
            continue
        meta = compact(item.select_one(".vlky"))
        try:
            did = draw_id(meta)
            time_node = item.select_one(".vlky time")
            if time_node is None or not time_node.get("datetime"):
                raise ParseError("Minh Ngọc history card ISO date is missing.")
            try:
                day = date.fromisoformat(time_node.get("datetime")).isoformat()
            except ValueError as exc:
                raise ParseError("Minh Ngọc history card ISO date is invalid.") from exc
            slot = lotto_slot(compact(time_node)) if product == "LOTTO_5_35" else "EVENING"
            balls = item.select(".vlso .kq")
            values = [node.get_text(strip=True) for node in balls]
            special_values = [
                node.get_text(strip=True)
                for node in balls if "db" in (node.get("class") or [])
            ]
            if product == "MEGA_6_45":
                if special_values:
                    raise ParseError("Minh Ngọc Mega history card must not contain a special number.")
                result = number_result(product, values, None)
            elif product == "POWER_6_55":
                main = [
                    node.get_text(strip=True)
                    for node in balls if "db" not in (node.get("class") or [])
                ]
                # Ignore provider Jackpot 2; canonical Power payload is six numbers.
                result = number_result(product, main, None)
            elif product == "LOTTO_5_35":
                main = [
                    node.get_text(strip=True)
                    for node in balls if "db" not in (node.get("class") or [])
                ]
                if len(special_values) != 1:
                    raise ParseError("Minh Ngọc LOTTO_5_35 history card requires one labelled bonus number.")
                result = number_result(product, main, special_values[0])
            else:
                group_map = {
                    "gdb": "SPECIAL",
                    "gnhat": "FIRST",
                    "gnhi": "SECOND",
                    "gba": "THIRD",
                }
                groups: dict[str, list[str]] = {}
                for group_node in item.select(".vlso .vlg"):
                    classes = set(group_node.get("class") or [])
                    group_name = next(
                        (name for marker, name in group_map.items() if marker in classes),
                        None,
                    )
                    if group_name is None:
                        continue
                    if group_name in groups:
                        raise ParseError(f"Minh Ngọc {product} history card has duplicate group {group_name}.")
                    groups[group_name] = [
                        node.get_text(strip=True) for node in group_node.select(".kq")
                    ]
                result = three_digit_result(product, groups)

            identity = (product, did, day, slot)
            normalized = normalized_result(product, result)
            if identity in existing:
                if existing[identity] != normalized:
                    raise ParseError("Minh Ngọc current card and visible history card disagree for the same identity.")
                continue
            existing[identity] = normalized
            records.append({
                "product_id": product,
                "draw_id": did,
                "draw_date": day,
                "draw_slot": slot,
                "result": result,
            })
        except ParseError as exc:
            append_card_rejection(rejections, "MINH_NGOC_NET_VN", product, meta, exc)
    return records

def parse_capture(
    source: str, product_scope: str, role: str, body: bytes, source_url: str,
    rejections: list[dict[str, Any]] | None = None,
) -> list[dict[str, Any]]:
    if source not in ACTIVE_SOURCES:
        raise ParseError("Capture source is outside the approved active configuration.")
    approved_url(source, source_url)
    if product_scope not in PRODUCTS:
        raise ParseError("Capture product is outside the approved active configuration.")
    if source == "XSKT_COM_VN":
        return parse_xskt_page(body, source_url, product_scope, rejections)
    if source == "MINH_NGOC_NET_VN":
        return parse_minh_ngoc_page(body, product_scope, rejections)
    # Minh Chính direct dated result URLs are product-specific. Lotto pages
    # may contain two result cards for the same product (13h and 21h).
    return parse_minh_chinh_page(body, product_scope, rejections)


def java_write_utf(value: str) -> bytes:
    # All metadata text used here is ordinary UTF-8/ASCII, without NUL or
    # supplementary code points, so its byte layout matches DataOutputStream.writeUTF.
    encoded = value.encode("utf-8")
    if len(encoded) > 65535:
        raise ParseError("Evidence metadata UTF field exceeds Java writeUTF limit.")
    return struct.pack(">H", len(encoded)) + encoded


def java_write_instant(value: datetime) -> bytes:
    utc = value.astimezone(timezone.utc)
    seconds = int(utc.timestamp())
    nanos = utc.microsecond * 1000
    return struct.pack(">qi", seconds, nanos)


def encode_evidence_v4(row: ParsedDraw) -> bytes:
    pieces = [struct.pack(">ii", MAGIC_EVIDENCE, EVIDENCE_FORMAT_VERSION)]
    for value in (
        row.source, row.product_id, row.draw_id,
    ):
        pieces.append(java_write_utf(value))
    pieces.append(java_write_instant(datetime.fromisoformat(row.draw_at_utc.replace("Z", "+00:00"))))
    pieces.append(java_write_utf(row.draw_slot))
    pieces.append(java_write_utf(row.normalized_result))
    pieces.append(java_write_instant(datetime.fromisoformat(row.retrieved_at_utc.replace("Z", "+00:00"))))
    pieces.append(java_write_utf(PARSER_VERSION))
    pieces.append(java_write_utf(row.raw_sha256))
    pieces.append(java_write_utf(row.requested_url))
    pieces.append(java_write_utf(row.final_url))
    pieces.append(struct.pack(">ii", row.http_status, len(row.response_headers)))
    for name, value in sorted(row.response_headers.items()):
        pieces.append(java_write_utf(name))
        pieces.append(java_write_utf(value))
    pieces.append(struct.pack(">i", row.raw_bytes))
    return b"".join(pieces)


def build_observation(capture: dict[str, Any], candidate: dict[str, Any], body: bytes) -> ParsedDraw:
    source = capture["source"]
    product = candidate["product_id"]
    did = candidate["draw_id"]
    day = candidate["draw_date"]
    slot = candidate["draw_slot"]
    if product not in PRODUCTS or source not in ACTIVE_SOURCES:
        raise ParseError("Parsed candidate has an inactive source or unsupported product.")
    allowed_slots = {"DAY_13", "NIGHT_21"} if product == "LOTTO_5_35" else {"EVENING"}
    if slot not in allowed_slots:
        raise ParseError("Parsed candidate has an invalid product/session slot.")
    result = candidate["result"]
    norm = normalized_result(product, result)
    retrieved = datetime.fromisoformat(capture["retrievedAtUtc"].replace("Z", "+00:00"))
    draw_at = slot_anchor_utc(day, slot)
    if retrieved.astimezone(timezone.utc) < draw_at:
        raise ParseError("RAW response retrieval predates its configured draw-slot anchor.")
    body_sha = sha256(body)
    if body_sha != capture["sha256"] or len(body) != capture["bodyBytes"]:
        raise ParseError("RAW capture body SHA-256/size does not match its manifest.")
    content_type = capture.get("responseHeaders", {}).get("content-type", "")
    if "text/html" not in content_type.lower() and "application/xhtml+xml" not in content_type.lower():
        raise ParseError("RAW capture is not an HTML response.")
    row = ParsedDraw(
        source=source, product_id=product, draw_id=did, draw_date=day, draw_slot=slot,
        result=result, normalized_result=norm,
        draw_at_utc=draw_at.isoformat().replace("+00:00", "Z"),
        retrieved_at_utc=retrieved.astimezone(timezone.utc).isoformat().replace("+00:00", "Z"),
        raw_sha256=body_sha, raw_bytes=len(body),
        requested_url=capture["requestedUrl"], final_url=capture["finalUrl"],
        http_status=int(capture["httpStatus"]),
        response_headers={k.lower(): v for k, v in capture.get("responseHeaders", {}).items() if k.lower() not in {"set-cookie", "set-cookie2", "cookie", "authorization", "proxy-authorization", "www-authenticate", "proxy-authenticate"}},
        capture_id=capture["captureId"], evidence_record_id="",
    )
    metadata = encode_evidence_v4(row)
    return ParsedDraw(**{**asdict(row), "evidence_record_id": sha256(metadata)})


def representative_source_observation(rows: list[ParsedDraw]) -> ParsedDraw:
    """Select one stable evidence reference for a provider's single quorum vote.

    Multiple captures from the same provider are allowed only when their
    normalized payloads agree. They remain separate immutable observations,
    but must never become multiple provider votes or nondeterministic Canonical
    evidence links.
    """
    if not rows:
        raise ParseError("Cannot select a source observation from an empty group.")
    return min(
        rows,
        key=lambda row: (
            datetime.fromisoformat(row.retrieved_at_utc.replace("Z", "+00:00")).astimezone(timezone.utc),
            row.evidence_record_id,
            row.capture_id,
        ),
    )


def verify_reconciliation(records: list[ParsedDraw]) -> list[DrawAudit]:
    # Result votes are grouped by the official product-scoped mã kỳ only.
    # Date/session metadata is reconciled independently and never splits result quorum.
    by_draw: dict[tuple[str, str], list[ParsedDraw]] = defaultdict(list)
    for row in records:
        if row.source not in ACTIVE_SOURCES:
            raise ParseError(f"Inactive source in parsed observations: {row.source}")
        by_draw[(row.product_id, row.draw_id)].append(row)
    audits: list[DrawAudit] = []
    for key in sorted(by_draw):
        rows = by_draw[key]
        by_source: dict[str, list[ParsedDraw]] = defaultdict(list)
        for row in rows:
            by_source[row.source].append(row)

        # A source may cast one result vote only when all of its repeated
        # observations for this official Draw ID agree on the normalized payload.
        unusable = {
            source for source, source_rows in by_source.items()
            if len({r.normalized_result for r in source_rows}) > 1
        }
        usable = {
            source: representative_source_observation(source_rows)
            for source, source_rows in by_source.items() if source not in unusable
        }
        result_groups: dict[str, list[str]] = defaultdict(list)
        for source, row in usable.items():
            result_groups[row.normalized_result].append(source)
        quorum_groups = [sources for sources in result_groups.values() if len(set(sources)) >= 2]
        if quorum_groups:
            winning_sources = set(max(quorum_groups, key=lambda items: len(set(items))))
            agreeing_sources = winning_sources
            dissenting_sources = set(usable) - winning_sources
            winning_result = next(norm for norm, sources in result_groups.items() if set(sources) == winning_sources)
            selected = next(row for row in usable.values() if row.normalized_result == winning_result)
            status, result = "TRUE", selected.result
            detail = "Result quorum: product + official Draw ID + normalized payload matched by at least two active approved sources."
        else:
            distinct_results = {row.normalized_result for row in usable.values()}
            if len(distinct_results) >= 2:
                status, agreeing_sources, dissenting_sources, result = "CONFLICT", set(), set(), None
                detail = "No matching result pair for this official product-scoped Draw ID."
            else:
                status, agreeing_sources, dissenting_sources, result = "PENDING", set(), set(), None
                detail = "Fewer than two matching active approved sources are available for this official Draw ID."

        # Metadata votes are independent from result votes. A source with
        # multiple date/session variants is unusable for metadata only.
        metadata_by_source = {
            source: {(row.draw_date, row.draw_slot) for row in source_rows}
            for source, source_rows in by_source.items()
        }
        metadata_unusable = {source for source, variants in metadata_by_source.items() if len(variants) != 1}
        metadata_groups: dict[tuple[str, str], set[str]] = defaultdict(set)
        observed_metadata_groups: dict[tuple[str, str], set[str]] = defaultdict(set)
        for source, source_rows in by_source.items():
            for row in source_rows:
                observed_metadata_groups[(row.draw_date, row.draw_slot)].add(source)
            variants = metadata_by_source[source]
            if source not in metadata_unusable:
                metadata_groups[next(iter(variants))].add(source)

        metadata_winners = [
            variant for variant, sources in metadata_groups.items()
            if len(sources) >= 2
        ]
        # A provider that reports multiple metadata variants is not allowed to
        # vote for either variant. However, two independently corroborated
        # variants are still a real identity conflict, not merely missing data.
        # Classify that case as CONFLICT so Canonical admission fails closed.
        corroborated_variants = [
            variant for variant, sources in observed_metadata_groups.items()
            if len(sources) >= 2
        ]
        if len(metadata_winners) > 1 or len(corroborated_variants) > 1:
            selected_date, selected_slot = "", ""
            metadata_status, metadata_agreeing = "CONFLICT", ()
        elif len(metadata_winners) == 1:
            selected_date, selected_slot = metadata_winners[0]
            metadata_status = "TRUE"
            metadata_agreeing = tuple(sorted(metadata_groups[metadata_winners[0]]))
        else:
            selected_date, selected_slot = "", ""
            metadata_status, metadata_agreeing = "PENDING", ()

        record_ids = {
            source: tuple(sorted({row.evidence_record_id for row in source_rows}))
            for source, source_rows in by_source.items()
        }
        audits.append(DrawAudit(
            product_id=key[0], draw_id=key[1], draw_date=selected_date, draw_slot=selected_slot,
            status=status, agreeing_sources=tuple(sorted(agreeing_sources)),
            dissenting_sources=tuple(sorted(dissenting_sources)), unusable_sources=tuple(sorted(unusable)),
            observed_sources=tuple(sorted(by_source)), result=result,
            evidence_record_ids_by_source=record_ids,
            detail=detail + f" Metadata quorum={metadata_status}; metadata-conflicting sources={sorted(metadata_unusable)}.",
            metadata_status=metadata_status,
            metadata_agreeing_sources=metadata_agreeing,
            metadata_unusable_sources=tuple(sorted(metadata_unusable)),
        ))
    return audits


def _audit_identity_key(audit: DrawAudit) -> str:
    """Stable receipt key: official product stream + natural provider Draw ID."""
    return "|".join((audit.product_id, audit.draw_id))


def _legacy_audit_identity_key(audit: DrawAudit) -> str:
    """Read-only key format used by immutable schema-v1 receipts."""
    return "|".join((audit.product_id, audit.draw_id, audit.draw_date, audit.draw_slot))


def _evidence_fingerprint(rows: list[ParsedDraw]) -> dict[str, list[str]]:
    by_source: dict[str, set[str]] = defaultdict(set)
    for row in rows:
        by_source[row.source].add(row.evidence_record_id)
    return {
        source: sorted(ids)
        for source, ids in sorted(by_source.items())
    }


def _audit_from_receipt(value: dict[str, Any]) -> DrawAudit:
    row = value.get("audit")
    if not isinstance(row, dict):
        raise ParseError("Persisted reconciliation receipt has no audit payload.")
    try:
        return DrawAudit(
            product_id=row["product_id"],
            draw_id=row["draw_id"],
            draw_date=row["draw_date"],
            draw_slot=row["draw_slot"],
            status=row["status"],
            agreeing_sources=tuple(row.get("agreeing_sources", [])),
            dissenting_sources=tuple(row.get("dissenting_sources", [])),
            unusable_sources=tuple(row.get("unusable_sources", [])),
            observed_sources=tuple(row.get("observed_sources", [])),
            result=row.get("result"),
            evidence_record_ids_by_source={
                source: tuple(ids)
                for source, ids in row.get("evidence_record_ids_by_source", {}).items()
            },
            detail=row.get("detail", ""),
            metadata_status=row.get("metadata_status", "TRUE"),
            metadata_agreeing_sources=tuple(row.get("metadata_agreeing_sources", [])),
            metadata_unusable_sources=tuple(row.get("metadata_unusable_sources", [])),
        )
    except (KeyError, TypeError, AttributeError) as exc:
        raise ParseError("Persisted reconciliation receipt has an invalid audit schema.") from exc


def _receipt_core(audit: DrawAudit, evidence_fingerprint: dict[str, list[str]], timestamp: str) -> dict[str, Any]:
    return {
        "schemaVersion": RECONCILIATION_RECEIPT_SCHEMA,
        "parserVersion": PARSER_VERSION,
        "identity": {
            "productId": audit.product_id,
            "drawId": audit.draw_id,
        },
        "status": audit.status,
        "normalizedResult": (
            normalized_result(audit.product_id, audit.result)
            if audit.status == "TRUE" and audit.result is not None else None
        ),
        "evidenceFingerprint": evidence_fingerprint,
        "audit": asdict(audit),
        "markedAtUtc": timestamp,
        "immutable": audit.status == "TRUE",
    }


def _make_reconciliation_receipt(
    audit: DrawAudit, rows: list[ParsedDraw], timestamp: str
) -> dict[str, Any]:
    fingerprint = _evidence_fingerprint(rows)
    core = _receipt_core(audit, fingerprint, timestamp)
    return {**core, "receiptSha256": _json_sha256(core)}


def _validate_reconciliation_receipt(key: str, receipt: dict[str, Any]) -> DrawAudit:
    if not isinstance(receipt, dict):
        raise ParseError(f"Persisted reconciliation receipt {key} is not an object.")
    schema = receipt.get("schemaVersion")
    if schema not in {LEGACY_RECONCILIATION_RECEIPT_SCHEMA, RECONCILIATION_RECEIPT_SCHEMA}:
        raise ParseError(f"Persisted reconciliation receipt {key} has an unsupported schema.")
    if receipt.get("parserVersion") != PARSER_VERSION:
        raise ParseError(f"Persisted reconciliation receipt {key} was created by a different parser version.")
    core = {name: value for name, value in receipt.items() if name != "receiptSha256"}
    if receipt.get("receiptSha256") != _json_sha256(core):
        raise ParseError(f"Persisted reconciliation receipt {key} checksum is invalid.")
    audit = _audit_from_receipt(receipt)
    expected_key = (
        _legacy_audit_identity_key(audit)
        if schema == LEGACY_RECONCILIATION_RECEIPT_SCHEMA
        else _audit_identity_key(audit)
    )
    if expected_key != key:
        raise ParseError(f"Persisted reconciliation receipt {key} identity does not match its key.")
    identity = receipt.get("identity", {})
    expected_identity = (
        {
            "productId": audit.product_id,
            "drawId": audit.draw_id,
            "drawDate": audit.draw_date,
            "drawSlot": audit.draw_slot,
        }
        if schema == LEGACY_RECONCILIATION_RECEIPT_SCHEMA
        else {
            "productId": audit.product_id,
            "drawId": audit.draw_id,
        }
    )
    if identity != expected_identity or receipt.get("status") != audit.status:
        raise ParseError(f"Persisted reconciliation receipt {key} identity/status is inconsistent.")
    expected_fingerprint = {
        source: sorted(ids)
        for source, ids in sorted(audit.evidence_record_ids_by_source.items())
    }
    if receipt.get("evidenceFingerprint") != expected_fingerprint:
        raise ParseError(f"Persisted reconciliation receipt {key} evidence fingerprint is inconsistent.")
    if audit.status not in {"TRUE", "PENDING", "CONFLICT"}:
        raise ParseError(f"Persisted reconciliation receipt {key} has an invalid state.")
    if audit.status == "TRUE":
        agreeing = set(audit.agreeing_sources)
        if len(agreeing) < 2 or not agreeing.issubset(ACTIVE_SOURCES) or audit.result is None:
            raise ParseError(f"Persisted TRUE receipt {key} lacks two distinct approved agreeing sources.")
        for source in agreeing:
            if not audit.evidence_record_ids_by_source.get(source):
                raise ParseError(f"Persisted TRUE receipt {key} lacks evidence reference for {source}.")
        expected_normalized = normalized_result(audit.product_id, audit.result)
        if receipt.get("normalizedResult") != expected_normalized:
            raise ParseError(f"Persisted TRUE receipt {key} normalized result is inconsistent.")
        if receipt.get("immutable") is not True:
            raise ParseError(f"Persisted TRUE receipt {key} is not marked immutable.")
    return audit


def verify_with_persisted_receipts(
    records: list[ParsedDraw],
    manifest: dict[str, Any],
    *,
    now: datetime | None = None,
) -> tuple[list[DrawAudit], dict[str, int]]:
    """Reuse completed TRUE marks; compare only identities whose evidence changed or is new."""
    receipts = manifest.setdefault("verificationReceipts", {})
    if not isinstance(receipts, dict):
        raise ParseError("RAW Lake verificationReceipts must be an object.")
    parsed_by_key: dict[tuple[str, str], list[ParsedDraw]] = defaultdict(list)
    for row in records:
        parsed_by_key[(row.product_id, row.draw_id)].append(row)

    validated_receipts: dict[str, DrawAudit] = {}
    for receipt_key, value in receipts.items():
        validated_receipts[receipt_key] = _validate_reconciliation_receipt(receipt_key, value)

    reused_audits: list[DrawAudit] = []
    rows_to_verify: list[ParsedDraw] = []
    receipt_reused = 0
    true_receipt_reused = 0
    identities_to_verify = 0

    for draw_key, rows in parsed_by_key.items():
        identity_receipt_keys = [
            receipt_key for receipt_key, audit in validated_receipts.items()
            if (audit.product_id, audit.draw_id) == draw_key
        ]
        legacy_keys = [
            key for key in identity_receipt_keys
            if receipts[key].get("schemaVersion") == LEGACY_RECONCILIATION_RECEIPT_SCHEMA
        ]
        current_keys = [
            key for key in identity_receipt_keys
            if receipts[key].get("schemaVersion") == RECONCILIATION_RECEIPT_SCHEMA
        ]

        # Multiple schema-v1 metadata-keyed receipts are historical aliases.
        # Preserve every byte and surface every independently TRUE variant for
        # downstream quarantine. Never collapse or silently reuse stale evidence.
        if len(legacy_keys) > 1:
            current_fingerprint = _evidence_fingerprint(rows)
            legacy_true_keys = [
                key for key in legacy_keys if validated_receipts[key].status == "TRUE"
            ]
            if legacy_true_keys:
                for receipt_key in legacy_true_keys:
                    stored_fingerprint = receipts[receipt_key].get("evidenceFingerprint", {})
                    for source, evidence_ids in stored_fingerprint.items():
                        if not set(evidence_ids).issubset(set(current_fingerprint.get(source, []))):
                            raise ParseError(
                                f"Persisted TRUE receipt {receipt_key} references missing evidence for {source}."
                            )
                    reused_audits.append(validated_receipts[receipt_key])
                    receipt_reused += 1
                    true_receipt_reused += 1
                continue
            if (
                not current_keys
                and all(
                    receipts[key].get("evidenceFingerprint", {}) == current_fingerprint
                    for key in legacy_keys
                )
            ):
                for receipt_key in legacy_keys:
                    reused_audits.append(validated_receipts[receipt_key])
                    receipt_reused += 1
                continue
            if not current_keys:
                rows_to_verify.extend(rows)
                identities_to_verify += 1
                continue

        # A schema-v2 receipt is authoritative for this natural identity.
        if current_keys:
            if len(current_keys) != 1:
                raise ParseError(
                    f"Multiple schema-v2 receipts exist for natural identity {draw_key}."
                )
            receipt_key = current_keys[0]
            receipt = receipts[receipt_key]
            audit = validated_receipts[receipt_key]
            current_fingerprint = _evidence_fingerprint(rows)
            if audit.status == "TRUE":
                stored_fingerprint = receipt.get("evidenceFingerprint", {})
                for source, evidence_ids in stored_fingerprint.items():
                    if not set(evidence_ids).issubset(set(current_fingerprint.get(source, []))):
                        raise ParseError(
                            f"Persisted TRUE receipt {receipt_key} references missing evidence for {source}."
                        )
                true_receipt_reused += 1
                reused_audits.append(audit)
                receipt_reused += 1
                continue
            if receipt.get("evidenceFingerprint", {}) == current_fingerprint:
                reused_audits.append(audit)
                receipt_reused += 1
                continue
        elif legacy_keys:
            # Read schema-v1 receipts without rewriting them. A single TRUE
            # receipt remains immutable; a changed PENDING/CONFLICT identity
            # is re-reconciled and receives a new schema-v2 receipt alongside
            # the untouched legacy record.
            receipt_key = legacy_keys[0]
            receipt = receipts[receipt_key]
            audit = validated_receipts[receipt_key]
            current_fingerprint = _evidence_fingerprint(rows)
            if audit.status == "TRUE":
                stored_fingerprint = receipt.get("evidenceFingerprint", {})
                for source, evidence_ids in stored_fingerprint.items():
                    if not set(evidence_ids).issubset(set(current_fingerprint.get(source, []))):
                        raise ParseError(
                            f"Persisted TRUE receipt {receipt_key} references missing evidence for {source}."
                        )
                true_receipt_reused += 1
                reused_audits.append(audit)
                receipt_reused += 1
                continue
            if receipt.get("evidenceFingerprint", {}) == current_fingerprint:
                reused_audits.append(audit)
                receipt_reused += 1
                continue

        # New identities and changed non-TRUE receipts are reconciled against
        # the complete evidence set. New writes always use schema-v2 identity.
        rows_to_verify.extend(rows)
        identities_to_verify += 1

    newly_verified = verify_reconciliation(rows_to_verify) if rows_to_verify else []
    timestamp = (now or datetime.now(timezone.utc)).astimezone(timezone.utc).isoformat().replace("+00:00", "Z")
    # Reconciliation now has one audit per product + official Draw ID;
    # receipt evidence must therefore retain every date/session variant.
    rows_by_key: dict[tuple[str, str], list[ParsedDraw]] = defaultdict(list)
    for values in parsed_by_key.values():
        for row in values:
            rows_by_key[(row.product_id, row.draw_id)].append(row)
    for audit in newly_verified:
        key = _audit_identity_key(audit)
        rows = rows_by_key.get((audit.product_id, audit.draw_id), [])
        existing = receipts.get(key)
        if existing is not None and existing.get("status") == "TRUE":
            raise ParseError(
                f"Refusing to overwrite an immutable TRUE receipt for natural identity {key}."
            )
        receipts[key] = _make_reconciliation_receipt(audit, rows, timestamp)

    merged = reused_audits + newly_verified
    merged.sort(key=lambda item: (item.product_id, int(item.draw_id), item.draw_date, item.draw_slot))
    return merged, {
        "receiptCount": len(receipts),
        "receiptReusedCount": receipt_reused,
        "trueReceiptReusedCount": true_receipt_reused,
        "identitiesComparedThisRun": identities_to_verify,
        "newTrueReceiptsCreated": sum(audit.status == "TRUE" for audit in newly_verified),
        "newPendingReceiptsCreated": sum(audit.status == "PENDING" for audit in newly_verified),
        "newConflictReceiptsCreated": sum(audit.status == "CONFLICT" for audit in newly_verified),
    }


def latest_contiguous(ids: list[str], cap: int = TRAINING_WINDOW_DRAWS) -> int:
    values = {int(value) for value in ids if str(value).isdigit() and int(value) > 0}
    if not values:
        return 0
    expected = max(values)
    count = 0
    while expected in values and count < cap:
        count += 1
        expected -= 1
    return count


def contiguous_true_from_latest_observed(
    latest_observed_draw_id: str | None,
    true_draw_ids: list[str] | set[str],
    cap: int = TRAINING_WINDOW_DRAWS,
) -> int:
    """Count TRUE natural IDs backwards from the newest provider-observed ID.

    A stale 161-ID TRUE run must not pass while a newer observed draw remains
    PENDING, CONFLICT, or rejected by a source parser.
    """
    if latest_observed_draw_id is None or not str(latest_observed_draw_id).isdigit():
        return 0
    anchor = int(latest_observed_draw_id)
    if anchor <= 0:
        return 0
    true_values = {
        int(value) for value in true_draw_ids
        if str(value).isdigit() and int(value) > 0
    }
    count = 0
    while anchor in true_values and count < cap:
        count += 1
        anchor -= 1
    return count


def load_raw_archive(path: Path) -> tuple[dict[str, Any], dict[str, bytes]]:
    loader = getattr(raw, "load_archive", None) or getattr(raw, "load_base_archive")
    manifest, bodies = loader(path)
    if manifest.get("lakeId") != "LOTOSI_RAW_EVIDENCE_LAKE":
        raise ParseError("Input archive is not the LOTOSI RAW Evidence Lake.")
    return manifest, bodies


def is_access_challenge(body: bytes) -> bool:
    text = body[:200_000].decode("utf-8", "replace").lower()
    return any(marker in text for marker in (
        "đang kiểm tra truy cập",
        "phát hiện nhiều truy cập",
        "access denied",
        "security verification",
        "checking your browser",
        "verify you are human",
    ))


def is_explicit_no_result(body: bytes) -> bool:
    text = body[:200_000].decode("utf-8", "replace").lower()
    return any(marker in text for marker in (
        "không có kết quả nào được tìm thấy",
        "không tìm thấy kết quả",
        "chưa có kết quả",
        "no results were found",
    ))


def _json_sha256(value: Any) -> str:
    encoded = json.dumps(
        value, ensure_ascii=False, sort_keys=True, separators=(",", ":")
    ).encode("utf-8")
    return sha256(encoded)


def _parsed_draw_from_dict(value: dict[str, Any]) -> ParsedDraw:
    row = ParsedDraw(**value)
    if sha256(encode_evidence_v4(row)) != row.evidence_record_id:
        raise ParseError("Cached parsed observation evidence-record ID is invalid.")
    return row


def _cached_capture_result(capture: dict[str, Any]) -> tuple[list[ParsedDraw], list[dict[str, Any]]] | None:
    cache = capture.get("_parsedCaptureCache")
    if not isinstance(cache, dict):
        return None
    if (
        cache.get("schemaVersion") != PARSED_CAPTURE_CACHE_SCHEMA
        or cache.get("parserVersion") != PARSER_VERSION
        or cache.get("captureSha256") != capture.get("sha256")
    ):
        return None
    core = {
        key: cache.get(key)
        for key in ("schemaVersion", "parserVersion", "captureSha256", "observations", "invalid")
    }
    if cache.get("cacheSha256") != _json_sha256(core):
        return None
    try:
        rows = [_parsed_draw_from_dict(item) for item in cache.get("observations", [])]
        invalid = list(cache.get("invalid", []))
        if any(
            row.capture_id != capture.get("captureId")
            or row.raw_sha256 != capture.get("sha256")
            for row in rows
        ):
            return None
        return rows, invalid
    except (KeyError, TypeError, ValueError, ParseError):
        return None


def _store_capture_cache(
    capture: dict[str, Any],
    rows: list[ParsedDraw],
    invalid: list[dict[str, Any]],
) -> None:
    core = {
        "schemaVersion": PARSED_CAPTURE_CACHE_SCHEMA,
        "parserVersion": PARSER_VERSION,
        "captureSha256": capture.get("sha256"),
        "observations": [asdict(row) for row in rows],
        "invalid": invalid,
    }
    capture["_parsedCaptureCache"] = {
        **core,
        "cacheSha256": _json_sha256(core),
    }
    capture["parserStatus"] = "PARSED_CACHE_V1"



def _cached_vietvudanh_dataset(
    capture: dict[str, Any],
) -> tuple[list[ParsedDraw], list[dict[str, Any]], str | None] | None:
    """Load a SHA-bound JSONL parse cache, including the session binding used for Lotto."""
    cache = capture.get("_parsedVietVuDanhCache")
    if not isinstance(cache, dict):
        return None
    if (
        cache.get("schemaVersion") != VIETVUDANH_PARSED_CACHE_SCHEMA
        or cache.get("parserVersion") != VIETVUDANH_PARSER_VERSION
        or cache.get("captureSha256") != capture.get("sha256")
    ):
        return None
    fields = (
        "schemaVersion",
        "parserVersion",
        "captureSha256",
        "lottoSessionBindingsSha256",
        "observations",
        "invalid",
    )
    core = {name: cache.get(name) for name in fields}
    if cache.get("cacheSha256") != _json_sha256(core):
        return None
    try:
        rows = [_parsed_draw_from_dict(item) for item in cache.get("observations", [])]
        invalid = list(cache.get("invalid", []))
        if any(
            row.capture_id != capture.get("captureId")
            or row.raw_sha256 != capture.get("sha256")
            or row.source != "VIETVUDANH_GITHUB"
            or row.product_id != capture.get("product")
            for row in rows
        ):
            return None
        if any(not isinstance(item, dict) for item in invalid):
            return None
        return rows, invalid, cache.get("lottoSessionBindingsSha256")
    except (KeyError, TypeError, ValueError, ParseError):
        return None


def _store_vietvudanh_dataset_cache(
    capture: dict[str, Any],
    rows: list[ParsedDraw],
    invalid: list[dict[str, Any]],
    lotto_session_bindings_sha256: str | None,
) -> None:
    """Persist parsed JSONL observations without modifying the immutable RAW response."""
    core = {
        "schemaVersion": VIETVUDANH_PARSED_CACHE_SCHEMA,
        "parserVersion": VIETVUDANH_PARSER_VERSION,
        "captureSha256": capture.get("sha256"),
        "lottoSessionBindingsSha256": lotto_session_bindings_sha256,
        "observations": [asdict(row) for row in rows],
        "invalid": invalid,
    }
    capture["_parsedVietVuDanhCache"] = {
        **core,
        "cacheSha256": _json_sha256(core),
    }
    capture["parserStatus"] = "VIETVUDANH_JSONL_PARSED_CACHE_V1"


def _lotto_session_bindings_sha256(
    slots_by_identity: dict[tuple[str, str, str], set[str]],
) -> str:
    value = [
        {
            "productId": identity[0],
            "drawId": identity[1],
            "drawDate": identity[2],
            "slots": sorted(slots),
        }
        for identity, slots in sorted(slots_by_identity.items())
    ]
    return _json_sha256(value)


def _vietvudanh_result(product: str, value: Any) -> dict[str, Any]:
    """Normalize a VietVuDanh JSONL payload through the same product schema as HTML."""
    if product in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}:
        if not isinstance(value, list):
            raise ParseError(f"{product} VietVuDanh result must be a JSON array.")
        expected = {
            "MEGA_6_45": 6,
            "POWER_6_55": 7,
            "LOTTO_5_35": 6,
        }[product]
        if len(value) != expected:
            raise ParseError(f"{product} VietVuDanh result requires {expected} values.")
        if any(isinstance(item, bool) or not isinstance(item, (int, str)) for item in value):
            raise ParseError(f"{product} VietVuDanh result contains a non-numeric value.")
        values = [str(item) for item in value]
        if product == "MEGA_6_45":
            return number_result(product, values, None)
        if product == "POWER_6_55":
            # Provider JSONL may append Jackpot 2 as a seventh value; ignore it.
            return number_result(product, values[:6], None)
        return number_result(product, values[:5], values[5])

    if not isinstance(value, dict):
        raise ParseError(f"{product} VietVuDanh result must be a prize-group object.")
    aliases = {
        "SPECIAL": ("dac biet", "db"),
        "FIRST": ("giai nhat",),
        "SECOND": ("giai nhi",),
        "THIRD": ("giai ba",),
    }
    groups: dict[str, list[str]] = {}
    for raw_name, values in value.items():
        label = unicodedata.normalize(
            "NFKD", str(raw_name).replace("Đ", "D").replace("đ", "d")
        )
        label = "".join(char for char in label if not unicodedata.combining(char))
        label = " ".join(label.casefold().split())
        group = next((
            name for name, markers in aliases.items()
            if any(marker in label for marker in markers)
        ), None)
        if group is None or group in groups:
            raise ParseError(f"{product} VietVuDanh result has an unknown or duplicate prize group: {raw_name!r}.")
        if not isinstance(values, list) or any(
            not isinstance(item, str) or not re.fullmatch(r"\d{3}", item)
            for item in values
        ):
            raise ParseError(f"{product} VietVuDanh prize group {raw_name!r} contains an invalid lot.")
        groups[group] = values
    return three_digit_result(product, groups)


def _build_vietvudanh_observation(
    capture: dict[str, Any],
    product: str,
    draw_id_value: str,
    draw_date_value: str,
    result_payload: Any,
    draw_slot: str,
    body: bytes,
) -> ParsedDraw:
    if capture.get("source") != "VIETVUDANH_GITHUB":
        raise ParseError("VietVuDanh JSONL observation has an unexpected source identity.")
    if product not in PRODUCTS or product != capture.get("product"):
        raise ParseError("VietVuDanh JSONL product does not match its dataset endpoint.")
    expected_file = {
        "MEGA_6_45": "power645.jsonl",
        "POWER_6_55": "power655.jsonl",
        "LOTTO_5_35": "power535.jsonl",
        "MAX_3D": "3d.jsonl",
        "MAX_3D_PRO": "3d_pro.jsonl",
    }[product]
    expected_url = (
        "https://raw.githubusercontent.com/vietvudanh/vietlott-data/main/data/"
        + expected_file
    )
    requested_url = capture.get("requestedUrl") or ""
    final_url = capture.get("finalUrl") or requested_url
    if requested_url != expected_url or final_url != expected_url:
        raise ParseError("VietVuDanh JSONL capture URL does not match the fixed approved dataset.")
    approved_url("VIETVUDANH_GITHUB", final_url)
    content_type = str(capture.get("responseHeaders", {}).get("content-type", "")).lower()
    if not any(value in content_type for value in ("text/plain", "application/x-ndjson", "application/json")):
        raise ParseError("VietVuDanh capture is not a recognized JSONL/text response.")
    if capture.get("httpStatus") != 200:
        raise ParseError("VietVuDanh JSONL capture did not originate from HTTP 200.")
    if sha256(body) != capture.get("sha256") or len(body) != capture.get("bodyBytes"):
        raise ParseError("VietVuDanh JSONL response SHA-256/size does not match its RAW capture.")
    if draw_slot not in ({"DAY_13", "NIGHT_21"} if product == "LOTTO_5_35" else {"EVENING"}):
        raise ParseError("VietVuDanh JSONL observation has an invalid or inferred draw slot.")

    draw_id = normalize_draw_id(str(draw_id_value))
    draw_day = date.fromisoformat(draw_date_value)
    result = _vietvudanh_result(product, result_payload)
    normalized = normalized_result(product, result)
    retrieved = datetime.fromisoformat(
        capture["retrievedAtUtc"].replace("Z", "+00:00")
    ).astimezone(timezone.utc)
    draw_at = slot_anchor_utc(draw_day.isoformat(), draw_slot)
    if retrieved < draw_at:
        raise ParseError("VietVuDanh JSONL response retrieval predates its configured draw-slot anchor.")

    row = ParsedDraw(
        source="VIETVUDANH_GITHUB",
        product_id=product,
        draw_id=draw_id,
        draw_date=draw_day.isoformat(),
        draw_slot=draw_slot,
        result=result,
        normalized_result=normalized,
        draw_at_utc=draw_at.isoformat().replace("+00:00", "Z"),
        retrieved_at_utc=retrieved.isoformat().replace("+00:00", "Z"),
        raw_sha256=sha256(body),
        raw_bytes=len(body),
        requested_url=requested_url,
        final_url=final_url,
        http_status=200,
        response_headers={
            str(key).lower(): str(value)
            for key, value in capture.get("responseHeaders", {}).items()
            if str(key).lower() not in {
                "set-cookie", "set-cookie2", "cookie", "authorization",
                "proxy-authorization", "www-authenticate", "proxy-authenticate",
            }
        },
        capture_id=capture["captureId"],
        evidence_record_id="",
    )
    encoded = encode_evidence_v4(row)
    return ParsedDraw(**{**asdict(row), "evidence_record_id": sha256(encoded)})


def _parse_vietvudanh_dataset(
    capture: dict[str, Any],
    body: bytes,
    lotto_slots_by_identity: dict[tuple[str, str, str], set[str]],
) -> tuple[list[ParsedDraw], list[dict[str, Any]]]:
    """Parse the latest JSONL dataset; Lotto session identity must come from HTML evidence."""
    product = capture.get("product")
    invalid: list[dict[str, Any]] = []
    observations: list[ParsedDraw] = []
    if capture.get("source") != "VIETVUDANH_GITHUB" or product not in PRODUCTS:
        return [], [{
            "captureId": capture.get("captureId"),
            "source": capture.get("source"),
            "product": product,
            "reason": "VietVuDanh dataset capture has an unsupported source or product.",
        }]
    expected_file = {
        "MEGA_6_45": "power645.jsonl",
        "POWER_6_55": "power655.jsonl",
        "LOTTO_5_35": "power535.jsonl",
        "MAX_3D": "3d.jsonl",
        "MAX_3D_PRO": "3d_pro.jsonl",
    }[product]
    expected_url = (
        "https://raw.githubusercontent.com/vietvudanh/vietlott-data/main/data/"
        + expected_file
    )
    requested_url = capture.get("requestedUrl") or ""
    final_url = capture.get("finalUrl") or requested_url
    content_type = str(capture.get("responseHeaders", {}).get("content-type", "")).lower()
    if (
        requested_url != expected_url
        or final_url != expected_url
        or capture.get("httpStatus") != 200
        or not any(
            value in content_type
            for value in ("text/plain", "application/x-ndjson", "application/json")
        )
        or sha256(body) != capture.get("sha256")
        or len(body) != capture.get("bodyBytes")
    ):
        return [], [{
            "captureId": capture.get("captureId"),
            "source": "VIETVUDANH_GITHUB",
            "product": product,
            "reason": "VietVuDanh dataset URL, status, content type or RAW integrity is invalid.",
        }]
    try:
        approved_url("VIETVUDANH_GITHUB", final_url)
    except ParseError as exc:
        return [], [{
            "captureId": capture.get("captureId"),
            "source": "VIETVUDANH_GITHUB",
            "product": product,
            "reason": str(exc),
        }]
    if is_access_challenge(body):
        return [], [{
            "captureId": capture.get("captureId"),
            "source": "VIETVUDANH_GITHUB",
            "product": product,
            "reason": "Access challenge retained as UNPARSED; not parsed.",
        }]
    try:
        text = body.decode("utf-8-sig")
    except UnicodeDecodeError as exc:
        return [], [{
            "captureId": capture.get("captureId"),
            "source": "VIETVUDANH_GITHUB",
            "product": product,
            "reason": f"VietVuDanh JSONL is not UTF-8: {exc}",
        }]

    seen: set[tuple[str, str]] = set()
    for line_number, raw_line in enumerate(text.splitlines(), start=1):
        if not raw_line.strip():
            continue
        draw_id: str | None = None
        try:
            payload = json.loads(raw_line)
            if not isinstance(payload, dict):
                raise ParseError("VietVuDanh JSONL line must be a JSON object.")
            draw_id = normalize_draw_id(str(payload.get("id", "")))
            draw_day = date.fromisoformat(str(payload.get("date", ""))).isoformat()
            identity = (draw_id, draw_day)
            if identity in seen:
                raise ParseError("VietVuDanh JSONL repeats the same Draw ID/date identity.")
            seen.add(identity)
            if product == "LOTTO_5_35":
                slots = lotto_slots_by_identity.get((product, draw_id, draw_day), set())
                if len(slots) != 1:
                    reason = (
                        "VietVuDanh JSONL does not publish a Lotto session; "
                        "an exact DAY_13/NIGHT_21 slot from an independent HTML observation is required."
                    )
                    if len(slots) > 1:
                        reason += " Multiple HTML slots were observed for this Draw ID/date."
                    invalid.append({
                        "captureId": capture.get("captureId"),
                        "source": "VIETVUDANH_GITHUB",
                        "product": product,
                        "drawId": draw_id,
                        "reason": reason,
                    })
                    continue
                slot = next(iter(slots))
            else:
                slot = "EVENING"
            row = _build_vietvudanh_observation(
                capture, product, draw_id, draw_day, payload.get("result"), slot, body
            )
            observations.append(row)
        except (KeyError, TypeError, ValueError, ParseError) as exc:
            item = {
                "captureId": capture.get("captureId"),
                "source": "VIETVUDANH_GITHUB",
                "product": product,
                "reason": f"JSONL line {line_number}: {exc}",
            }
            if draw_id is not None:
                item["drawId"] = draw_id
            invalid.append(item)
    return observations, invalid


def parse_raw_manifest(
    manifest: dict[str, Any], bodies: dict[str, bytes]
) -> tuple[list[ParsedDraw], list[dict[str, Any]], dict[str, Any]]:
    """Reuse SHA-bound HTML/JSONL caches and recover original evidence for immutable TRUE receipts."""
    observations: list[ParsedDraw] = []
    invalid: list[dict[str, Any]] = []
    page_count = 0
    cached_page_count = 0
    dataset_capture_count = 0
    vietvudanh_rows_parsed = 0
    vietvudanh_lotto_unbound = 0

    captures = manifest.get("captures", [])
    dataset_captures: dict[str, dict[str, Any]] = {}
    dataset_snapshots: list[dict[str, Any]] = []
    for capture in captures:
        if (
            capture.get("source") == "VIETVUDANH_GITHUB"
            and capture.get("role") == "VIETVUDANH_JSONL_DATASET"
            and capture.get("classification") == "UNPARSED_VIETVUDANH_JSONL_DATASET"
            and capture.get("httpStatus") == 200
        ):
            product = capture.get("product")
            if product not in PRODUCTS:
                invalid.append({
                    "captureId": capture.get("captureId"),
                    "source": "VIETVUDANH_GITHUB",
                    "product": product,
                    "reason": "VietVuDanh RAW capture has an unsupported product.",
                })
                continue
            dataset_snapshots.append(capture)
            prior = dataset_captures.get(product)
            if prior is None or str(capture.get("retrievedAtUtc", "")) > str(prior.get("retrievedAtUtc", "")):
                dataset_captures[product] = capture

    # Parse all HTML evidence first. Lotto JSONL carries ID/date but no session;
    # one exact HTML identity is therefore required to bind DAY_13 or NIGHT_21.
    for capture in captures:
        role = capture.get("role")
        if role not in {"DISCOVERY_INDEX", "OBSERVED_HISTORY_PAGE", "RESULT_SEARCH_PAGE"}:
            continue
        if capture.get("httpStatus") != 200:
            continue
        if capture.get("classification") not in {"UNPARSED_DISCOVERY_INDEX", "UNPARSED_OBSERVED_HISTORY_PAGE", "UNPARSED_RESULT_SEARCH_PAGE"}:
            continue
        body_path = capture.get("bodyPath", "")
        body = bodies.get(body_path)
        if not body:
            invalid.append({"captureId": capture.get("captureId"), "source": capture.get("source"), "product": capture.get("product"), "reason": "RAW body is missing from verified archive."})
            continue
        digest_function = getattr(raw, "digest", None) or getattr(raw, "sha256")
        if digest_function(body) != capture.get("sha256") or len(body) != capture.get("bodyBytes"):
            raise ParseError(f"RAW body integrity failed for capture {capture.get('captureId')}")

        cached = _cached_capture_result(capture)
        if cached is not None:
            cached_rows, cached_invalid = cached
            observations.extend(cached_rows)
            invalid.extend(cached_invalid)
            cached_page_count += 1
            continue

        capture_rows: list[ParsedDraw] = []
        capture_invalid: list[dict[str, Any]] = []
        if is_access_challenge(body):
            capture_invalid.append({"captureId": capture.get("captureId"), "source": capture.get("source"), "product": capture.get("product"), "reason": "Access challenge retained as UNPARSED; not parsed."})
            _store_capture_cache(capture, capture_rows, capture_invalid)
            invalid.extend(capture_invalid)
            continue
        source = capture.get("source")
        product_scope = capture.get("product")
        if source not in DISCOVERY_INDEX_SOURCES or product_scope not in PRODUCTS:
            capture_invalid.append({"captureId": capture.get("captureId"), "source": source, "product": product_scope, "reason": "HTML capture source/product is not in the approved three-provider HTML adapter set."})
            _store_capture_cache(capture, capture_rows, capture_invalid)
            invalid.extend(capture_invalid)
            continue
        url = capture.get("finalUrl") or capture.get("requestedUrl")
        try:
            card_rejections: list[dict[str, Any]] = []
            candidates = parse_capture(source, product_scope, role, body, url, card_rejections)
            page_count += 1
            explicit_no_result = is_explicit_no_result(body)
            has_rejected_draw_identity = any(item.get("drawId") for item in card_rejections)
            for rejected in card_rejections:
                if not (explicit_no_result and not has_rejected_draw_identity and rejected.get("drawId") is None):
                    capture_invalid.append({"captureId": capture.get("captureId"), **rejected})
            if not candidates:
                if not card_rejections and not explicit_no_result:
                    capture_invalid.append({"captureId": capture.get("captureId"), "source": source, "product": product_scope, "reason": "Provider HTML returned no complete result card matching its DOM contract and no explicit no-result marker."})
            for candidate in candidates:
                try:
                    row = build_observation(capture, candidate, body)
                    capture_rows.append(row)
                except ParseError as exc:
                    capture_invalid.append({"captureId": capture.get("captureId"), "source": source, "product": candidate.get("product_id"), "drawId": candidate.get("draw_id"), "reason": str(exc)})
        except Exception as exc:
            import traceback
            frames = traceback.extract_tb(exc.__traceback__)
            origin = frames[-1] if frames else None
            location = f" at {origin.name}:{origin.lineno}" if origin else ""
            capture_invalid.append({"captureId": capture.get("captureId"), "source": source, "product": product_scope, "reason": f"{type(exc).__name__}: {exc}{location}"})
        _store_capture_cache(capture, capture_rows, capture_invalid)
        observations.extend(capture_rows)
        invalid.extend(capture_invalid)

    lotto_slots_by_identity: dict[tuple[str, str, str], set[str]] = defaultdict(set)
    for row in observations:
        if row.source != "VIETVUDANH_GITHUB" and row.product_id == "LOTTO_5_35":
            lotto_slots_by_identity[(row.product_id, row.draw_id, row.draw_date)].add(row.draw_slot)

    # New identities vote only from the latest successful snapshot per product.
    # Older snapshots remain immutable evidence and are parsed/cached only so persisted
    # TRUE receipts can recover the exact original evidence IDs after a dataset update.
    latest_capture_ids = {
        product: capture.get("captureId")
        for product, capture in dataset_captures.items()
    }
    binding_sha256 = _lotto_session_bindings_sha256(lotto_slots_by_identity)
    all_vietvudanh_rows_by_evidence_id: dict[str, ParsedDraw] = {}
    latest_vietvudanh_rows: list[ParsedDraw] = []
    latest_vietvudanh_invalid: list[dict[str, Any]] = []
    vietvudanh_cache_hits = 0
    vietvudanh_snapshots_actually_parsed = 0
    vietvudanh_historical_snapshots_reused = 0

    for capture in sorted(
        dataset_snapshots,
        key=lambda item: (
            str(item.get("retrievedAtUtc", "")),
            str(item.get("captureId", "")),
        ),
    ):
        product = capture["product"]
        is_latest = capture.get("captureId") == latest_capture_ids.get(product)
        body_path = capture.get("bodyPath", "")
        body = bodies.get(body_path)
        if body is None:
            raise ParseError(
                f"VietVuDanh JSONL RAW body is missing from the verified archive: {capture.get('captureId')}"
            )
        if sha256(body) != capture.get("sha256") or len(body) != capture.get("bodyBytes"):
            raise ParseError(
                f"VietVuDanh JSONL RAW body integrity failed for {capture.get('captureId')}"
            )

        cached = _cached_vietvudanh_dataset(capture)
        cached_rows: list[ParsedDraw] = []
        cached_invalid: list[dict[str, Any]] = []
        cached_binding_sha256: str | None = None
        if cached is not None:
            cached_rows, cached_invalid, cached_binding_sha256 = cached
            all_vietvudanh_rows_by_evidence_id.update(
                (row.evidence_record_id, row) for row in cached_rows
            )

        # Historical caches are authoritative for receipt recovery. For the latest
        # Lotto snapshot, a changed HTML session map invalidates only the active vote
        # cache so a newly observed DAY_13/NIGHT_21 row can become eligible.
        cache_is_current_for_vote = (
            cached is not None
            and (
                not is_latest
                or product != "LOTTO_5_35"
                or cached_binding_sha256 == binding_sha256
            )
        )
        if cache_is_current_for_vote:
            parsed_rows, dataset_invalid = cached_rows, cached_invalid
            vietvudanh_cache_hits += 1
            if not is_latest:
                vietvudanh_historical_snapshots_reused += 1
        else:
            parsed_rows, dataset_invalid = _parse_vietvudanh_dataset(
                capture, body, lotto_slots_by_identity
            )
            _store_vietvudanh_dataset_cache(
                capture,
                parsed_rows,
                dataset_invalid,
                binding_sha256 if product == "LOTTO_5_35" else None,
            )
            vietvudanh_snapshots_actually_parsed += 1
            all_vietvudanh_rows_by_evidence_id.update(
                (row.evidence_record_id, row) for row in parsed_rows
            )

        if is_latest:
            dataset_capture_count += 1
            vietvudanh_rows_parsed += len(parsed_rows)
            vietvudanh_lotto_unbound += sum(
                row.get("source") == "VIETVUDANH_GITHUB"
                and row.get("product") == "LOTTO_5_35"
                and row.get("drawId") is not None
                and "session" in row.get("reason", "").lower()
                for row in dataset_invalid
            )
            latest_vietvudanh_rows.extend(parsed_rows)
            latest_vietvudanh_invalid.extend(dataset_invalid)

    # A persisted TRUE receipt must retain the exact source-evidence records that
    # originally established it. A refreshed whole-file JSONL snapshot has a new
    # SHA-256 (and therefore new evidence IDs), even when historical lines are
    # unchanged. Recover those original rows from the append-only RAW snapshots;
    # never substitute a newer snapshot's evidence or re-run the quorum for TRUE.
    true_receipts: dict[str, DrawAudit] = {}
    for receipt_key, receipt in manifest.get("verificationReceipts", {}).items():
        audit = _validate_reconciliation_receipt(receipt_key, receipt)
        if audit.status == "TRUE":
            true_receipts[receipt_key] = audit

    all_evidence_rows_by_id = {
        row.evidence_record_id: row
        for row in observations
    }
    all_evidence_rows_by_id.update(all_vietvudanh_rows_by_evidence_id)

    immutable_true_rows: list[ParsedDraw] = []
    true_product_draw_ids = {
        (audit.product_id, audit.draw_id)
        for audit in true_receipts.values()
    }
    for receipt_key, audit in true_receipts.items():
        receipt = manifest["verificationReceipts"][receipt_key]
        fingerprint = receipt.get("evidenceFingerprint", {})
        for source, evidence_ids in fingerprint.items():
            for evidence_id in evidence_ids:
                row = all_evidence_rows_by_id.get(evidence_id)
                if row is None:
                    raise ParseError(
                        f"Persisted TRUE receipt {receipt_key} cannot recover original evidence {evidence_id}."
                    )
                if (
                    row.source != source
                    or row.product_id != audit.product_id
                    or row.draw_id != audit.draw_id
                    or row.draw_date != audit.draw_date
                    or row.draw_slot != audit.draw_slot
                ):
                    raise ParseError(
                        f"Persisted TRUE receipt {receipt_key} evidence identity/source is inconsistent."
                    )
                immutable_true_rows.append(row)

    current_observations = observations + latest_vietvudanh_rows
    # TRUE receipt identity is product + official Draw ID for both schema-v1
    # and schema-v2. Date/session are metadata only and must not allow a refreshed
    # JSONL snapshot to reintroduce replacement evidence for an immutable TRUE draw.
    observations = [
        row for row in current_observations
        if (row.product_id, row.draw_id) not in true_product_draw_ids
    ] + immutable_true_rows

    invalid.extend(latest_vietvudanh_invalid)
    if true_product_draw_ids:
        invalid = [
            item for item in invalid
            if not (
                item.get("product") in PRODUCTS
                and item.get("drawId") is not None
                and str(item.get("drawId")).isdigit()
                and (item.get("product"), normalize_draw_id(str(item.get("drawId"))))
                    in true_product_draw_ids
            )
        ]

    unique = {row.evidence_record_id: row for row in observations}
    observed_ids_by_product: dict[str, set[str]] = defaultdict(set)
    for row in unique.values():
        observed_ids_by_product[row.product_id].add(row.draw_id)
    for row in invalid:
        product = row.get("product")
        value = row.get("drawId")
        if product in PRODUCTS and value is not None and str(value).isdigit() and int(value) > 0:
            observed_ids_by_product[product].add(normalize_draw_id(str(value)))

    metadata = {
        "rawCaptureCount": len(captures),
        "htmlPagesParsed": page_count,
        "htmlPagesReusedFromParsedCache": cached_page_count,
        "vietvudanhDatasetsParsed": dataset_capture_count,
        "vietvudanhRowsParsed": vietvudanh_rows_parsed,
        "vietvudanhLottoRowsAwaitingIndependentSessionBinding": vietvudanh_lotto_unbound,
        "vietvudanhDatasetsReusedFromParsedCache": vietvudanh_cache_hits,
        "vietvudanhSnapshotsActuallyParsed": vietvudanh_snapshots_actually_parsed,
        "vietvudanhHistoricalSnapshotsReusedForReceiptRecovery": vietvudanh_historical_snapshots_reused,
        "parsedCacheCaptureCount": sum(
            bool(row.get("_parsedCaptureCache")) or bool(row.get("_parsedVietVuDanhCache"))
            for row in captures
        ),
        "observedDrawIdsByProduct": {
            product: sorted(ids, key=int) for product, ids in observed_ids_by_product.items()
        },
    }
    return select_latest_raw_window(list(unique.values()), invalid, metadata)


def parse_raw_archive(path: Path) -> tuple[list[ParsedDraw], list[dict[str, Any]], dict[str, Any]]:
    manifest, bodies = load_raw_archive(path)
    return parse_raw_manifest(manifest, bodies)


def select_latest_raw_window(
    records: list[ParsedDraw],
    invalid: list[dict[str, Any]],
    metadata: dict[str, Any],
    window_size: int = RAW_DRAW_WINDOW_SIZE,
) -> tuple[list[ParsedDraw], list[dict[str, Any]], dict[str, Any]]:
    """Select the latest bounded raw draw set; this is not a continuity/readiness gate."""
    if window_size < 1:
        raise ValueError("Raw draw window size must be positive.")
    observed_by_product: dict[str, set[str]] = defaultdict(set)
    for row in records:
        observed_by_product[row.product_id].add(row.draw_id)
    for item in invalid:
        product = item.get("product")
        draw_id = item.get("drawId")
        if product in PRODUCTS and draw_id is not None and str(draw_id).isdigit() and int(draw_id) > 0:
            observed_by_product[product].add(normalize_draw_id(str(draw_id)))
    selected_ids = {
        product: sorted(ids, key=int, reverse=True)[:window_size]
        for product, ids in observed_by_product.items()
    }
    selected_sets = {product: set(ids) for product, ids in selected_ids.items()}
    selected_records = [
        row for row in records
        if row.draw_id in selected_sets.get(row.product_id, set())
    ]
    selected_invalid = [
        item for item in invalid
        if item.get("product") not in PRODUCTS
        or item.get("drawId") is None
        or str(item.get("drawId")).zfill(5) in selected_sets.get(item.get("product"), set())
    ]
    result_metadata = dict(metadata)
    result_metadata["observedDrawIdsByProduct"] = {
        product: sorted(ids, key=int)
        for product, ids in selected_sets.items()
    }
    result_metadata["rawDrawWindow"] = {
        product: {
            "windowLimit": window_size,
            "drawCount": len(ids),
            "latestDrawId": ids[0] if ids else None,
            "oldestDrawId": ids[-1] if ids else None,
            "contiguousFromLatestDrawCount": latest_contiguous(ids, cap=window_size),
            "missingDrawIds": [
                str(value).zfill(5)
                for value in range(int(ids[0]), int(ids[-1]), -1)
                if str(value).zfill(5) not in selected_sets[product]
            ] if len(ids) > 1 else [],
            "continuityReady": (
                len(ids) == window_size
                and latest_contiguous(ids, cap=window_size) == window_size
            ),
        }
        for product, ids in selected_ids.items()
    }
    result_metadata["rawDrawWindowTotal"] = sum(len(ids) for ids in selected_ids.values())
    result_metadata["oldDrawsExcludedFromActiveWindow"] = sum(
        max(0, len(observed_by_product[product]) - len(ids))
        for product, ids in selected_ids.items()
    )
    return selected_records, selected_invalid, result_metadata


def parse_live_index_fixture_zip(path: Path) -> tuple[list[ParsedDraw], list[DrawAudit], dict[str, Any]]:
    """Parse the 15 SHA-256-verified production-UA index pages used by Android CI."""
    import csv
    expected = {
        (source, product)
        for source in DISCOVERY_INDEX_SOURCES
        for product in PRODUCTS
    }
    observations: list[ParsedDraw] = []
    target_seen: set[tuple[str, str]] = set()
    page_summary: dict[str, int] = {}
    rejected_cards: list[dict[str, Any]] = []
    with zipfile.ZipFile(path, "r") as archive:
        try:
            manifest_text = archive.read("manifest.tsv").decode("utf-8")
        except (KeyError, UnicodeDecodeError) as exc:
            raise ParseError("Live index fixture has no valid manifest.tsv.") from exc
        rows = list(csv.DictReader(manifest_text.splitlines(), delimiter="\t"))
        if len(rows) != 15:
            raise ParseError(f"Live index fixture must contain exactly 15 source/product pages; got {len(rows)}.")
        for item in rows:
            name = item.get("baseTarget", "")
            source = item.get("source", "")
            products = item.get("productIds", "").split(",")
            if len(products) != 1:
                raise ParseError(f"Live index fixture has non-single product mapping: {name}")
            product = products[0]
            key = (source, product)
            if key not in expected or key in target_seen:
                raise ParseError(f"Unexpected or duplicate source/product page: {key}")
            target_seen.add(key)
            body_path = item.get("fixture", "")
            try:
                body = archive.read(body_path)
            except KeyError as exc:
                raise ParseError(f"Live index fixture body is missing: {body_path}") from exc
            if len(body) != int(item.get("bodyBytes", "-1")) or sha256(body) != item.get("sha256"):
                raise ParseError(f"Live index fixture body integrity mismatch: {body_path}")
            if int(item.get("httpStatus", "0")) != 200 or "text/html" not in item.get("contentType", "").lower():
                raise ParseError(f"Live index fixture is not a successful HTML response: {body_path}")
            requested_url = item.get("requestedUrl", "")
            final_url = item.get("finalUrl", "")
            approved_url(source, requested_url)
            approved_url(source, final_url)
            retrieved_at = datetime.fromtimestamp(int(item["retrievedAtEpoch"]), timezone.utc).isoformat().replace("+00:00", "Z")
            capture = {
                "captureId": f"LIVE_FIXTURE:{source}:{product}:{sha256(body)}",
                "source": source, "product": product, "role": "DISCOVERY_INDEX",
                "classification": "UNPARSED_DISCOVERY_INDEX", "parserStatus": "NOT_APPLIED",
                "quorumStatus": "NOT_EVALUATED", "canonicalAdmission": False,
                "requestedUrl": requested_url, "finalUrl": final_url, "httpStatus": 200,
                "retrievedAtUtc": retrieved_at,
                "responseHeaders": {"content-type": item.get("contentType", "text/html")},
                "bodyBytes": len(body), "sha256": sha256(body), "bodyPath": body_path,
            }
            card_rejections: list[dict[str, Any]] = []
            candidates = parse_capture(source, product, "DISCOVERY_INDEX", body, final_url, card_rejections)
            if not candidates and not card_rejections:
                raise ParseError(f"Live index fixture produced no valid result observations: {source}/{product}")
            count = 0
            for candidate in candidates:
                observations.append(build_observation(capture, candidate, body))
                count += 1
            page_summary[f"{source}::{product}"] = count
            rejected_cards.extend({"captureId": capture["captureId"], **item} for item in card_rejections)
    if target_seen != expected:
        raise ParseError(f"Live index fixture source/product coverage mismatch: missing={sorted(expected-target_seen)}")
    audits = verify_reconciliation(observations)
    metadata = {
        "verifiedIndexPages": len(target_seen),
        "parsedObservationsBySourceProduct": page_summary,
        "rejectedCards": rejected_cards,
    }
    return observations, audits, metadata


def cross_source_identity_mismatches(records: list[ParsedDraw]) -> list[dict[str, Any]]:
    """Report same product/date/session/payload carrying different source Draw IDs.

    This is diagnostic only: it never rewrites a source Draw ID or changes the
    existing exact-identity 2-of-4 TRUE/PENDING/CONFLICT decision.
    """
    grouped: dict[tuple[str, str, str, str], dict[str, set[str]]] = defaultdict(
        lambda: defaultdict(set)
    )
    for row in records:
        key = (row.product_id, row.draw_date, row.draw_slot, row.normalized_result)
        grouped[key][row.source].add(row.draw_id)

    mismatches: list[dict[str, Any]] = []
    for (product, day, slot, normalized), by_source in sorted(grouped.items()):
        observed_ids = {draw_id for ids in by_source.values() for draw_id in ids}
        if len(by_source) < 2 or len(observed_ids) < 2:
            continue
        mismatches.append({
            "productId": product,
            "drawDate": day,
            "drawSlot": slot,
            "normalizedResult": normalized,
            "sourceDrawIds": {
                source: sorted(ids, key=int)
                for source, ids in sorted(by_source.items())
            },
            "detail": "Same product/date/session/payload was published with different source Draw IDs. Source IDs are preserved; no automatic remapping is applied.",
        })
    return mismatches


def write_staging(
    records: list[ParsedDraw],
    invalid: list[dict[str, Any]],
    audits: list[DrawAudit],
    metadata: dict[str, Any],
    output_dir: Path,
    now_utc: datetime | None = None,
) -> dict[str, Any]:
    """Write reconciliation diagnostics using only draws whose result time is due.

    Provider pages can expose a future Draw ID before its scheduled result
    publication time. It remains visible in latestObservedDrawId, but cannot
    move the Training/Canonical readiness anchor until its draw slot is due.
    """
    as_of_utc = now_utc or datetime.now(timezone.utc)
    if as_of_utc.tzinfo is None:
        raise ParseError("Readiness evaluation time must include a timezone.")
    as_of_utc = as_of_utc.astimezone(timezone.utc)
    readiness_as_of = as_of_utc.isoformat().replace("+00:00", "Z")
    output_dir.mkdir(parents=True, exist_ok=True)
    evidence_dir = output_dir / "app_files" / "master-raw-lake" / "verified-source-evidence"
    evidence_dir.mkdir(parents=True, exist_ok=True)
    for row in records:
        encoded = encode_evidence_v4(row)
        record_id = sha256(encoded)
        if record_id != row.evidence_record_id:
            raise ParseError("V4 evidence metadata ID changed after serialization.")
        metadata_path = evidence_dir / f"{record_id}.evidence.gz"
        if not metadata_path.exists():
            metadata_path.write_bytes(gzip.compress(encoded, compresslevel=9, mtime=0))

    report_audits = [asdict(a) for a in audits]
    identity_mismatches = cross_source_identity_mismatches(records)
    true_audits = [a for a in audits if a.status == "TRUE"]
    streams: dict[str, Any] = {}
    for scope, (product, slots) in STREAMS.items():
        stream_audits = [
            a for a in audits
            if a.product_id == product and a.draw_slot in slots
        ]
        rows = [a for a in true_audits if a.product_id == product and a.draw_slot in slots]
        true_ids = sorted({a.draw_id for a in rows}, key=int)
        audited_ids = {a.draw_id for a in stream_audits}
        invalid_items = [
            item for item in invalid
            if item.get("product") == product
            and item.get("drawId") is not None
            and str(item["drawId"]).isdigit()
            and int(item["drawId"]) > 0
        ]
        invalid_ids = {str(item["drawId"]).zfill(5) for item in invalid_items}
        parsed_result_ids = {
            str(value).zfill(5)
            for value in metadata.get("observedDrawIdsByProduct", {}).get(product, [])
            if str(value).isdigit() and int(value) > 0
        }
        observed_ids = audited_ids | invalid_ids | parsed_result_ids
        latest_observed_id = max(observed_ids, key=int) if observed_ids else None

        # A valid audit carries the provider-confirmed date and slot, allowing
        # readiness to distinguish a future draw from a due-but-unverified draw.
        due_audits: list[DrawAudit] = []
        future_audits: list[DrawAudit] = []
        for audit in stream_audits:
            available_at = result_available_at_utc(audit.draw_date, audit.draw_slot)
            (due_audits if available_at <= as_of_utc else future_audits).append(audit)

        due_invalid_ids: set[str] = set()
        future_invalid_ids: set[str] = set()
        unclassified_ids = (invalid_ids | parsed_result_ids) - audited_ids
        for item in invalid_items:
            draw_id_value = str(item["drawId"]).zfill(5)
            if draw_id_value in audited_ids:
                continue
            draw_date_value = item.get("drawDate")
            draw_slot_value = item.get("drawSlot")
            if isinstance(draw_date_value, str) and draw_slot_value in slots:
                try:
                    available_at = result_available_at_utc(draw_date_value, draw_slot_value)
                except (ParseError, ValueError):
                    unclassified_ids.add(draw_id_value)
                else:
                    unclassified_ids.discard(draw_id_value)
                    (due_invalid_ids if available_at <= as_of_utc else future_invalid_ids).add(draw_id_value)

        due_ids = {audit.draw_id for audit in due_audits} | due_invalid_ids
        latest_due_id = max(due_ids, key=int) if due_ids else None
        due_true_ids = {
            audit.draw_id for audit in due_audits if audit.status == "TRUE"
        }
        latest_true_id = max(due_true_ids, key=int) if due_true_ids else None
        contiguous_from_latest_due = contiguous_true_from_latest_observed(latest_due_id, true_ids)
        unclassified_latest_ids = sorted(
            (
                draw_id for draw_id in unclassified_ids
                if latest_due_id is None or int(draw_id) > int(latest_due_id)
            ),
            key=int,
        )
        latest_due_audits = [
            audit for audit in due_audits
            if audit.draw_id == latest_due_id
        ] if latest_due_id is not None else []
        latest_due_status = (
            "CONFLICT" if any(a.status == "CONFLICT" for a in latest_due_audits)
            else "TRUE" if any(a.status == "TRUE" for a in latest_due_audits)
            else "PENDING" if latest_due_audits
            else "INVALID" if latest_due_id in due_invalid_ids
            else None
        )
        latest_due_date = latest_due_audits[0].draw_date if latest_due_audits else None
        latest_due_slot = latest_due_audits[0].draw_slot if latest_due_audits else None
        latest_due_available_at = (
            result_available_at_utc(latest_due_date, latest_due_slot)
            if latest_due_date and latest_due_slot else None
        )

        streams[scope] = {
            "trueDrawCount": len(true_ids),
            "latestObservedDrawId": latest_observed_id,
            "latestDueDrawId": latest_due_id,
            "latestDueDrawDate": latest_due_date,
            "latestDueDrawSlot": latest_due_slot,
            "latestDueResultAvailableAtUtc": (
                latest_due_available_at.isoformat().replace("+00:00", "Z")
                if latest_due_available_at else None
            ),
            "latestDueStatus": latest_due_status,
            "latestTrueDrawId": latest_true_id,
            "latestContiguousTrueDrawCount": contiguous_from_latest_due,
            "futureObservedDrawIds": sorted(
                {a.draw_id for a in future_audits} | future_invalid_ids, key=int
            ),
            "unclassifiedLatestObservedDrawIds": unclassified_latest_ids,
            "trainingWindowPreferred": TRAINING_WINDOW_DRAWS,
            "minimumRequired": TRAINING_WINDOW_DRAWS,
            "quorumWindowReady": (
                latest_due_id is not None
                and contiguous_from_latest_due > 0
                and not unclassified_latest_ids
            ),
            "statusCounts": {
                "TRUE": len(rows),
                "PENDING": sum(a.status == "PENDING" for a in stream_audits),
                "CONFLICT": sum(a.status == "CONFLICT" for a in stream_audits),
            },
        }
    report = {
        "schemaVersion": 1,
        "parserVersion": PARSER_VERSION,
        "createdAtUtc": readiness_as_of,
        "readinessAsOfUtc": readiness_as_of,
        "activeSources": sorted(ACTIVE_SOURCES),
        "requiredQuorum": 2,
        "sourceObservations": len(records),
        "distinctDrawIdentities": len(audits),
        "trueIdentities": sum(a.status == "TRUE" for a in audits),
        "pendingIdentities": sum(a.status == "PENDING" for a in audits),
        "conflictIdentities": sum(a.status == "CONFLICT" for a in audits),
        "invalidCaptureOrCardCount": len(invalid),
        "identityMismatchCount": len(identity_mismatches),
        "identityMismatches": identity_mismatches,
        "rawCaptureSummary": metadata,
        "streams": streams,
        "sourceQuorumWindowReady": all(row["quorumWindowReady"] for row in streams.values()),
        "canonicalDatabaseReady": False,
        "dataPoolReady": False,
        "canonicalRowsCreated": 0,
        "canonicalAdmission": "NOT_RUN",
        "trainingEligible": False,
        "notice": "RAW intake is limited to the latest 200 draw IDs per stream per acquisition window. Canonical History retains all 2-of-4 verified TRUE draws append-only; each stream must have at least the latest 161 consecutive TRUE natural Draw IDs. Training/Feature snapshots use exactly those 161 IDs. Lotto 5/35 uses one ALL_SESSIONS stream across DAY_13 and NIGHT_21. OOS is governed independently by frozen forecasts, matured exact targets and the predeclared holdout range, not a blanket 365-day Training gate.",
        "audits": report_audits,
        "invalid": invalid,
    }
    report_path = output_dir / "LOTOSI_SOURCE_RECONCILIATION_REPORT.json"
    report_path.write_text(json.dumps(report, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return report



def add_raw_blobs(records: list[ParsedDraw], manifest: dict[str, Any], bodies: dict[str, bytes], output_dir: Path) -> None:
    evidence_dir = output_dir / "app_files" / "master-raw-lake" / "verified-source-evidence"
    evidence_dir.mkdir(parents=True, exist_ok=True)
    for row in records:
        body = next((bodies.get(c.get("bodyPath", "")) for c in manifest.get("captures", []) if c.get("captureId") == row.capture_id), None)
        if body is None or sha256(body) != row.raw_sha256:
            raise ParseError(f"Cannot resolve verified raw blob for evidence {row.evidence_record_id}.")
        metadata = encode_evidence_v4(row)
        if sha256(metadata) != row.evidence_record_id:
            raise ParseError(f"Cannot rebuild verified evidence metadata {row.evidence_record_id}.")
        metadata_path = evidence_dir / f"{row.evidence_record_id}.evidence.gz"
        if not metadata_path.exists():
            metadata_path.write_bytes(gzip.compress(metadata, compresslevel=9, mtime=0))
        raw_path = evidence_dir / f"{row.raw_sha256}.raw.gz"
        if not raw_path.exists():
            raw_path.write_bytes(gzip.compress(body, compresslevel=9, mtime=0))


def archive_staging(output_dir: Path) -> tuple[Path, dict[str, Any]]:
    temporary_archive = output_dir / ".LOTOSI_SOURCE_RECONCILIATION_STAGING.tmp.zip"
    temporary_archive.unlink(missing_ok=True)
    members = []
    for path in sorted(output_dir.rglob("*")):
        if (
            path.is_file()
            and path not in {temporary_archive}
            and not path.name.endswith(".tmp")
            and path.name != "LOTOSI_SOURCE_RECONCILIATION_MANIFEST.json"
            and not path.name.endswith(".zip")
        ):
            members.append((path.relative_to(output_dir).as_posix(), path))
    with zipfile.ZipFile(temporary_archive, "w") as archive:
        for name, path in members:
            compressed = zipfile.ZIP_STORED if name.endswith(".gz") else zipfile.ZIP_DEFLATED
            archive.write(
                path, name, compress_type=compressed,
                compresslevel=9 if compressed == zipfile.ZIP_DEFLATED else None,
            )
    blob = temporary_archive.read_bytes()
    archive_sha = sha256(blob)
    archive_name = f"LOTOSI_SOURCE_RECONCILIATION_STAGING_{archive_sha[:16]}.zip"
    archive_path = output_dir / archive_name
    if archive_path.exists():
        archive_path.unlink()
    temporary_archive.replace(archive_path)
    report_path = output_dir / "LOTOSI_SOURCE_RECONCILIATION_REPORT.json"
    report = json.loads(report_path.read_text(encoding="utf-8"))
    meta = {
        "schemaVersion": 1,
        "archiveName": archive_path.name,
        "archiveBytes": archive_path.stat().st_size,
        "archiveSha256": archive_sha,
        "createdAtUtc": report.get("createdAtUtc"),
        "sourceCommitSha": report.get("rawCaptureSummary", {}).get("sourceCommitSha"),
        "rawLakeArchiveSha256": report.get("rawCaptureSummary", {}).get("rawLakeArchiveSha256"),
        "parserVersion": report.get("parserVersion"),
        "metadataRecordCount": sum(1 for name, _ in members if name.endswith(".evidence.gz")),
        "rawBlobCount": sum(1 for name, _ in members if name.endswith(".raw.gz")),
        "sourceObservations": report["sourceObservations"],
        "distinctDrawIdentities": report["distinctDrawIdentities"],
        "trueIdentities": report["trueIdentities"],
        "pendingIdentities": report["pendingIdentities"],
        "conflictIdentities": report["conflictIdentities"],
        "invalidCaptureOrCardCount": report["invalidCaptureOrCardCount"],
        "identityMismatchCount": report.get("identityMismatchCount", 0),
        "sourceQuorumWindowReady": report["sourceQuorumWindowReady"],
        "streams": report["streams"],
        "canonicalDatabaseReady": False,
        "dataPoolReady": False,
        "canonicalRowsCreated": 0,
        "canonicalAdmission": "NOT_RUN",
    }
    (output_dir / "LOTOSI_SOURCE_RECONCILIATION_MANIFEST.json").write_text(
        json.dumps(meta, ensure_ascii=False, sort_keys=True, indent=2) + "\n",
        encoding="utf-8",
    )
    return archive_path, meta


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-archive", type=Path)
    parser.add_argument("--live-index-fixtures", type=Path)
    parser.add_argument("--output-dir", type=Path)
    parser.add_argument("--checkpoint-output-dir", type=Path)
    args = parser.parse_args(argv)
    if args.live_index_fixtures is not None:
        records, audits, summary = parse_live_index_fixture_zip(args.live_index_fixtures)
        print(json.dumps({
            "status": "LIVE_INDEX_PARSER_CONTRACT_PASS",
            "verifiedIndexPages": summary["verifiedIndexPages"],
            "sourceObservations": len(records),
            "distinctDrawIdentities": len(audits),
            "trueIdentities": sum(a.status == "TRUE" for a in audits),
            "pendingIdentities": sum(a.status == "PENDING" for a in audits),
            "conflictIdentities": sum(a.status == "CONFLICT" for a in audits),
            "trueIdentityKeys": [
                {"productId": a.product_id, "drawId": a.draw_id, "drawDate": a.draw_date, "drawSlot": a.draw_slot, "agreeingSources": list(a.agreeing_sources)}
                for a in audits if a.status == "TRUE"
            ],
            "parsedObservationsBySourceProduct": summary["parsedObservationsBySourceProduct"],
            "rejectedCards": summary["rejectedCards"],
            "canonicalRowsCreated": 0,
        }, ensure_ascii=False, indent=2))
        return 0
    if args.base_archive is None or args.output_dir is None:
        parser.error("--base-archive and --output-dir are required for production RAW Lake reconciliation.")
    manifest, bodies = load_raw_archive(args.base_archive)
    records, invalid, summary = parse_raw_manifest(manifest, bodies)
    audits, receipt_stats = verify_with_persisted_receipts(records, manifest)
    summary["verificationReceiptStats"] = receipt_stats
    summary["verificationReceiptPolicy"] = (
        "TRUE receipts are immutable; later runs reuse the stored mark and evidence references "
        "without re-running the 2-of-4 comparison."
    )
    summary["sourceCommitSha"] = raw.source_commit_sha()
    summary["rawLakeArchiveSha256"] = sha256(args.base_archive.read_bytes())

    checkpoint_archive_meta = None
    if args.checkpoint_output_dir is not None:
        checkpoint_run = {
            "workflow": "LOTOSI persisted parsed capture cache and 2-of-4 verification receipts",
            "sourceCommit": raw.source_commit_sha(),
            "capturedAtUtc": raw.iso(),
            "captureCount": len(manifest.get("captures", [])),
            "parsedCaptureCacheCount": summary["parsedCacheCaptureCount"],
            "verificationReceiptCount": receipt_stats["receiptCount"],
            "trueReceiptReusedCount": receipt_stats["trueReceiptReusedCount"],
            "identitiesComparedThisRun": receipt_stats["identitiesComparedThisRun"],
            "newTrueReceiptsCreated": receipt_stats["newTrueReceiptsCreated"],
            "canonicalRowsCreated": 0,
            "canonicalAdmission": "NOT_RUN",
            "quorum": "PERSISTED_PER_DRAW_RECEIPT",
        }
        checkpoint_archive, checkpoint_manifest_path, checkpoint_external = raw.write_bundle(
            manifest, bodies, args.checkpoint_output_dir, checkpoint_run
        )
        checkpoint_archive_meta = {
            "archiveName": checkpoint_archive.name,
            "archiveSha256": checkpoint_external["archiveSha256"],
            "archiveBytes": checkpoint_external["archiveBytes"],
            "verificationReceiptCount": checkpoint_external["verificationReceiptCount"],
            "immutableTrueReceiptCount": checkpoint_external["immutableTrueReceiptCount"],
            "parsedCaptureCacheCount": checkpoint_external["parsedCaptureCacheCount"],
        }
        summary["persistedRawLakeCheckpoint"] = checkpoint_archive_meta

    report = write_staging(records, invalid, audits, summary, args.output_dir)
    add_raw_blobs(records, manifest, bodies, args.output_dir)
    archive_path, archive_meta = archive_staging(args.output_dir)
    print(json.dumps({
        "status": "SOURCE_QUORUM_WINDOW_READY_AWAITING_CANONICAL_DB" if report["sourceQuorumWindowReady"] else "SOURCE_RECONCILIATION_INCOMPLETE",
        "sourceQuorumWindowReady": report["sourceQuorumWindowReady"],
        "canonicalDatabaseReady": False,
        "dataPoolReady": False,
        "sourceObservations": report["sourceObservations"],
        "trueIdentities": report["trueIdentities"],
        "pendingIdentities": report["pendingIdentities"],
        "conflictIdentities": report["conflictIdentities"],
        "invalidCaptureOrCardCount": report["invalidCaptureOrCardCount"],
        "streams": report["streams"],
        "canonicalRowsCreated": 0,
        "verificationReceiptStats": receipt_stats,
        "persistedRawLakeCheckpoint": checkpoint_archive_meta,
        **archive_meta,
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ParseError, ValueError, RuntimeError) as exc:
        raise SystemExit(f"SOURCE RECONCILIATION FAILED: {exc}")
