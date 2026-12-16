#!/usr/bin/env python3
"""Strict offline parser for vietvudanh/vietlott-data NDJSON records.

This module preserves provider-issued Draw IDs and never invents a Lotto
5/35 session: the published JSONL schema has date/id/result/process_time but
does not identify the 13:00 versus 21:00 draw slot.
"""
from __future__ import annotations

import json
import re
from dataclasses import dataclass
from datetime import date
from typing import Any

SOURCE_ID = "VIETVUDANH_GITHUB"
PRODUCT_FILES = {
    "MEGA_6_45": "power645.jsonl",
    "POWER_6_55": "power655.jsonl",
    "LOTTO_5_35": "power535.jsonl",
    "MAX_3D": "3d.jsonl",
    "MAX_3D_PRO": "3d_pro.jsonl",
}
GROUP_ALIASES = {
    "SPECIAL": {"giải đặc biệt", "giai dac biet", "special"},
    "FIRST": {"giải nhất", "giai nhat", "first"},
    "SECOND": {"giải nhì", "giai nhi", "second"},
    "THIRD": {"giải ba", "giai ba", "third"},
}
GROUP_COUNTS = {"SPECIAL": 2, "FIRST": 4, "SECOND": 6, "THIRD": 8}


class VietVuDanhParseError(ValueError):
    pass


@dataclass(frozen=True)
class VietVuDanhRecord:
    source: str
    product_id: str
    draw_id: str
    draw_date: str
    draw_slot: str | None
    payload_kind: str
    payload: dict[str, Any]
    normalized_result: str
    raw_line: bytes


def _draw_id(value: Any) -> str:
    text = str(value).strip()
    if not re.fullmatch(r"[0-9]+", text) or int(text) <= 0:
        raise VietVuDanhParseError(f"Invalid provider Draw ID: {value!r}")
    return text.zfill(5)


def _date(value: Any) -> str:
    try:
        return date.fromisoformat(str(value)).isoformat()
    except (TypeError, ValueError) as exc:
        raise VietVuDanhParseError(f"Invalid ISO draw date: {value!r}") from exc


def _number_payload(product: str, result: Any) -> dict[str, Any]:
    if not isinstance(result, list):
        raise VietVuDanhParseError(f"{product}: result must be a JSON array")
    if product == "POWER_6_55":
        if len(result) not in (6, 7) or any(type(value) is not int for value in result):
            raise VietVuDanhParseError("POWER_6_55: expected six main numbers; optional seventh special number")
        count, maximum = 6, 55
        has_special = len(result) == 7
    else:
        count, maximum, has_special = {
            "MEGA_6_45": (6, 45, False),
            "LOTTO_5_35": (6, 35, True),
        }[product]
        if len(result) != count or any(type(value) is not int for value in result):
            raise VietVuDanhParseError(f"{product}: expected exactly {count} integer result values")
    main = result[:6] if product == "POWER_6_55" and has_special else (result[:count - 1] if has_special else result)
    special = result[6] if product == "POWER_6_55" and has_special else (result[-1] if has_special else None)
    if len(set(main)) != len(main) or any(not 1 <= n <= maximum for n in main):
        raise VietVuDanhParseError(f"{product}: invalid main-number values")
    if main != sorted(main):
        raise VietVuDanhParseError(f"{product}: main numbers are not sorted")
    if special is not None and not 1 <= special <= (12 if product == "LOTTO_5_35" else 55):
        raise VietVuDanhParseError(f"{product}: invalid special number")
    return {
        "mainNumbers": [str(n).zfill(2) for n in main],
        "specialNumber": str(special).zfill(2) if special is not None else None,
    }


def _three_digit_payload(result: Any) -> dict[str, Any]:
    if not isinstance(result, dict):
        raise VietVuDanhParseError("3D result must be an object of prize groups")
    normalized_keys = {str(key).strip().lower(): value for key, value in result.items()}
    payload: dict[str, list[str]] = {}
    for canonical, aliases in GROUP_ALIASES.items():
        matches = [value for key, value in normalized_keys.items() if key in aliases]
        if len(matches) != 1 or not isinstance(matches[0], list):
            raise VietVuDanhParseError(f"3D result missing or duplicating prize group {canonical}")
        values = matches[0]
        if len(values) != GROUP_COUNTS[canonical]:
            raise VietVuDanhParseError(f"3D group {canonical} must contain {GROUP_COUNTS[canonical]} lots")
        tokens = []
        for value in values:
            token = str(value)
            if not re.fullmatch(r"[0-9]{3}", token):
                raise VietVuDanhParseError(f"Invalid 3-digit lot in {canonical}: {value!r}")
            tokens.append(token)
        payload[canonical] = sorted(tokens)
    if len(normalized_keys) != 4:
        raise VietVuDanhParseError("3D result contains unknown or extra prize groups")
    return payload


def parse_jsonl(data: bytes, product_id: str) -> list[VietVuDanhRecord]:
    """Parse one complete provider JSONL dataset without assigning Canonical TRUE."""
    if product_id not in PRODUCT_FILES:
        raise VietVuDanhParseError(f"Unsupported product: {product_id}")
    try:
        text = data.decode("utf-8-sig")
    except UnicodeDecodeError as exc:
        raise VietVuDanhParseError("Dataset is not valid UTF-8") from exc
    records: list[VietVuDanhRecord] = []
    seen: set[str] = set()
    for line_number, text_line in enumerate(text.splitlines(), start=1):
        if not text_line.strip():
            continue
        raw_line = text_line.encode("utf-8")
        try:
            item = json.loads(text_line)
        except json.JSONDecodeError as exc:
            raise VietVuDanhParseError(f"Invalid JSON at line {line_number}") from exc
        if not isinstance(item, dict):
            raise VietVuDanhParseError(f"Line {line_number} must contain a JSON object")
        draw_id = _draw_id(item.get("id"))
        draw_date = _date(item.get("date"))
        unique = f"{draw_id}|{draw_date}"
        if unique in seen:
            raise VietVuDanhParseError(f"Duplicate provider identity at line {line_number}: {unique}")
        seen.add(unique)

        if product_id in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}:
            payload = _number_payload(product_id, item.get("result"))
            kind = "NUMBER_DRAW"
            normalized = ",".join(payload["mainNumbers"])
            if payload["specialNumber"] is not None:
                normalized += "|S:" + payload["specialNumber"]
        else:
            payload = _three_digit_payload(item.get("result"))
            kind = "THREE_DIGIT_DRAW"
            normalized = "|".join(
                f"{group}:" + ",".join(payload[group]) for group in sorted(payload)
            )

        # The public Lotto JSONL schema does not expose a 13:00/21:00 slot.
        slot = None if product_id == "LOTTO_5_35" else "EVENING"
        records.append(VietVuDanhRecord(
            source=SOURCE_ID,
            product_id=product_id,
            draw_id=draw_id,
            draw_date=draw_date,
            draw_slot=slot,
            payload_kind=kind,
            payload=payload,
            normalized_result=normalized,
            raw_line=raw_line,
        ))
    return records
