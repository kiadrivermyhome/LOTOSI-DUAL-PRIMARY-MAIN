#!/usr/bin/env python3
"""Search dated provider result pages directly; never follow HTML links or Draw-ID URLs."""
from __future__ import annotations

import argparse
import json
import os
import time
import urllib.error
import urllib.request
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo

import lotosi_raw_lake as raw
import lotosi_server_parser as result_parser

PRODUCTS = ("MEGA_6_45", "POWER_6_55", "MAX_3D", "MAX_3D_PRO", "LOTTO_5_35")
SOURCES = ("XSKT_COM_VN", "MINH_NGOC_NET_VN", "MINH_CHINH")
PRODUCT_ANCHORS = {
    "MEGA_6_45": date(2016, 7, 20),
    "POWER_6_55": date(2017, 8, 1),
    "MAX_3D": date(2019, 4, 22),
    "MAX_3D_PRO": date(2021, 9, 14),
    "LOTTO_5_35": date(2025, 6, 29),
}
MN_ROUTES = {
    "MEGA_6_45": "kqxs-mega-645",
    "POWER_6_55": "kqxs-power-655",
    "MAX_3D": "kqxs-max3d",
    "MAX_3D_PRO": "kqxs-max3d-pro",
    "LOTTO_5_35": "kqxs-lotto-535",
}
XSKT_ROUTES = {
    "MEGA_6_45": "xsmega645",
    "POWER_6_55": "xspower",
    "MAX_3D": "xsmax3d",
    "MAX_3D_PRO": "xsmax3dpro",
}
MINH_CHINH_ROUTES = {
    "MEGA_6_45": "xs-mega-645-ket-qua-mega-645",
    "POWER_6_55": "xs-power-655-ket-qua-power-655",
    "MAX_3D": "xs-max-3d-ket-qua-max-3d",
    "MAX_3D_PRO": "xs-max3d-pro-ket-qua-max3d-pro",
    "LOTTO_5_35": "xs-lotto-535-ket-qua-lotto-535",
}
# The RAW collector retains a rolling window of at most 200 recent natural Draw IDs.
# This is an acquisition window only, not a RAW depth/readiness gate.
# Canonical selection remains the separate 161-consecutive-TRUE gate.
RAW_DRAW_WINDOW_LIMIT = 200
USER_AGENT = raw.PRODUCTION_USER_AGENT


def local_today(now=None):
    value = now or datetime.now(ZoneInfo("Asia/Ho_Chi_Minh"))
    return value.astimezone(ZoneInfo("Asia/Ho_Chi_Minh")).date()


def _explicit_no_result(body: bytes) -> bool:
    text = body[:200_000].decode("utf-8", "replace").lower()
    return any(marker in text for marker in (
        "không có kết quả nào được tìm thấy",
        "không tìm thấy kết quả",
        "chưa có kết quả",
        "no results were found",
    ))


def result_search_urls(source, product, day):
    """Build direct date-query routes from the fixed, observed provider URL patterns."""
    if product not in PRODUCTS:
        raise ValueError("Unsupported LOTOSI product: " + str(product))
    dmy = f"{day.day}-{day.month}-{day.year}"
    padded = day.strftime("%d-%m-%Y")
    if source == "XSKT_COM_VN":
        if product == "LOTTO_5_35":
            return [
                "https://xskt.com.vn/xslotto-13h/ngay-" + dmy,
                "https://xskt.com.vn/xslotto-21h/ngay-" + dmy,
            ]
        return ["https://xskt.com.vn/" + XSKT_ROUTES[product] + "/ngay-" + dmy]
    if source == "MINH_NGOC_NET_VN":
        return ["https://xosominhngoc.net.vn/" + MN_ROUTES[product] + "-ngay-" + padded]
    if source == "MINH_CHINH":
        route = MINH_CHINH_ROUTES[product]
        return [
            "https://www.minhchinh.com/" + route + "-ngay-" + padded + ".html"
        ]
    raise ValueError("Unapproved LOTOSI source: " + str(source))


def _capture_id(source, scope, url, body_sha):
    url_sha = raw.digest(url.encode("utf-8"))
    return source + ":" + scope + ":RESULT_SEARCH_PAGE:" + url_sha + ":" + body_sha


def _load_parsed_ids(manifest, bodies):
    result = {source: {product: set() for product in PRODUCTS} for source in SOURCES}
    rejected_ids = {source: {product: set() for product in PRODUCTS} for source in SOURCES}
    for capture in manifest.get("captures", []):
        role = capture.get("role")
        if role not in {"DISCOVERY_INDEX", "OBSERVED_HISTORY_PAGE", "RESULT_SEARCH_PAGE"}:
            continue
        if capture.get("httpStatus") != 200:
            continue
        source, scope = capture.get("source"), capture.get("product")
        if source not in result or scope not in PRODUCTS:
            continue
        cached = result_parser._cached_capture_result(capture)
        if cached is not None:
            rows, rejected = cached
            for item in rejected:
                product = item.get("product")
                draw_id = item.get("drawId")
                if product in PRODUCTS and draw_id is not None:
                    try:
                        rejected_ids[source][product].add(result_parser.normalize_draw_id(str(draw_id)))
                    except result_parser.ParseError:
                        pass
            for row in rows:
                result[source][row.product_id].add(row.draw_id)
            continue

        body = bodies.get(capture.get("bodyPath", ""))
        if not body or result_parser.is_access_challenge(body):
            continue
        try:
            rejected = []
            candidates = result_parser.parse_capture(
                source, scope, role, body,
                capture.get("finalUrl") or capture.get("requestedUrl", ""), rejected,
            )
        except Exception:
            continue
        for item in rejected:
            product = item.get("product")
            draw_id = item.get("drawId")
            if product in PRODUCTS and draw_id is not None:
                try:
                    rejected_ids[source][product].add(result_parser.normalize_draw_id(str(draw_id)))
                except result_parser.ParseError:
                    pass
        for candidate in candidates:
            product = candidate.get("product_id")
            draw_id = candidate.get("draw_id")
            if product not in PRODUCTS or not draw_id:
                continue
            try:
                result_parser.build_observation(capture, candidate, body)
            except result_parser.ParseError:
                rejected_ids[source][product].add(result_parser.normalize_draw_id(str(draw_id)))
                continue
            result[source][product].add(result_parser.normalize_draw_id(str(draw_id)))
    return result, rejected_ids


def _observed_draw_ids(parsed_ids, rejected_ids):
    """Return the latest 200 distinct natural Draw IDs for the active source/product window.

    This is a rolling collection boundary only; continuity is not tested here.
    Older IDs remain in the immutable Raw Evidence Lake for audit, but fall out
    of the active 200-draw processing window.
    """
    observed = set(parsed_ids) | set(rejected_ids)
    return set(sorted(observed, key=int, reverse=True)[:RAW_DRAW_WINDOW_LIMIT])


def _has_verified_true_for_date(source, product, day, url, manifest):
    """A persisted TRUE receipt suppresses any further source fetch for that draw."""
    expected_slots = {"EVENING"}
    if product == "LOTTO_5_35":
        if source == "XSKT_COM_VN":
            expected_slots = {"DAY_13"} if "13h" in url.lower() else {"NIGHT_21"}
        else:
            expected_slots = {"DAY_13", "NIGHT_21"}
    marked_slots = set()
    for key, receipt in manifest.get("verificationReceipts", {}).items():
        if not isinstance(receipt, dict) or receipt.get("status") != "TRUE":
            continue
        audit = result_parser._validate_reconciliation_receipt(key, receipt)
        if (
            audit.product_id == product
            and audit.draw_date == day.isoformat()
            and audit.draw_slot in expected_slots
        ):
            marked_slots.add(audit.draw_slot)
    return expected_slots.issubset(marked_slots)


def _has_complete_existing_date(source, product, day, url, manifest, bodies, *, require_all_slots=True):
    """Reuse complete draw observations already captured for this source/date/route."""
    target_date = day.isoformat()
    expected_slots = {"EVENING"}
    if product == "LOTTO_5_35":
        if source == "XSKT_COM_VN":
            expected_slots = {"DAY_13"} if "13h" in url.lower() else {"NIGHT_21"}
        else:
            expected_slots = {"DAY_13", "NIGHT_21"}
    found_slots = set()
    for capture in manifest.get("captures", []):
        if (
            capture.get("source") != source
            or capture.get("product") != product
            or capture.get("role") not in {"DISCOVERY_INDEX", "OBSERVED_HISTORY_PAGE", "RESULT_SEARCH_PAGE"}
            or capture.get("httpStatus") != 200
        ):
            continue
        cached = result_parser._cached_capture_result(capture)
        if cached is not None:
            rows, _ = cached
            found_slots.update(
                row.draw_slot for row in rows
                if row.draw_date == target_date and row.product_id == product
            )
            continue
        body = bodies.get(capture.get("bodyPath", ""))
        if not body or result_parser.is_access_challenge(body):
            continue
        rejected = []
        try:
            candidates = result_parser.parse_capture(
                source, product, capture.get("role"),
                body, capture.get("finalUrl") or capture.get("requestedUrl", ""), rejected,
            )
        except Exception:
            continue
        for candidate in candidates:
            if candidate.get("draw_date") != target_date:
                continue
            try:
                result_parser.build_observation(capture, candidate, body)
            except (KeyError, result_parser.ParseError):
                continue
            slot = candidate.get("draw_slot")
            if slot in expected_slots:
                found_slots.add(slot)
    return expected_slots.issubset(found_slots) if require_all_slots else bool(found_slots)


def _has_explicit_no_result_capture(source, product, url, run_date, manifest, bodies):
    """Avoid repeat requests for a URL already checked during this Vietnam day.

    The same URL is checked again on the next run/day, so a result published
    later than the previous check is still collected.
    """
    for capture in reversed(manifest.get("captures", [])):
        if (
            capture.get("source") != source
            or capture.get("product") != product
            or capture.get("role") != "RESULT_SEARCH_PAGE"
            or capture.get("requestedUrl") != url
        ):
            continue
        retrieved = capture.get("retrievedAtUtc")
        try:
            captured_day = datetime.fromisoformat(
                retrieved.replace("Z", "+00:00")
            ).astimezone(ZoneInfo("Asia/Ho_Chi_Minh")).date()
        except (AttributeError, ValueError):
            continue
        if captured_day != run_date:
            continue
        body = bodies.get(capture.get("bodyPath", ""))
        if body and _explicit_no_result(body):
            return True
    return False


def _capture_result_page(source, scope, url, manifest, bodies, now, opener_factory=None):
    raw.validate_url(url, source)
    request = urllib.request.Request(url, headers={
        "User-Agent": USER_AGENT,
        "Accept": "text/html,application/xhtml+xml",
        "Cache-Control": "no-cache",
        "Pragma": "no-cache",
        "Accept-Encoding": "identity",
    }, method="GET")
    opener = opener_factory(source) if opener_factory else urllib.request.build_opener(raw.SafeRedirect(source))
    try:
        status, body, headers, final_url = raw.read_response(request, opener, source)
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
        return "FETCH_FAILED", [], [], f"{type(exc).__name__}: {str(exc)[:300]}"

    raw.validate_url(final_url, source)
    body_sha = raw.digest(body)
    capture = {
        "captureId": _capture_id(source, scope, url, body_sha),
        "source": source,
        "product": scope,
        "role": "RESULT_SEARCH_PAGE",
        "classification": "UNPARSED_RESULT_SEARCH_PAGE" if status == 200 else "UNPARSED_HTTP_RESPONSE",
        "parserStatus": "NOT_APPLIED",
        "quorumStatus": "NOT_EVALUATED",
        "canonicalAdmission": False,
        "requestedUrl": url,
        "finalUrl": final_url,
        "httpStatus": status,
        "retrievedAtUtc": raw.iso(now),
        "responseHeaders": raw.safe_headers(headers),
        "bodyBytes": len(body),
        "sha256": body_sha,
        "bodyPath": "raw/" + source + "/" + scope + "/" + body_sha + ".body",
    }
    known = {row.get("captureId") for row in manifest.setdefault("captures", [])}
    if capture["captureId"] not in known:
        bodies[capture["bodyPath"]] = body
        manifest["captures"].append(capture)

    if status != 200:
        # A provider's explicit no-result response is a completed date search,
        # not a verified NOT_PUBLISHED identity and not a missing Draw ID.
        if status == 404 and _explicit_no_result(body):
            return "NO_RESULT_ON_SEARCHED_DATE", [], [], None
        return "HTTP_" + str(status), [], [], None
    if result_parser.is_access_challenge(body):
        return "ACCESS_CHALLENGE", [], [], None
    content_type = capture["responseHeaders"].get("content-type", "")
    if "html" not in content_type.lower():
        return "NON_HTML", [], [], None

    rejections = []
    try:
        candidates = result_parser.parse_capture(
            source, scope, "RESULT_SEARCH_PAGE", body, final_url, rejections,
        )
    except Exception as exc:
        return "PAGE_REJECTED", [], rejections, f"{type(exc).__name__}: {str(exc)[:300]}"

    identities = []
    for candidate in candidates:
        try:
            result_parser.build_observation(capture, candidate, body)
            identities.append((candidate["product_id"], result_parser.normalize_draw_id(candidate["draw_id"])))
        except (KeyError, result_parser.ParseError) as exc:
            rejections.append({
                "source": source, "product": candidate.get("product_id"),
                "drawId": candidate.get("draw_id"), "reason": str(exc),
                "canonicalAdmission": False,
            })
    if identities:
        return "RESULTS_FOUND", identities, rejections, None
    has_rejected_draw_identity = any(item.get("drawId") for item in rejections)
    if _explicit_no_result(body) and not has_rejected_draw_identity:
        # Some XSKT no-result pages still render an empty result-container div.
        # Its missing-table warning is not a rejected draw card.
        return "NO_RESULT_ON_SEARCHED_DATE", [], [], None
    if rejections:
        return "PAGE_REJECTED", [], rejections, "Provider result card(s) were present but rejected by schema/identity validation."
    return "PAGE_REJECTED", [], [], "HTTP 200 HTML did not contain a recognized no-result marker or a complete result card."


def search_result_pages(manifest, bodies, *, now=None, max_dates_per_stream=4, opener_factory=None, sleep_seconds=0.75):
    """Search result pages by date and parse all cards; no anchor/link traversal is performed."""
    if not 1 <= max_dates_per_stream <= 31:
        raise ValueError("max_dates_per_stream must be between 1 and 31.")
    current = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
    today = current.astimezone(ZoneInfo("Asia/Ho_Chi_Minh")).date()
    state = manifest.setdefault("resultSearch", {})
    state["method"] = "DIRECT_DATED_RESULT_PAGE_QUERIES_NO_HTML_LINK_FOLLOWING"
    state.setdefault("parserVersion", result_parser.PARSER_VERSION)
    cursors = state.setdefault("cursors", {})
    parsed, rejected_ids = _load_parsed_ids(manifest, bodies)
    report = {"pagesRequested": 0, "pagesReused": 0, "verifiedTruePagesSkipped": 0, "resultPagesWithCards": 0, "datesWithoutResultCards": 0,
              "providerFailures": 0, "accessChallenges": 0, "streams": {}, "rejectedCards": []}

    def query_page(source, scope, url, day):
        if _has_verified_true_for_date(source, scope, day, url, manifest):
            report["pagesReused"] += 1
            report.setdefault("verifiedTruePagesSkipped", 0)
            report["verifiedTruePagesSkipped"] += 1
            return "VERIFIED_TRUE_RECEIPT_REUSED"
        require_all_slots = day < today
        if _has_complete_existing_date(
            source, scope, day, url, manifest, bodies,
            require_all_slots=require_all_slots,
        ):
            report["pagesReused"] += 1
            return "RESULTS_REUSED_EXISTING"
        if _has_explicit_no_result_capture(
            source, scope, url, today, manifest, bodies
        ):
            report["pagesReused"] += 1
            return "NO_RESULT_REUSED_TODAY"
        result, identities, rejected, error = _capture_result_page(
            source, scope, url, manifest, bodies, current, opener_factory
        )
        report["pagesRequested"] += 1
        report["rejectedCards"].extend(rejected)
        for item in rejected:
            rejected_product = item.get("product")
            rejected_draw_id = item.get("drawId")
            if rejected_product in PRODUCTS and rejected_draw_id is not None:
                try:
                    rejected_ids[source][rejected_product].add(
                        result_parser.normalize_draw_id(str(rejected_draw_id))
                    )
                except result_parser.ParseError:
                    pass
        for product, draw_id in identities:
            parsed[source][product].add(draw_id)
        if result == "RESULTS_FOUND":
            report["resultPagesWithCards"] += 1
        elif result == "NO_RESULT_ON_SEARCHED_DATE":
            report["datesWithoutResultCards"] += 1
        elif result == "ACCESS_CHALLENGE":
            report["accessChallenges"] += 1
        elif result != "PAGE_REJECTED":
            report["providerFailures"] += 1
        if error:
            report["rejectedCards"].append({"source": source, "product": scope, "reason": error})
        time.sleep(max(0.0, sleep_seconds))
        return result

    def blocked_result(value):
        return value in {"ACCESS_CHALLENGE", "FETCH_FAILED", "NON_HTML", "PAGE_REJECTED"} or value.startswith("HTTP_")

    def stream(source, product):
        key = source + "::" + product
        checkpoint = cursors.setdefault(key, {
            "source": source, "product": product,
            "nextDate": (today - timedelta(days=2)).isoformat(),
            "datesSearched": 0, "rawDrawWindowLimit": RAW_DRAW_WINDOW_LIMIT,
        })
        # Remove legacy RAW-depth fields from checkpoints created by earlier PR versions.
        for legacy_key in ("targetMinimum", "targetMaximum", "latestContiguousParsedDrawIds", "targetReached"):
            checkpoint.pop(legacy_key, None)
        checkpoint["rawDrawWindowLimit"] = RAW_DRAW_WINDOW_LIMIT
        anchor = PRODUCT_ANCHORS[product]

        # Daily delta refresh checks today and yesterday. The scheduled run is
        # 07:15 Vietnam time, so yesterday's evening draw is normally the newest
        # published result. Existing complete pages are reused without requests.
        refresh_days = (today - timedelta(days=1), today)
        recent_states = {}
        for refresh_day in refresh_days:
            urls = result_search_urls(source, product, refresh_day)
            recent_states[refresh_day.isoformat()] = [
                query_page(source, product, url, refresh_day) for url in urls
            ]
        current_states = recent_states[today.isoformat()]
        checkpoint["lastCurrentDateChecked"] = today.isoformat()
        checkpoint["recentRefreshStates"] = recent_states
        checkpoint["currentDateStates"] = current_states
        checkpoint["lastUpdatedAtUtc"] = raw.iso(current)

        cursor_day = date.fromisoformat(checkpoint.get("nextDate", (today - timedelta(days=1)).isoformat()))
        if cursor_day >= today - timedelta(days=1):
            cursor_day = today - timedelta(days=2)
        day = cursor_day
        dates = 0
        history_paused = False
        current_blocked = any(
            value in {"ACCESS_CHALLENGE", "FETCH_FAILED", "NON_HTML", "PAGE_REJECTED"}
            or value.startswith("HTTP_")
            for states in recent_states.values()
            for value in states
        )

        # Backfill only older dates. The current date is never consumed by this cursor.
        while (
            not current_blocked
            and dates < max_dates_per_stream
            and day >= anchor
            and len(_observed_draw_ids(parsed[source][product], rejected_ids[source][product])) < RAW_DRAW_WINDOW_LIMIT
        ):
            states = [query_page(source, product, url, day) for url in result_search_urls(source, product, day)]
            checkpoint["lastAttemptedDate"] = day.isoformat()
            active_ids = _observed_draw_ids(parsed[source][product], rejected_ids[source][product])
            checkpoint["parsedDrawIdCount"] = len(parsed[source][product] & active_ids)
            checkpoint["rejectedDrawIdCount"] = len(rejected_ids[source][product] & active_ids)
            checkpoint["uniqueDrawIdsCollected"] = len(active_ids)
            checkpoint["remainingDrawIdsInWindow"] = max(
                0, RAW_DRAW_WINDOW_LIMIT - checkpoint["uniqueDrawIdsCollected"]
            )
            checkpoint["lastUpdatedAtUtc"] = raw.iso(current)
            dates += 1
            if any(blocked_result(value) for value in states):
                checkpoint["nextDate"] = day.isoformat()
                history_paused = True
                break
            checkpoint["lastSearchedDate"] = day.isoformat()
            checkpoint["datesSearched"] += 1
            day -= timedelta(days=1)
            checkpoint["nextDate"] = day.isoformat()

        observed_ids = _observed_draw_ids(parsed[source][product], rejected_ids[source][product])
        checkpoint["parsedDrawIdCount"] = len(parsed[source][product] & observed_ids)
        checkpoint["rejectedDrawIdCount"] = len(rejected_ids[source][product] & observed_ids)
        checkpoint["latestObservedDrawId"] = max(
            observed_ids, key=int
        ) if observed_ids else None
        checkpoint["uniqueDrawIdsCollected"] = len(observed_ids)
        checkpoint["remainingDrawIdsInWindow"] = max(0, RAW_DRAW_WINDOW_LIMIT - len(observed_ids))
        checkpoint["currentDateBlocked"] = current_blocked
        checkpoint["state"] = (
            "RAW_COLLECTION_WINDOW_FILLED" if len(observed_ids) >= RAW_DRAW_WINDOW_LIMIT else
            "PAUSED_PROVIDER_RESPONSE" if (current_blocked or history_paused) else
            "SOURCE_SCAN_ANCHOR_REACHED" if day < anchor else
            "COLLECTING_RAW_DRAW_RECORDS"
        )
        report["streams"][key] = {
            "currentDateChecked": today.isoformat(),
            "currentDateStates": current_states,
            "datesSearchedThisRun": dates,
            "parsedDrawIdCount": len(parsed[source][product]),
            "rejectedDrawIdCount": len(rejected_ids[source][product]),
            "uniqueDrawIdsCollected": len(observed_ids),
            "rawDrawWindowLimit": RAW_DRAW_WINDOW_LIMIT,
            "remainingDrawIdsInWindow": checkpoint["remainingDrawIdsInWindow"],
            "latestObservedDrawId": checkpoint["latestObservedDrawId"],
            "currentDateBlocked": checkpoint["currentDateBlocked"],
            "state": checkpoint["state"], "nextDate": checkpoint["nextDate"],
        }

    for source in ("XSKT_COM_VN", "MINH_NGOC_NET_VN"):
        for product in PRODUCTS:
            stream(source, product)

    # All three providers use independent source × product cursors.
    # Minh Chính dated routes are product-specific; the Lotto route itself
    # yields both 13h and 21h result cards from one captured HTML response.
    for product in PRODUCTS:
        stream("MINH_CHINH", product)

    report["sourceProductCollection"] = {
        source + "::" + product: {
            "parsedDrawIdCount": len(parsed[source][product]),
            "rejectedDrawIdCount": len(rejected_ids[source][product]),
            "uniqueDrawIdsCollected": len(_observed_draw_ids(parsed[source][product], rejected_ids[source][product])),
            "rawDrawWindowLimit": RAW_DRAW_WINDOW_LIMIT,
            "remainingDrawIdsInWindow": max(
                0, RAW_DRAW_WINDOW_LIMIT - len(_observed_draw_ids(parsed[source][product], rejected_ids[source][product]))
            ),
            "latestObservedDrawId": max(
                parsed[source][product] | rejected_ids[source][product], key=int
            ) if (parsed[source][product] | rejected_ids[source][product]) else None,
            "currentDateBlocked": cursors[source + "::" + product].get("currentDateBlocked", False),
            "collectionState": cursors[source + "::" + product].get("state", "COLLECTING_RAW_DRAW_RECORDS"),
        }
        for source in SOURCES for product in PRODUCTS
    }
    manifest["resultSearchRun"] = {
        "capturedAtUtc": raw.iso(current),
        "method": state["method"],
        "pagesRequested": report["pagesRequested"],
        "pagesReused": report["pagesReused"],
        "verifiedTruePagesSkipped": report["verifiedTruePagesSkipped"],
        "resultPagesWithCards": report["resultPagesWithCards"],
        "datesWithoutResultCards": report["datesWithoutResultCards"],
        "providerFailures": report["providerFailures"],
        "accessChallenges": report["accessChallenges"],
        "sourceProductCollection": report["sourceProductCollection"],
        "canonicalRowsCreated": 0, "quorum": "NOT_EVALUATED",
        "trainingAdmission": False,
    }
    return report


def main(argv=None):
    argp = argparse.ArgumentParser(description=__doc__)
    argp.add_argument("--base-archive", type=Path, required=True)
    argp.add_argument("--output-dir", type=Path, required=True)
    argp.add_argument("--max-dates-per-stream", type=int, default=4)
    args = argp.parse_args(argv)
    manifest, bodies = raw.load_archive(args.base_archive)
    report = search_result_pages(manifest, bodies, max_dates_per_stream=args.max_dates_per_stream)
    metadata = {
        "workflow": "LOTOSI Direct Dated Result Search",
        "runId": os.environ.get("GITHUB_RUN_ID"),
        "sourceCommit": raw.source_commit_sha(),
        "capturedAtUtc": raw.iso(),
        "pagesRequested": report["pagesRequested"],
        "sourceProductCollection": report["sourceProductCollection"],
        "canonicalRowsCreated": 0,
        "canonicalAdmission": "NOT_RUN",
        "quorum": "NOT_EVALUATED",
    }
    archive, _, external = raw.write_bundle(manifest, bodies, args.output_dir, metadata)
    print(json.dumps({
        "status": "RAW_RESULT_SEARCH_APPENDED",
        "archiveName": archive.name,
        "archiveBytes": external["archiveBytes"],
        "archiveSha256": external["archiveSha256"],
        "captureCount": external["captureCount"],
        "bodyCount": external["bodyCount"],
        "search": report,
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
