#!/usr/bin/env python3
"""Offline 3-source reconciliation for scheduled Mega, Power and 3D draws.

Research contract only: reads dated raw HTTP captures and manifest hashes.
It does not call the network, write canonical history, or authorize training.
"""
from __future__ import annotations

import hashlib
import json
import re
import sys
import zipfile
from collections import defaultdict
from dataclasses import dataclass
from datetime import date
from pathlib import Path
from typing import Any

from bs4 import BeautifulSoup


@dataclass(frozen=True)
class DrawRecord:
    source: str
    product_id: str
    draw_id: str
    draw_date: str
    payload: dict[str, Any]


EXPECTED = [
    ("MEGA_6_45", "27-11-2026", "01594"),
    ("MEGA_6_45", "29-11-2026", "01595"),
    ("MEGA_6_45", "02-12-2026", "01596"),
    ("POWER_6_55", "28-11-2026", "01430"),
    ("POWER_6_55", "01-12-2026", "01431"),
    ("POWER_6_55", "03-12-2026", "01432"),
    ("MAX_3D", "27-11-2026", "01164"),
    ("MAX_3D", "30-11-2026", "01165"),
    ("MAX_3D", "02-12-2026", "01166"),
    ("MAX_3D_PRO", "28-11-2026", "00811"),
    ("MAX_3D_PRO", "01-12-2026", "00812"),
    ("MAX_3D_PRO", "03-12-2026", "00813"),
]

MN_ROUTES = {
    "MEGA_6_45": ("mega", "vkt-mega"),
    "POWER_6_55": ("power", "vkt-power"),
    "MAX_3D": ("max3d", "vkt-max3d"),
    "MAX_3D_PRO": ("max3dpro", "vkt-max3dpro"),
}
GROUPS = ("SPECIAL", "FIRST", "SECOND", "THIRD")


class AuditError(RuntimeError):
    pass


def norm_text(node: Any) -> str:
    return " ".join(node.get_text(" ", strip=True).split()) if node else ""


def draw_id(value: str) -> str:
    if not value.isdigit():
        raise AuditError(f"Invalid draw ID {value!r}")
    return f"{int(value):05d}"


def iso_date(value: str, separator: str) -> str:
    match = re.search(
        rf"(\d{{1,2}}){re.escape(separator)}(\d{{1,2}}){re.escape(separator)}(\d{{4}})",
        value,
    )
    if not match:
        raise AuditError(f"Draw date not found in {value[:180]!r}")
    d, m, y = (int(x) for x in match.groups())
    try:
        return date(y, m, d).isoformat()
    except ValueError as error:
        raise AuditError(f"Invalid draw date {value!r}") from error


def number_payload(product: str, main: list[str], special: str | None) -> dict[str, Any]:
    expected = 6
    maximum = 45 if product == "MEGA_6_45" else 55
    if len(main) != expected or any(not re.fullmatch(r"\d{2}", x) for x in main):
        raise AuditError(f"{product}: expected six 2-digit main values, got {main!r}")
    if len(set(main)) != 6 or any(not 1 <= int(x) <= maximum for x in main):
        raise AuditError(f"{product}: invalid main numbers {main!r}")
    if product == "MEGA_6_45":
        if special is not None:
            raise AuditError("Mega must not have a special number.")
    else:
        if special is None or not re.fullmatch(r"\d{2}", special):
            raise AuditError(f"{product}: special number missing or malformed.")
        if not 1 <= int(special) <= 55 or special in main:
            raise AuditError(f"{product}: invalid special number {special!r}")
    return {"main": sorted(main, key=int), "special": special}


def three_digit_payload(groups: dict[str, list[str]], context: str) -> dict[str, Any]:
    if set(groups) != set(GROUPS):
        raise AuditError(f"{context}: expected groups {GROUPS}, got {sorted(groups)}")
    expected_lengths = {"SPECIAL": 2, "FIRST": 4, "SECOND": 6, "THIRD": 8}
    normalized = {}
    for group, values in groups.items():
        if len(values) != expected_lengths[group]:
            raise AuditError(f"{context}: {group} expects {expected_lengths[group]} tokens, got {values!r}")
        if any(not re.fullmatch(r"\d{3}", value) for value in values):
            raise AuditError(f"{context}: malformed three-digit token in {group}: {values!r}")
        normalized[group] = sorted(values)
    return {"groups": normalized}


def read_tokens(node: Any, width: int) -> list[str]:
    return re.findall(rf"(?<!\d)\d{{{width}}}(?!\d)", norm_text(node))


def group_from_label(label: str, product: str, source: str) -> str | None:
    label = label.lower().strip()
    if product == "MAX_3D" and source == "XSKT_COM_VN":
        mapping = (
            ("giải nhất", "SPECIAL"),
            ("giải nhì", "FIRST"),
            ("giải ba", "SECOND"),
            ("giải tư", "THIRD"),
        )
    else:
        mapping = (
            ("đặc biệt", "SPECIAL"),
            ("giải đb", "SPECIAL"),
            ("nhất", "FIRST"),
            ("nhì", "SECOND"),
            ("ba", "THIRD"),
        )
    if "phụ đb" in label or "max 3d+" in label or "trùng" in label:
        return None
    for marker, group in mapping:
        if marker in label:
            return group
    return None


def parse_groups_from_table(table: Any, product: str, source: str, context: str) -> dict[str, Any]:
    groups: dict[str, list[str]] = {}
    for row in table.select("tr"):
        cells = row.find_all(["td", "th"], recursive=False)
        if len(cells) < 2:
            continue
        label = norm_text(cells[0])
        group = group_from_label(label, product, source)
        if not group:
            continue
        tokens = read_tokens(cells[1], 3)
        if tokens:
            if group in groups:
                raise AuditError(f"{context}: duplicate group {group}")
            groups[group] = tokens
    return three_digit_payload(groups, context)


def parse_minh_ngoc(product: str, date_key: str, raw: bytes) -> DrawRecord:
    slug, root_class = MN_ROUTES[product]
    soup = BeautifulSoup(raw, "html.parser")
    roots = soup.select(f"article.vk.vk-niemyet.{root_class}")
    if len(roots) != 1:
        raise AuditError(f"Minh Ngọc {product} {date_key}: expected one product article, got {len(roots)}")
    root = roots[0]
    text = norm_text(root)
    id_match = re.search(r"Kỳ vé\s*#(\d+)", text, re.I)
    if not id_match:
        raise AuditError(f"Minh Ngọc {product} {date_key}: draw ID missing")
    actual_date = iso_date(text, "/")
    if actual_date != iso_date(date_key, "-"):
        raise AuditError(f"Minh Ngọc {product}: page date {actual_date} does not match requested {date_key}")

    if product in ("MEGA_6_45", "POWER_6_55"):
        block = root.select_one(".vk-so")
        tokens = read_tokens(block, 2)
        payload = number_payload(product, tokens[:6], tokens[6] if product == "POWER_6_55" and len(tokens) == 7 else None)
        if product == "POWER_6_55" and "số cuối là số đặc biệt" not in text.lower():
            raise AuditError("Minh Ngọc Power: special number label missing")
    else:
        table = root.select_one(".vk-bo")
        if not table:
            raise AuditError(f"Minh Ngọc {product}: prize table missing")
        groups: dict[str, list[str]] = {}
        for row in table.select("tr"):
            heading = row.find("th")
            value = row.find("td")
            if not heading or not value:
                continue
            group = group_from_label(norm_text(heading), product, "MINH_NGOC_NET_VN")
            if group:
                tokens = read_tokens(value, 3)
                if tokens:
                    groups[group] = tokens
        payload = three_digit_payload(groups, f"Minh Ngọc {product} {date_key}")

    return DrawRecord("MINH_NGOC_NET_VN", product, draw_id(id_match.group(1)), actual_date, payload)


def classify_product(text: str) -> str | None:
    normalized = text.lower()
    if "max3d pro" in normalized or "max 3d pro" in normalized:
        return "MAX_3D_PRO"
    if "max 3d" in normalized or "max3d" in normalized:
        return "MAX_3D"
    if "power 6/55" in normalized:
        return "POWER_6_55"
    if "mega 6/45" in normalized:
        return "MEGA_6_45"
    return None


def parse_xskt(product: str, date_key: str, raw: bytes) -> list[DrawRecord]:
    soup = BeautifulSoup(raw, "html.parser")
    records: list[DrawRecord] = []
    for container in soup.select("div.box-ketqua"):
        title = norm_text(container)
        if classify_product(title) != product:
            continue
        actual_date = iso_date(title, "-")
        if actual_date != iso_date(date_key, "-"):
            continue
        table = container.select_one("table.max3d" if product in ("MAX_3D", "MAX_3D_PRO") else "table.result")
        if not table:
            raise AuditError(f"XSKT {product} {date_key}: product table missing")
        meta = table.select_one(".kmt")
        id_match = re.search(r"#(\d+)", norm_text(meta) or norm_text(table))
        if not id_match:
            raise AuditError(f"XSKT {product} {date_key}: draw ID missing")

        if product in ("MEGA_6_45", "POWER_6_55"):
            main = read_tokens(table.select_one("td.megaresult"), 2)
            special = None
            if product == "POWER_6_55":
                special_tokens = read_tokens(table.select_one("tr.jp2 td.megaresult"), 2)
                if len(special_tokens) != 1:
                    raise AuditError("XSKT Power: special-number cell missing")
                special = special_tokens[0].zfill(2)
            payload = number_payload(product, main, special)
        else:
            payload = parse_groups_from_table(table, product, "XSKT_COM_VN", f"XSKT {product} {date_key}")
        records.append(DrawRecord("XSKT_COM_VN", product, draw_id(id_match.group(1)), actual_date, payload))
    if len(records) > 1:
        raise AuditError(f"XSKT {product} {date_key}: duplicate product blocks")
    return records


def parse_minh_chinh(product: str, date_key: str, raw: bytes) -> list[DrawRecord]:
    soup = BeautifulSoup(raw, "html.parser")
    records: list[DrawRecord] = []
    for content in soup.select("div.content_vl"):
        parent = content.parent
        title_node = parent.select_one(".title") if parent else None
        title = norm_text(title_node)
        if classify_product(title) != product:
            continue
        metadata = norm_text(content.select_one(".ngay"))
        id_match = re.search(r"kỳ\s*#?(\d+)", metadata, re.I)
        if not id_match:
            raise AuditError(f"Minh Chính {product} {date_key}: draw ID missing")
        actual_date = iso_date(metadata, "/")
        if actual_date != iso_date(date_key, "-"):
            continue

        if product in ("MEGA_6_45", "POWER_6_55"):
            if product == "MEGA_6_45":
                main = [
                    node.get_text(strip=True)
                    for node in content.select(".box_ketqua span.ball_mega")
                    if re.fullmatch(r"\d{2}", node.get_text(strip=True))
                ][:6]
                payload = number_payload(product, main, None)
            else:
                main = [
                    node.get_text(strip=True)
                    for node in content.select(".box_ketqua span.ball_power")
                    if re.fullmatch(r"\d{2}", node.get_text(strip=True))
                ][:6]
                special = [
                    node.get_text(strip=True)
                    for node in content.select(".box_ketqua span.ball_power2")
                    if re.fullmatch(r"\d{2}", node.get_text(strip=True))
                ]
                if len(special) != 1:
                    raise AuditError("Minh Chính Power: special-number token missing")
                payload = number_payload(product, main, special[0])
        else:
            table = content.select_one("table.table_max3d")
            if not table:
                raise AuditError(f"Minh Chính {product} {date_key}: prize table missing")
            payload = parse_groups_from_table(
                table, product, "MINH_CHINH", f"Minh Chính {product} {date_key}"
            )

        records.append(DrawRecord("MINH_CHINH", product, draw_id(id_match.group(1)), actual_date, payload))
    if len(records) > 1:
        raise AuditError(f"Minh Chính {product} {date_key}: duplicate product blocks")
    return records


def verify_manifest(archive: zipfile.ZipFile) -> dict[str, Any]:
    try:
        manifest = json.loads(archive.read("manifest.json"))
    except (KeyError, json.JSONDecodeError) as error:
        raise AuditError("Capture manifest missing or invalid") from error
    seen: set[str] = set()
    for item in manifest.get("items", []):
        filename = item.get("bodyFile")
        if not filename or filename in seen:
            raise AuditError(f"Missing or duplicate manifest body file: {filename}")
        seen.add(filename)
        body = archive.read(filename)
        if len(body) != item.get("bodyBytes") or hashlib.sha256(body).hexdigest() != item.get("sha256"):
            raise AuditError(f"Raw body SHA-256/byte-count mismatch: {filename}")
        if item.get("httpStatus") != 200 or "text/html" not in item.get("contentType", "").lower():
            raise AuditError(f"Raw response not HTTP 200 HTML: {filename}")
    return manifest


def run(path: Path) -> list[str]:
    with zipfile.ZipFile(path) as archive:
        manifest = verify_manifest(archive)
        files = set(archive.namelist())
        results: list[str] = []

        for product, date_key, expected_id in EXPECTED:
            mn_slug, _ = MN_ROUTES[product]
            mn_file = f"minhngoc_{mn_slug}_{date_key}.response"
            xskt_day = date_key.split("-")
            xskt_file = f"xskt_daily_{int(xskt_day[0])}-{int(xskt_day[1])}-{xskt_day[2]}.response"
            mc_file = f"minhchinh_daily_{date_key}.response"
            for filename in (mn_file, xskt_file, mc_file):
                if filename not in files:
                    raise AuditError(f"Required historical product capture missing: {filename}")

            expected_date = iso_date(date_key, "-")
            records: list[DrawRecord] = [
                parse_minh_ngoc(product, date_key, archive.read(mn_file))
            ]
            records += parse_xskt(product, date_key, archive.read(xskt_file))
            records += parse_minh_chinh(product, date_key, archive.read(mc_file))

            if records[0].draw_id != expected_id or records[0].draw_date != expected_date:
                raise AuditError(
                    f"{product} {date_key}: Minh Ngọc identity drift; expected #{expected_id}, "
                    f"got #{records[0].draw_id} on {records[0].draw_date}"
                )

            matching: dict[str, DrawRecord] = {}
            mismatched: list[str] = []
            for record in records:
                if record.draw_date != expected_date or record.draw_id != expected_id:
                    mismatched.append(record.source)
                    continue
                if record.source in matching:
                    raise AuditError(f"Duplicate source observation for {product} {date_key}: {record.source}")
                matching[record.source] = record

            payload_groups: dict[str, list[str]] = defaultdict(list)
            for source, record in matching.items():
                key = json.dumps(record.payload, sort_keys=True, ensure_ascii=False)
                payload_groups[key].append(source)
            quorum = max(payload_groups.values(), key=len) if payload_groups else []
            if len(quorum) < 2:
                detail = {
                    source: record.payload for source, record in matching.items()
                }
                raise AuditError(
                    f"No exact 2-of-3 payload quorum for {product} #{expected_id} {date_key}; "
                    f"matching={sorted(matching)} mismatched={mismatched} payloads={detail}"
                )
            winning_key = next(key for key, sources in payload_groups.items() if len(sources) == len(quorum))
            dissenting = sorted(set(matching) - set(quorum))
            results.append(
                f"TRUE {product} #{expected_id} {date_key} agreeing={','.join(sorted(quorum))} "
                f"dissenting={','.join(dissenting) or '-'} missing_or_mismatched={','.join(sorted(set(mismatched) | (set({'XSKT_COM_VN','MINH_CHINH','MINH_NGOC_NET_VN'}) - set(matching)))) or '-'}"
            )

        if len(results) != len(EXPECTED):
            raise AuditError(f"Expected {len(EXPECTED)} draw identities, audited {len(results)}")
        return results


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Pass the historical capture ZIP path.")
    try:
        output = run(Path(sys.argv[1]))
        print(f"PASS: {len(output)} historical product identities reached exact 2-of-3 payload quorum.")
        for line in output:
            print(line)
        print("Research-only reconciliation. No canonical-history write or AI-training admission.")
    except (AuditError, KeyError, zipfile.BadZipFile) as error:
        raise SystemExit(f"HISTORICAL PRODUCT AUDIT FAILED: {error}")
