#!/usr/bin/env python3
"""Offline-only candidate parser and quorum audit for one approved-provider capture.

This tool is for DOM research. It performs no network requests, canonical-history
writes, app ingestion, or AI-training actions. A TRUE result means source quorum
only; it does not mean the record is admitted to training.

Requires beautifulsoup4. Input must be an archive produced by the raw-capture
workflow, including manifest.json and the exact captured response bodies.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import zipfile
from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import urlsplit

from bs4 import BeautifulSoup

ACTIVE_SOURCES = {"XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN"}
MINH_NGOC_PAGES = {
    "minhngoc_mega.response": ("MEGA_6_45", "vkt-mega"),
    "minhngoc_power.response": ("POWER_6_55", "vkt-power"),
    "minhngoc_lotto535.response": ("LOTTO_5_35", "vkt-lotto"),
    "minhngoc_max3d.response": ("MAX_3D", "vkt-max3d"),
    "minhngoc_max3dpro.response": ("MAX_3D_PRO", "vkt-max3dpro"),
}
EXPECTED_CANDIDATE_KEYS = {
    ("MAX_3D", "01166", "2026-12-02", "EVENING"),
}
EXPECTED_DRAW_KEYS = {
    ("MEGA_6_45", "01596", "2026-12-02", "EVENING"),
    ("POWER_6_55", "01432", "2026-12-03", "EVENING"),
    ("LOTTO_5_35", "01045", "2026-12-03", "DAY_13"),
    ("LOTTO_5_35", "01046", "2026-12-03", "NIGHT_21"),
    ("MAX_3D", "01166", "2026-12-02", "EVENING"),
    ("MAX_3D_PRO", "00813", "2026-12-03", "EVENING"),
}


class CaptureAuditError(RuntimeError):
    """Raised when raw evidence or an observed DOM contract is invalid."""


@dataclass(frozen=True)
class SourceDraw:
    source: str
    product_id: str
    draw_id: str
    draw_date: str
    draw_slot: str
    result: dict[str, Any]
    normalization_notes: tuple[str, ...] = ()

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
    observed_sources: tuple[str, ...]
    result: dict[str, Any] | None


def compact_text(node: Any) -> str:
    return " ".join(node.get_text(" ", strip=True).split()) if node else ""


def canonical_draw_id(value: str) -> str:
    if not value.isdigit():
        raise CaptureAuditError(f"Non-numeric draw ID: {value!r}")
    # Some providers omit leading zeroes. Normalize only the draw identifier;
    # three-digit result tokens are never converted to integers.
    return f"{int(value):05d}"


def parse_date(value: str, separator: str) -> str:
    match = re.search(
        rf"(\d{{1,2}}){re.escape(separator)}(\d{{1,2}}){re.escape(separator)}(\d{{4}})",
        value,
    )
    if not match:
        raise CaptureAuditError(f"Draw date missing or ambiguous in: {value[:220]!r}")
    day, month, year = (int(part) for part in match.groups())
    try:
        from datetime import date
        return date(year, month, day).isoformat()
    except ValueError as error:
        raise CaptureAuditError(f"Invalid draw date in: {value[:220]!r}") from error


def number_result(product_id: str, tokens: list[str]) -> dict[str, Any]:
    expected = {
        "MEGA_6_45": (6, False),
        "POWER_6_55": (7, True),
        "LOTTO_5_35": (6, True),
    }
    count, has_special = expected[product_id]
    if len(tokens) != count or any(not re.fullmatch(r"\d{2}", token) for token in tokens):
        raise CaptureAuditError(
            f"{product_id} expected {count} exact two-digit tokens; observed {tokens!r}"
        )
    main = tokens[:-1] if has_special else tokens
    special = tokens[-1] if has_special else None
    if len(main) != len(set(main)):
        raise CaptureAuditError(f"{product_id} contains duplicate main numbers.")
    return {"main": sorted(main, key=int), "special": special}


def normalize_three_digit_groups(groups: dict[str, list[str]], context: str) -> dict[str, Any]:
    required = {"SPECIAL", "FIRST", "SECOND", "THIRD"}
    if set(groups) != required:
        raise CaptureAuditError(f"{context}: expected groups {sorted(required)}, got {sorted(groups)}")
    for label, values in groups.items():
        if not values or any(not re.fullmatch(r"\d{3}", token) for token in values):
            raise CaptureAuditError(f"{context}: malformed 3-digit group {label}: {values!r}")
    return {"groups": groups}


def parse_minh_ngoc(filename: str, raw: bytes) -> SourceDraw:
    product_id, product_class = MINH_NGOC_PAGES[filename]
    soup = BeautifulSoup(raw, "html.parser")
    roots = soup.select(f"article.vk.vk-niemyet.vk-tt.{product_class}")
    if len(roots) != 1:
        raise CaptureAuditError(f"{filename}: expected one scoped product article; got {len(roots)}")
    root = roots[0]
    text = compact_text(root)
    draw_match = re.search(r"Kỳ vé\s*#(\d+)", text, re.IGNORECASE)
    if not draw_match:
        raise CaptureAuditError(f"{filename}: draw ID missing from scoped article.")
    draw_id = canonical_draw_id(draw_match.group(1))
    draw_date = parse_date(text, "/")

    if product_id == "LOTTO_5_35":
        time_match = re.search(r"kỳ\s*(13:00|21:00)", text, re.IGNORECASE)
        if not time_match:
            raise CaptureAuditError("Minh Ngọc Lotto: explicit 13:00/21:00 slot is required.")
        draw_slot = "DAY_13" if time_match.group(1) == "13:00" else "NIGHT_21"
    else:
        draw_slot = "EVENING"

    if product_id in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}:
        block = root.select_one(".vk-so")
        tokens = re.findall(r"(?<!\d)\d{2}(?!\d)", compact_text(block))
        result = number_result(product_id, tokens)
        if product_id in {"POWER_6_55", "LOTTO_5_35"} and "số cuối là số đặc biệt" not in text.lower():
            raise CaptureAuditError(f"{filename}: special-number label is missing.")
    else:
        table = root.select_one(".vk-bo")
        if not table:
            raise CaptureAuditError(f"{filename}: prize-group table is missing.")
        groups: dict[str, list[str]] = {}
        for row in table.select("tr"):
            heading, value_cell = row.find("th"), row.find("td")
            if not heading or not value_cell:
                continue
            label = compact_text(heading).lower()
            group = {
                "đặc biệt": "SPECIAL",
                "nhất": "FIRST",
                "nhì": "SECOND",
                "ba": "THIRD",
            }.get(label)
            if not group:
                raise CaptureAuditError(f"{filename}: unexpected prize-group label {label!r}")
            values = [item.get("data") or item.get_text(strip=True) for item in value_cell.select("span.kq")]
            groups[group] = values
        result = normalize_three_digit_groups(groups, filename)

    return SourceDraw("MINH_NGOC_NET_VN", product_id, draw_id, draw_date, draw_slot, result)


def parse_xskt(raw: bytes) -> list[SourceDraw]:
    soup = BeautifulSoup(raw, "html.parser")
    records: list[SourceDraw] = []
    # Bind each table to its nearest draw container. A page-level ancestor can
    # contain multiple products and must never scope more than one draw.
    for table in soup.select("table.result, table.max3d"):
        container = table.find_parent("div", class_="box-ketqua")
        if not container:
            continue
        context = compact_text(container)
        if "Max 4D" in context or "MAX 4D" in compact_text(table).upper():
            continue
        draw_date = parse_date(context, "-")

        if "Lotto 13h" in context:
            product_id, draw_slot = "LOTTO_5_35", "DAY_13"
        elif "Lotto 21h" in context:
            product_id, draw_slot = "LOTTO_5_35", "NIGHT_21"
        elif "Power ngày" in context:
            product_id, draw_slot = "POWER_6_55", "EVENING"
        elif "Mega ngày" in context:
            product_id, draw_slot = "MEGA_6_45", "EVENING"
        elif re.search(r"Max\s*3D\s*Pro ngày", context, re.IGNORECASE):
            product_id, draw_slot = "MAX_3D_PRO", "EVENING"
        elif re.search(r"Max\s*3D ngày", context, re.IGNORECASE):
            product_id, draw_slot = "MAX_3D", "EVENING"
        else:
            continue

        identity_node = table.select_one(".kmt")
        identity_match = re.search(r"#(\d+)", compact_text(identity_node) or compact_text(table))
        if not identity_match:
            raise CaptureAuditError(f"XSKT {product_id}: draw ID is missing from selected table.")
        draw_id = canonical_draw_id(identity_match.group(1))

        if product_id in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}:
            result_cell = table.select_one("td.megaresult")
            tokens = re.findall(r"(?<!\d)\d{2}(?!\d)", compact_text(result_cell))
            if product_id == "POWER_6_55":
                special_cell = table.select_one("tr.jp2 td.megaresult")
                special_tokens = re.findall(r"(?<!\d)\d{1,2}(?!\d)", compact_text(special_cell))
                if len(special_tokens) != 1:
                    raise CaptureAuditError("XSKT Power: expected one separately labelled special number.")
                tokens.append(special_tokens[0].zfill(2))
            result = number_result(product_id, tokens)
            normalization_notes = ()
        else:
            groups: dict[str, list[str]] = {}
            for row in table.select("tr"):
                cells = row.find_all("td", recursive=False)
                if len(cells) < 2:
                    continue
                label = compact_text(cells[0]).lower()
                # These are derived award conditions, not additional draw-result groups.
                if label.startswith("max 3d+"):
                    continue
                if product_id == "MAX_3D":
                    group = next((name for marker, name in (
                        ("giải nhất", "SPECIAL"), ("giải nhì", "FIRST"),
                        ("giải ba", "SECOND"), ("giải tư", "THIRD"),
                    ) if marker in label), None)
                else:
                    group = next((name for marker, name in (
                        ("giải đb", "SPECIAL"), ("giải nhất", "FIRST"),
                        ("giải nhì", "SECOND"), ("giải ba", "THIRD"),
                    ) if marker in label), None)
                    if label.startswith("g. phụ đb"):
                        continue
                if not group:
                    continue
                values = re.findall(r"(?<!\d)\d{3}(?!\d)", compact_text(cells[1]))
                if values:
                    groups[group] = values
            result = normalize_three_digit_groups(groups, f"XSKT {product_id}")
            normalization_notes = (
                ("XSKT Max 3D prize-label mapping is provisional and needs multi-draw validation.",)
                if product_id == "MAX_3D" else ()
            )

        records.append(SourceDraw(
            "XSKT_COM_VN", product_id, draw_id, draw_date, draw_slot, result,
            normalization_notes=normalization_notes,
        ))
    return records


def parse_minh_chinh(raw: bytes) -> list[SourceDraw]:
    soup = BeautifulSoup(raw, "html.parser")
    records: list[SourceDraw] = []
    for content in soup.select("div.content_vl"):
        parent = content.parent
        title_node = parent.select_one(".title") if parent else None
        title = compact_text(title_node)
        metadata = compact_text(content.select_one(".ngay"))
        draw_match = re.search(r"kỳ\s*#?(\d+)", metadata, re.IGNORECASE)
        date_match = re.search(r"\d{1,2}/\d{1,2}/\d{4}", metadata)
        if not title or not draw_match or not date_match:
            continue
        draw_id = canonical_draw_id(draw_match.group(1))
        draw_date = parse_date(metadata, "/")

        if "Lotto 5/35" in title:
            product_id = "LOTTO_5_35"
            time_match = re.search(r"(13:00|21:00)", metadata)
            if not time_match:
                raise CaptureAuditError("Minh Chính Lotto: explicit 13:00/21:00 slot is required.")
            draw_slot = "DAY_13" if time_match.group(1) == "13:00" else "NIGHT_21"
            token_nodes = content.select("span.ball_lotto, span.ball_lotto_2")
            tokens = [node.get_text(strip=True) for node in token_nodes if re.fullmatch(r"\d{2}", node.get_text(strip=True))][:6]
            result = number_result(product_id, tokens)
        elif "Power 6/55" in title:
            product_id, draw_slot = "POWER_6_55", "EVENING"
            token_nodes = content.select("span.ball_power, span.ball_power2")
            tokens = [node.get_text(strip=True) for node in token_nodes if re.fullmatch(r"\d{2}", node.get_text(strip=True))][:7]
            result = number_result(product_id, tokens)
        elif "Max3D Pro" in title:
            product_id, draw_slot = "MAX_3D_PRO", "EVENING"
            table = content.select_one("table.table_max3d")
            if not table:
                raise CaptureAuditError("Minh Chính Max 3D Pro: prize-group table is missing.")
            groups: dict[str, list[str]] = {}
            for row in table.select("tbody tr"):
                cells = row.find_all("td", recursive=False)
                if len(cells) < 2:
                    continue
                label = compact_text(cells[0]).lower()
                group = next((name for marker, name in (
                    ("đặc biệt", "SPECIAL"), ("giải nhất", "FIRST"),
                    ("giải nhì", "SECOND"), ("giải ba", "THIRD"),
                ) if marker in label), None)
                if not group:
                    continue
                values = [node.get_text(strip=True) for node in cells[1].select("div") if re.fullmatch(r"\d{3}", node.get_text(strip=True))]
                if values:
                    groups[group] = values
            result = normalize_three_digit_groups(groups, "Minh Chính Max 3D Pro")
        else:
            continue

        records.append(SourceDraw("MINH_CHINH", product_id, draw_id, draw_date, draw_slot, result))
    return records


def verify_manifest(archive: zipfile.ZipFile) -> dict[str, Any]:
    try:
        manifest = json.loads(archive.read("manifest.json"))
    except (KeyError, json.JSONDecodeError) as error:
        raise CaptureAuditError("Raw capture manifest is absent or malformed.") from error
    items = manifest.get("items")
    if not isinstance(items, list) or not items:
        raise CaptureAuditError("Raw capture manifest contains no items.")

    allowed_hosts = {
        "xskt_aggregate.response": {"xskt.com.vn"},
        "minhchinh_daily.response": {"minhchinh.com"},
        **{filename: {"xosominhngoc.net.vn"} for filename in MINH_NGOC_PAGES},
    }
    found: set[str] = set()
    for item in items:
        filename = item.get("bodyFile")
        if not filename:
            raise CaptureAuditError(f"Capture item has no raw body: {item.get('name')}")
        if filename not in allowed_hosts or filename in found:
            raise CaptureAuditError(f"Unexpected or duplicate capture body: {filename}")
        found.add(filename)
        try:
            body = archive.read(filename)
        except KeyError as error:
            raise CaptureAuditError(f"Manifest body is missing: {filename}") from error
        digest = hashlib.sha256(body).hexdigest()
        if len(body) != item.get("bodyBytes") or digest != item.get("sha256"):
            raise CaptureAuditError(f"Raw response integrity mismatch: {filename}")
        if item.get("httpStatus") != 200:
            raise CaptureAuditError(f"Raw response was not HTTP 200: {filename}")
        if "text/html" not in item.get("contentType", "").lower():
            raise CaptureAuditError(f"Raw response is not HTML: {filename}")
        for url_field in ("requestedUrl", "finalUrl"):
            parsed = urlsplit(item.get(url_field, ""))
            host = (parsed.hostname or "").lower()
            expected = allowed_hosts[filename]
            host_allowed = any(host == domain or host.endswith("." + domain) for domain in expected)
            if parsed.scheme.lower() != "https" or not host_allowed or parsed.username or parsed.password or parsed.port not in (None, 443):
                raise CaptureAuditError(f"Unapproved {url_field} provenance for {filename}.")
    if found != set(allowed_hosts):
        raise CaptureAuditError(f"Capture coverage mismatch. Missing={sorted(set(allowed_hosts)-found)}")
    return manifest


def audit_records(records: list[SourceDraw]) -> list[DrawAudit]:
    by_key: dict[tuple[str, str, str, str], list[SourceDraw]] = defaultdict(list)
    for record in records:
        if record.source not in ACTIVE_SOURCES:
            raise CaptureAuditError(f"Inactive source found in capture: {record.source}")
        by_key[record.key].append(record)

    audits: list[DrawAudit] = []
    for key in sorted(by_key):
        rows = by_key[key]
        by_source: dict[str, list[SourceDraw]] = defaultdict(list)
        for row in rows:
            by_source[row.source].append(row)
        if any(len(source_rows) != 1 for source_rows in by_source.values()):
            raise CaptureAuditError(f"Duplicate observation from one provider for draw {key}.")
        value_groups: dict[str, list[str]] = defaultdict(list)
        result_lookup: dict[str, dict[str, Any]] = {}
        for source, source_rows in by_source.items():
            encoded = json.dumps(source_rows[0].result, sort_keys=True, ensure_ascii=False)
            value_groups[encoded].append(source)
            result_lookup[encoded] = source_rows[0].result
        quorum = max(value_groups.values(), key=len)
        if len(quorum) >= 2:
            agreeing_payload_key = next(value for value, sources in value_groups.items() if len(sources) == len(quorum))
            agreeing_rows = [
                row for row in rows
                if json.dumps(row.result, sort_keys=True, ensure_ascii=False) == agreeing_payload_key
            ]
            agreeing = tuple(sorted(quorum))
            dissenting = tuple(sorted(set(by_source) - set(agreeing)))
            status = "CANDIDATE" if any(row.normalization_notes for row in agreeing_rows) else "TRUE"
            result = result_lookup[agreeing_payload_key]
        elif len(by_source) >= 2:
            agreeing, dissenting, status, result = (), tuple(sorted(by_source)), "CONFLICT", None
        else:
            agreeing, dissenting, status, result = (), (), "PENDING", None
        audits.append(DrawAudit(*key, status, agreeing, dissenting, tuple(sorted(by_source)), result))
    return audits


def analyze_archive(path: str | Path) -> tuple[list[SourceDraw], list[DrawAudit]]:
    try:
        archive = zipfile.ZipFile(path)
    except (OSError, zipfile.BadZipFile) as error:
        raise CaptureAuditError(f"Cannot open raw capture archive: {path}") from error
    with archive:
        verify_manifest(archive)
        records: list[SourceDraw] = []
        for filename in MINH_NGOC_PAGES:
            try:
                records.append(parse_minh_ngoc(filename, archive.read(filename)))
            except KeyError as error:
                raise CaptureAuditError(f"Required Minh Ngọc capture missing: {filename}") from error
        try:
            records.extend(parse_xskt(archive.read("xskt_aggregate.response")))
            records.extend(parse_minh_chinh(archive.read("minhchinh_daily.response")))
        except KeyError as error:
            raise CaptureAuditError(f"Required provider aggregate capture missing: {error}") from error
    return records, audit_records(records)


def validate_reference_capture(audits: list[DrawAudit]) -> None:
    found = {(a.product_id, a.draw_id, a.draw_date, a.draw_slot) for a in audits}
    if found != EXPECTED_DRAW_KEYS:
        raise CaptureAuditError(
            f"Draw identity coverage drift. Missing={sorted(EXPECTED_DRAW_KEYS-found)}; "
            f"unexpected={sorted(found-EXPECTED_DRAW_KEYS)}"
        )
    actual_candidates = {
        (a.product_id, a.draw_id, a.draw_date, a.draw_slot)
        for a in audits if a.status == "CANDIDATE"
    }
    if actual_candidates != EXPECTED_CANDIDATE_KEYS:
        raise CaptureAuditError(
            f"Candidate normalization-review scope drift. Expected={sorted(EXPECTED_CANDIDATE_KEYS)}; "
            f"observed={sorted(actual_candidates)}"
        )
    failed = [audit for audit in audits if audit.status not in {"TRUE", "CANDIDATE"}]
    if failed:
        detail = [
            (a.product_id, a.draw_id, a.draw_slot, a.status, a.observed_sources, a.dissenting_sources)
            for a in failed
        ]
        raise CaptureAuditError(f"Reference capture did not reach source quorum: {detail}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("capture_zip", type=Path)
    args = parser.parse_args()
    records, audits = analyze_archive(args.capture_zip)
    validate_reference_capture(audits)
    true_count = sum(a.status == "TRUE" for a in audits)
    candidate_count = sum(a.status == "CANDIDATE" for a in audits)
    print(f"PASS: {len(records)} source observations; {true_count} exact-draw identities TRUE and {candidate_count} candidate pending label-map validation.")
    print("Source quorum only. No canonical history write or AI-training admission was performed.")
    for audit in audits:
        print(
            f"{audit.status} {audit.product_id} #{audit.draw_id} {audit.draw_date} {audit.draw_slot} "
            f"agreeing={','.join(audit.agreeing_sources)} dissenting={','.join(audit.dissenting_sources) or '-'}"
        )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except CaptureAuditError as error:
        raise SystemExit(f"CAPTURE AUDIT FAILED: {error}")
