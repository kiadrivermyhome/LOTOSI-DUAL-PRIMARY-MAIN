#!/usr/bin/env python3
"""Follow only provider-published history links and append their raw HTML evidence.

No URL, Draw ID, date, session, result payload, or pagination cursor is synthesized.
All captures remain UNPARSED and are ineligible for Canonical/Training admission.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import urllib.error
import urllib.parse
import urllib.request
from collections import deque
from datetime import datetime, timedelta, timezone
from html.parser import HTMLParser
from pathlib import Path
from typing import Any

import lotosi_raw_lake as raw

MIN_CONTIGUOUS_IDS = 199
TARGET_CONTIGUOUS_IDS = 200
MAX_DETAIL_PAGES_PER_STREAM_PER_RUN = 4
HISTORY_COOLDOWN_HOURS = 6
HISTORY_TRANSIENT_COOLDOWN_MINUTES = 30

PRODUCTS = {
    "MEGA_6_45": "mega",
    "POWER_6_55": "power",
    "MAX_3D": "max3d",
    "MAX_3D_PRO": "max3dpro",
    "LOTTO_5_35": "lotto",
}
MN_ROUTE = {
    "MEGA_6_45": "kqxs-mega-645",
    "POWER_6_55": "kqxs-power-655",
    "MAX_3D": "kqxs-max3d",
    "MAX_3D_PRO": "kqxs-max3d-pro",
    "LOTTO_5_35": "kqxs-lotto-535",
}
MC_PATH_TOKENS = {
    "MEGA_6_45": ("mega-645",),
    "POWER_6_55": ("power-655",),
    "MAX_3D": ("max-3d",),
    "MAX_3D_PRO": ("max3d-pro", "max-3d-pro"),
    "LOTTO_5_35": ("lotto-535",),
}


class LinkHTMLParser(HTMLParser):
    """Extract anchor text, title and DOM ancestry needed by provider contracts."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.stack: list[dict[str, Any]] = []
        self.current_anchor: dict[str, Any] | None = None
        self.anchors: list[dict[str, Any]] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        values = {key: (value or "") for key, value in attrs}
        if tag.lower() == "a":
            ancestry = list(self.stack)
            self.current_anchor = {
                "href": values.get("href", ""),
                "title": values.get("title", ""),
                "rel": values.get("rel", ""),
                "text_parts": [],
                "ancestor_tags": [item["tag"] for item in ancestry],
                "ancestor_classes": [cls for item in ancestry for cls in item["classes"]],
            }
        self.stack.append({"tag": tag.lower(), "classes": values.get("class", "").split()})

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        self.handle_starttag(tag, attrs)
        self.handle_endtag(tag)

    def handle_data(self, data: str) -> None:
        if self.current_anchor is not None:
            self.current_anchor["text_parts"].append(data)

    def handle_endtag(self, tag: str) -> None:
        tag = tag.lower()
        if tag == "a" and self.current_anchor is not None:
            row = dict(self.current_anchor)
            row["text"] = " ".join("".join(row.pop("text_parts")).split())
            self.anchors.append(row)
            self.current_anchor = None
        for index in range(len(self.stack) - 1, -1, -1):
            if self.stack[index]["tag"] == tag:
                del self.stack[index:]
                break


def _html_anchors(html: bytes | str) -> list[dict[str, Any]]:
    text = html.decode("utf-8", "replace") if isinstance(html, bytes) else html
    parser = LinkHTMLParser()
    parser.feed(text)
    parser.close()
    return parser.anchors


def _allowed_history_path(source: str, product: str, path: str) -> bool:
    """Validate an observed result route; this function never creates a URL."""
    p = path.lower()
    date = r"\d{1,2}-\d{1,2}-\d{4}"
    if source == "XSKT_COM_VN":
        prefix = {
            "MEGA_6_45": r"/xsmega645/ngay-",
            "POWER_6_55": r"/xspower/ngay-",
            "MAX_3D": r"/xsmax3d/ngay-",
            "MAX_3D_PRO": r"/xsmax3dpro/ngay-",
            "LOTTO_5_35": r"/xslotto-(?:13h|21h)/ngay-",
        }[product]
        return re.fullmatch(prefix + date, p) is not None
    if source == "MINH_NGOC_NET_VN":
        return re.fullmatch(r"/" + re.escape(MN_ROUTE[product]) + r"-ngay-\d{2}-\d{2}-\d{4}", p) is not None
    if source == "MINH_CHINH":
        if not p.endswith(".html") or "-ngay-" not in p:
            return False
        if re.search(r"-ngay-\d{2}-\d{2}-\d{4}\.html$", p) is None:
            return False
        has_token = any(token in p for token in MC_PATH_TOKENS[product])
        if product == "MAX_3D":
            has_token = has_token and "max3d-pro" not in p and "max-3d-pro" not in p
        return has_token
    return False


def _raw_validate_url(url: str, source: str) -> None:
    validator = getattr(raw, "validate_url", None)
    if validator is not None:
        validator(url, source)
    else:
        raw.validate_https_provider_url(url)


def _raw_now() -> datetime:
    function = getattr(raw, "now_utc", None) or getattr(raw, "utc_now")
    return function()


def _raw_iso(value: datetime | None = None) -> str:
    formatter = getattr(raw, "iso", None) or getattr(raw, "iso_utc")
    return formatter(value)


def _raw_parse_time(value: str | None) -> datetime | None:
    parser = getattr(raw, "parse_time", None) or getattr(raw, "parse_utc")
    return parser(value)


def _raw_digest(data: bytes) -> str:
    digester = getattr(raw, "digest", None) or getattr(raw, "sha256")
    return digester(data)


def _raw_headers(headers: Any) -> dict[str, str]:
    cleaner = getattr(raw, "safe_headers", None) or getattr(raw, "_safe_headers")
    return cleaner(headers)


def _raw_read_response(request: urllib.request.Request, opener: Any, source: str):
    reader = getattr(raw, "read_response", None)
    if reader is not None:
        return reader(request, opener, source)
    return raw._read_http_response(request, opener)


def _raw_load_archive(path: Path):
    loader = getattr(raw, "load_archive", None) or getattr(raw, "load_base_archive")
    return loader(path)


def _raw_write_bundle(manifest: dict[str, Any], bodies: dict[str, bytes], output_dir: Path, metadata: dict[str, Any]):
    result = raw.write_bundle(manifest, bodies, output_dir, metadata)
    if isinstance(result, tuple):
        archive_path, _, external = result
        return archive_path, external
    return result["archive"], result["external"]


def validate_observed_history_url(source: str, product: str, page_url: str, href: str) -> str:
    """Resolve a provider-published href, then enforce HTTPS, source and product route."""
    if not href or href.strip().startswith(("#", "javascript:", "mailto:")):
        raise ValueError("History link is empty or non-navigational.")
    absolute = urllib.parse.urljoin(page_url, href.strip())
    _raw_validate_url(absolute, source)
    parsed = urllib.parse.urlsplit(absolute)
    if parsed.query or parsed.fragment:
        raise ValueError("Observed history URL cannot contain a query or fragment.")
    if not _allowed_history_path(source, product, parsed.path):
        raise ValueError(f"Observed link does not match the requested product route: {absolute}")
    return urllib.parse.urlunsplit((parsed.scheme.lower(), parsed.netloc.lower(), parsed.path, "", ""))


def _draw_id(text: str) -> str | None:
    # Handles concatenated text such as "Kỳ #0160011/12/2026" without swallowing date digits.
    match = re.search(
        r"(?:Kỳ\s*(?:vé\s*)?)?#\s*(\d{1,8}?)(?=(?:\d{1,2}[/-]\d{1,2}[/-]\d{4})|(?:\s|$))",
        text, re.IGNORECASE
    )
    if not match:
        return None
    number = int(match.group(1))
    return str(number).zfill(5) if number > 0 else None


def _date_hint(text: str, href: str) -> str | None:
    match = re.search(r"(?<!\d)(\d{1,2})[/-](\d{1,2})[/-](\d{2,4})(?!\d)", text)
    if not match:
        match = re.search(
            r"/ngay-(\d{1,2})-(\d{1,2})-(\d{4})(?:\.html)?$",
            urllib.parse.urlsplit(href).path, re.IGNORECASE
        )
    if not match:
        return None
    day, month, year = match.groups()
    if len(year) == 2:
        year = "20" + year
    return f"{int(year):04d}-{int(month):02d}-{int(day):02d}"


def _slot_hint(text: str, href: str, source: str) -> str | None:
    match = re.search(r"(?:lúc\s*)?(13|21)\s*(?::00|h|giờ)\b", text, re.IGNORECASE)
    if match:
        return "DAY_13" if match.group(1) == "13" else "NIGHT_21"
    path = urllib.parse.urlsplit(href).path.lower()
    if source == "XSKT_COM_VN":
        if path.startswith("/xslotto-13h/"):
            return "DAY_13"
        if path.startswith("/xslotto-21h/"):
            return "NIGHT_21"
    return None


def extract_observed_history_links(
    source: str, product: str, page_url: str, html: bytes | str
) -> list[dict[str, Any]]:
    """Return only matching result links present in the fetched provider DOM."""
    rows: dict[str, dict[str, Any]] = {}
    for anchor in _html_anchors(html):
        href = anchor.get("href", "")
        text = anchor.get("text", "")
        title = anchor.get("title", "")
        context_text = " ".join(part for part in (text, title) if part)
        classes = set(anchor.get("ancestor_classes", []))
        draw_id = _draw_id(text)
        slot = _slot_hint(context_text, href, source)
        if product != "LOTTO_5_35":
            slot = "EVENING"
        date = _date_hint(context_text, href)

        if source == "XSKT_COM_VN":
            eligible = draw_id is not None
        elif source == "MINH_NGOC_NET_VN":
            eligible = draw_id is not None and (
                "vk-niemyet" in classes or "vk-ky" in classes or "vk-kt" in classes
            )
        elif source == "MINH_CHINH":
            in_result_card = "content_vl" in classes or "ngay" in classes
            in_history_table = "table-mini-result" in classes
            has_session_row = re.search(r"\b(?:13|21)\s*h\b", text, re.IGNORECASE) is not None
            eligible = (draw_id is not None and in_result_card) or (
                in_history_table and has_session_row and date is not None
            )
        else:
            eligible = False
        if not eligible:
            continue

        try:
            absolute = validate_observed_history_url(source, product, page_url, href)
        except ValueError:
            continue

        row = rows.setdefault(absolute, {
            "url": absolute, "drawIds": [], "drawReferences": [],
            "dates": [], "slots": [], "linkTexts": [],
            "linkRole": "DRAW_DETAIL" if draw_id else "DAY_HISTORY_PAGE",
        })
        if draw_id and draw_id not in row["drawIds"]:
            row["drawIds"].append(draw_id)
        if draw_id:
            reference = {"drawId": draw_id, "date": date, "slot": slot}
            if reference not in row["drawReferences"]:
                row["drawReferences"].append(reference)
        if date and date not in row["dates"]:
            row["dates"].append(date)
        if slot and slot not in row["slots"]:
            row["slots"].append(slot)
        if text and text not in row["linkTexts"]:
            row["linkTexts"].append(text[:240])
        if draw_id:
            row["linkRole"] = "DRAW_DETAIL"
    return sorted(rows.values(), key=lambda row: row["url"])


def extract_observed_draw_ids(source: str, product: str, page_url: str, html: bytes | str) -> list[str]:
    ids = set()
    for link in extract_observed_history_links(source, product, page_url, html):
        ids.update(link["drawIds"])
    return sorted(ids, key=int)


def extract_observed_draw_references(
    source: str, product: str, page_url: str, html: bytes | str
) -> list[dict[str, Any]]:
    """Extract provider-linked ID/date/slot labels; no result payload is parsed."""
    references = []
    for link in extract_observed_history_links(source, product, page_url, html):
        for reference in link.get("drawReferences", []):
            references.append({
                **reference,
                "observedUrl": link["url"],
                "identityStatus": "UNVERIFIED_PROVIDER_LINK_LABELS",
            })
    return sorted(
        references,
        key=lambda row: (int(row["drawId"]), row.get("date") or "", row.get("slot") or "", row["observedUrl"]),
    )


def latest_contiguous_draw_count(draw_ids: list[str] | set[str], cap: int = TARGET_CONTIGUOUS_IDS) -> int:
    values = {int(value) for value in draw_ids if str(value).isdigit() and int(value) > 0}
    if not values:
        return 0
    expected = max(values)
    count = 0
    while expected in values and count < cap:
        count += 1
        expected -= 1
    return count


def _is_access_challenge(body: bytes) -> bool:
    text = re.sub(r"<[^>]+>", " ", body.decode("utf-8", "replace")).lower()
    return any(marker in text for marker in (
        "đang kiểm tra truy cập", "phát hiện nhiều truy cập",
        "access denied", "security verification",
        "checking your browser", "verify you are human",
    ))


def _history_capture_id(source: str, product: str, url: str, body_sha: str) -> str:
    url_hash = hashlib.sha256(url.encode("utf-8")).hexdigest()
    return f"{source}:{product}:OBSERVED_HISTORY_PAGE:{url_hash}:{body_sha}"


def _append_history_response(
    source: str, product: str, url: str, manifest: dict[str, Any],
    bodies: dict[str, bytes], *, opener: Any = None, now: datetime | None = None,
) -> tuple[str, bytes | None]:
    current = (now or _raw_now()).astimezone(timezone.utc)
    stamp = _raw_iso(current)
    page_key = hashlib.sha256(url.encode("utf-8")).hexdigest()
    checkpoints = manifest.setdefault("historyPageCheckpoints", {})
    checkpoint = checkpoints.get(page_key, {})
    cooldown = _raw_parse_time(checkpoint.get("cooldownUntilUtc"))
    if cooldown and cooldown > current:
        return "SKIPPED_COOLDOWN", None

    _raw_validate_url(url, source)
    if not _allowed_history_path(source, product, urllib.parse.urlsplit(url).path):
        raise ValueError(f"History page URL is not allowed for {source}/{product}: {url}")

    request = urllib.request.Request(url, headers={
        "User-Agent": raw.PRODUCTION_USER_AGENT,
        "Accept": "text/html,application/xhtml+xml",
        "Cache-Control": "no-cache", "Pragma": "no-cache",
        "Accept-Encoding": "identity",
    }, method="GET")
    if opener is None:
        try:
            redirect_handler = raw.SafeRedirect(source)
        except TypeError:
            redirect_handler = raw.SafeRedirect()
        opener = urllib.request.build_opener(redirect_handler)

    try:
        status, body, headers, final_url = _raw_read_response(request, opener, source)
        if not _allowed_history_path(source, product, urllib.parse.urlsplit(final_url).path):
            checkpoint.update({"lastAttemptAtUtc": stamp, "lastState": "REJECTED_CROSS_PRODUCT_REDIRECT"})
            checkpoints[page_key] = checkpoint
            return "REJECTED_CROSS_PRODUCT_REDIRECT", None

        sha = _raw_digest(body)
        clean_headers = _raw_headers(headers)
        content_type = clean_headers.get("content-type", "").lower()
        is_html = "text/html" in content_type or "application/xhtml+xml" in content_type
        is_challenge = status == 200 and _is_access_challenge(body)
        accepted_for_link_discovery = status == 200 and is_html and not is_challenge
        body_path = f"raw/{source}/{product}/{sha}.body"
        capture_id = _history_capture_id(source, product, url, sha)
        existing_ids = {row.get("captureId") for row in manifest.setdefault("captures", [])}

        if body and capture_id not in existing_ids:
            bodies[body_path] = body
            manifest["captures"].append({
                "captureId": capture_id, "source": source, "product": product,
                "role": "OBSERVED_HISTORY_PAGE",
                "classification": "UNPARSED_OBSERVED_HISTORY_PAGE" if accepted_for_link_discovery else "UNPARSED_HTTP_RESPONSE",
                "parserStatus": "NOT_APPLIED", "quorumStatus": "NOT_EVALUATED",
                "canonicalAdmission": False, "requestedUrl": url, "finalUrl": final_url,
                "httpStatus": status, "retrievedAtUtc": stamp,
                "responseHeaders": clean_headers, "bodyBytes": len(body),
                "sha256": sha, "bodyPath": body_path,
            })
            state = "RAW_HISTORY_PAGE_APPENDED"
        else:
            if body:
                bodies.setdefault(body_path, body)
            state = "RAW_HISTORY_PAGE_REUSED" if body else "EMPTY_HTTP_RESPONSE_UNPARSED"

        checkpoint.update({
            "url": url, "lastAttemptAtUtc": stamp, "lastHttpStatus": status,
            "lastState": state,
            "lastCaptureSha256": sha if body else checkpoint.get("lastCaptureSha256"),
        })
        if status in (403, 429) or status >= 500 or is_challenge:
            checkpoint["cooldownUntilUtc"] = _raw_iso(current + timedelta(hours=HISTORY_COOLDOWN_HOURS))
        elif status == 200 and (not body or not is_html):
            checkpoint["cooldownUntilUtc"] = _raw_iso(current + timedelta(minutes=HISTORY_TRANSIENT_COOLDOWN_MINUTES))
        else:
            checkpoint.pop("cooldownUntilUtc", None)
        if is_challenge:
            checkpoint["lastState"] = "HTTP_200_ACCESS_CHALLENGE_RAW_ONLY"
        elif status == 200 and not is_html:
            checkpoint["lastState"] = "HTTP_200_NON_HTML_RAW_ONLY"
        checkpoints[page_key] = checkpoint

        if is_challenge:
            return "HTTP_200_ACCESS_CHALLENGE_RAW_ONLY", body
        if status == 200 and not is_html:
            return "HTTP_200_NON_HTML_RAW_ONLY", body
        return state, body
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as error:
        checkpoint.update({
            "url": url, "lastAttemptAtUtc": stamp, "lastHttpStatus": None,
            "lastState": "FETCH_FAILED_UNPARSED",
            "lastError": f"{type(error).__name__}: {error}"[:400],
            "cooldownUntilUtc": _raw_iso(current + timedelta(minutes=HISTORY_TRANSIENT_COOLDOWN_MINUTES)),
        })
        checkpoints[page_key] = checkpoint
        return "FETCH_FAILED_UNPARSED", None


def crawl_observed_history(
    manifest: dict[str, Any], bodies: dict[str, bytes], *,
    opener_factory=None, now: datetime | None = None,
    per_stream_budget: int = MAX_DETAIL_PAGES_PER_STREAM_PER_RUN,
) -> dict[str, Any]:
    """Walk only exact result/detail links and daily history URLs observed in RAW DOM."""
    stamp = _raw_iso(now or _raw_now())
    checkpoints = manifest.setdefault("historyCrawl", {})
    visited_pairs = {
        (row.get("source"), row.get("product"), row.get("requestedUrl"))
        for row in manifest.get("captures", [])
        if row.get("role") == "OBSERVED_HISTORY_PAGE"
        and row.get("httpStatus") == 200
        and row.get("classification") == "UNPARSED_OBSERVED_HISTORY_PAGE"
    }
    totals = {
        "pagesFetched": 0, "pagesAppended": 0, "pagesReused": 0,
        "skippedCooldown": 0, "fetchFailed": 0, "streams": {},
    }

    for source in ("XSKT_COM_VN", "MINH_NGOC_NET_VN", "MINH_CHINH"):
        for product in PRODUCTS:
            stream_key = f"{source}::{product}"
            index_rows = [
                row for row in manifest.get("captures", [])
                if row.get("source") == source and row.get("product") == product
                and row.get("role") == "DISCOVERY_INDEX" and row.get("httpStatus") == 200
            ]
            observed_ids: set[str] = set()
            observed_references: dict[tuple[str, str | None, str | None, str], dict[str, Any]] = {}
            frontier: deque[str] = deque()
            queued: set[str] = set()

            for row in index_rows:
                body = bodies.get(row.get("bodyPath", ""))
                if not body or _is_access_challenge(body):
                    continue
                page_url = row.get("finalUrl") or row.get("requestedUrl")
                observed_ids.update(extract_observed_draw_ids(source, product, page_url, body))
                links = extract_observed_history_links(source, product, page_url, body)
                for reference in extract_observed_draw_references(source, product, page_url, body):
                    key_ref = (reference["drawId"], reference.get("date"), reference.get("slot"), reference["observedUrl"])
                    observed_references[key_ref] = reference
                for link in links:
                    url = link["url"]
                    if url not in queued and (source, product, url) not in visited_pairs:
                        frontier.append(url)
                        queued.add(url)

            prior = checkpoints.get(stream_key, {})
            for url in prior.get("pendingUrls", []):
                if url not in queued and (source, product, url) not in visited_pairs:
                    try:
                        validate_observed_history_url(source, product, url, url)
                    except Exception:
                        continue
                    frontier.append(url)
                    queued.add(url)

            history_rows = [
                row for row in manifest.get("captures", [])
                if row.get("source") == source and row.get("product") == product
                and row.get("role") == "OBSERVED_HISTORY_PAGE" and row.get("httpStatus") == 200
                and row.get("classification") == "UNPARSED_OBSERVED_HISTORY_PAGE"
            ]
            for row in history_rows:
                body = bodies.get(row.get("bodyPath", ""))
                if not body or _is_access_challenge(body):
                    continue
                page_url = row.get("finalUrl") or row.get("requestedUrl")
                observed_ids.update(extract_observed_draw_ids(source, product, page_url, body))
                for reference in extract_observed_draw_references(source, product, page_url, body):
                    key_ref = (reference["drawId"], reference.get("date"), reference.get("slot"), reference["observedUrl"])
                    observed_references[key_ref] = reference
                for link in extract_observed_history_links(source, product, page_url, body):
                    url = link["url"]
                    if url not in queued and (source, product, url) not in visited_pairs:
                        frontier.append(url)
                        queued.add(url)

            # XSKT's exact 200-day index already exposes its linked 200-ID window.
            if source == "XSKT_COM_VN":
                contiguous = latest_contiguous_draw_count(observed_ids)
                checkpoint = {
                    "source": source, "product": product, "lastUpdatedAtUtc": stamp,
                    "discoveryIndexLinkedDrawIdCandidates": len(observed_ids),
                    "linkedDrawReferences": sorted(observed_references.values(), key=lambda row: (int(row["drawId"]), row.get("date") or "", row.get("slot") or "")),
                    "latestContiguousLinkedDrawIdCandidates": contiguous,
                    "latestDrawId": max(observed_ids, key=int) if observed_ids else None,
                    "targetMinimum": MIN_CONTIGUOUS_IDS, "targetMaximum": TARGET_CONTIGUOUS_IDS,
                    "targetReached": contiguous >= MIN_CONTIGUOUS_IDS,
                    "pendingUrls": [], "pagesFetchedThisRun": 0,
                    "candidateIdentityStatus": "UNVERIFIED_PROVIDER_LINK_LABELS",
                    "parserStatus": "NOT_APPLIED", "quorumStatus": "NOT_EVALUATED",
                    "canonicalAdmission": False,
                    "note": "The 200-day index is retained as RAW evidence; linked ID labels are not parsed result records.",
                }
                checkpoints[stream_key] = checkpoint
                totals["streams"][stream_key] = checkpoint
                continue

            pages_fetched = 0
            while frontier and pages_fetched < per_stream_budget:
                url = frontier.popleft()
                existing = next((row for row in manifest.get("captures", [])
                    if row.get("source") == source and row.get("product") == product
                    and row.get("role") == "OBSERVED_HISTORY_PAGE"
                    and row.get("httpStatus") == 200
                    and row.get("classification") == "UNPARSED_OBSERVED_HISTORY_PAGE"
                    and row.get("requestedUrl") == url), None)
                if existing:
                    visited_pairs.add((source, product, url))
                    continue

                opener = opener_factory(source) if opener_factory else None
                state, body = _append_history_response(
                    source, product, url, manifest, bodies, opener=opener, now=now
                )
                pages_fetched += 1
                totals["pagesFetched"] += 1
                if state == "RAW_HISTORY_PAGE_APPENDED":
                    totals["pagesAppended"] += 1
                elif state == "RAW_HISTORY_PAGE_REUSED":
                    totals["pagesReused"] += 1
                elif state == "SKIPPED_COOLDOWN":
                    totals["skippedCooldown"] += 1
                    frontier.appendleft(url)
                    break
                elif state == "FETCH_FAILED_UNPARSED":
                    totals["fetchFailed"] += 1
                    frontier.appendleft(url)
                    break
                elif state in {"HTTP_200_ACCESS_CHALLENGE_RAW_ONLY", "HTTP_200_NON_HTML_RAW_ONLY"}:
                    frontier.appendleft(url)
                    break

                visited_pairs.add((source, product, url))
                if not body:
                    continue
                observed_ids.update(extract_observed_draw_ids(source, product, url, body))
                for reference in extract_observed_draw_references(source, product, url, body):
                    key_ref = (reference["drawId"], reference.get("date"), reference.get("slot"), reference["observedUrl"])
                    observed_references[key_ref] = reference
                for link in extract_observed_history_links(source, product, url, body):
                    next_url = link["url"]
                    if next_url not in queued and (source, product, next_url) not in visited_pairs:
                        frontier.append(next_url)
                        queued.add(next_url)
                if latest_contiguous_draw_count(observed_ids) >= TARGET_CONTIGUOUS_IDS:
                    frontier.clear()
                    break

            contiguous = latest_contiguous_draw_count(observed_ids)
            state = "LINKED_ID_WINDOW_TARGET_REACHED_RAW_ONLY" if contiguous >= MIN_CONTIGUOUS_IDS else (
                "CONTINUING_OBSERVED_LINKS" if frontier else "SOURCE_DEPTH_INSUFFICIENT"
            )
            checkpoint = {
                "source": source, "product": product, "lastUpdatedAtUtc": stamp,
                "linkedNaturalDrawIdCandidates": sorted(observed_ids, key=int),
                "linkedNaturalDrawIdCandidateCount": len(observed_ids),
                "linkedDrawReferences": sorted(observed_references.values(), key=lambda row: (int(row["drawId"]), row.get("date") or "", row.get("slot") or "")),
                "latestDrawId": max(observed_ids, key=int) if observed_ids else None,
                "latestContiguousLinkedDrawIdCandidates": contiguous,
                "targetMinimum": MIN_CONTIGUOUS_IDS, "targetMaximum": TARGET_CONTIGUOUS_IDS,
                "targetReached": contiguous >= MIN_CONTIGUOUS_IDS,
                "pendingUrls": list(frontier), "pagesFetchedThisRun": pages_fetched,
                "status": state, "candidateIdentityStatus": "UNVERIFIED_PROVIDER_LINK_LABELS",
                "canonicalAdmission": False, "parserStatus": "NOT_APPLIED",
                "quorumStatus": "NOT_EVALUATED",
            }
            checkpoints[stream_key] = checkpoint
            totals["streams"][stream_key] = checkpoint

    manifest["historyCrawlRun"] = {
        "capturedAtUtc": stamp, "pagesFetched": totals["pagesFetched"],
        "pagesAppended": totals["pagesAppended"], "pagesReused": totals["pagesReused"],
        "skippedCooldown": totals["skippedCooldown"], "fetchFailed": totals["fetchFailed"],
        "canonicalRowsCreated": 0, "canonicalAdmission": "NOT_RUN",
        "quorum": "NOT_EVALUATED",
    }
    return totals


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-archive", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--per-stream-budget", type=int, default=MAX_DETAIL_PAGES_PER_STREAM_PER_RUN)
    args = parser.parse_args(argv)
    if not 1 <= args.per_stream_budget <= 25:
        raise ValueError("per-stream-budget must be between 1 and 25.")
    manifest, bodies = _raw_load_archive(args.base_archive)
    totals = crawl_observed_history(manifest, bodies, per_stream_budget=args.per_stream_budget)
    run_metadata = {
        "workflow": "LOTOSI Deep History Raw Ingestion",
        "runId": raw.os.environ.get("GITHUB_RUN_ID"),
        "sourceCommit": raw.os.environ.get("GITHUB_SHA"),
        "capturedAtUtc": _raw_iso(),
        "states": {"historyPagesFetched": totals["pagesFetched"], "historyPagesAppended": totals["pagesAppended"]},
        "canonicalRowsCreated": 0, "canonicalAdmission": "NOT_RUN",
        "quorum": "NOT_EVALUATED",
    }
    archive, external = _raw_write_bundle(manifest, bodies, args.output_dir, run_metadata)
    print(json.dumps({
        "status": "DEEP_HISTORY_RAW_UPDATED",
        "archiveName": archive.name, "archiveBytes": external["archiveBytes"],
        "archiveSha256": external["archiveSha256"],
        "captureCount": external["captureCount"], "bodyCount": external["bodyCount"],
        "historyPagesFetched": totals["pagesFetched"],
        "historyPagesAppended": totals["pagesAppended"],
        "streams": totals["streams"], "canonicalRowsCreated": 0,
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
