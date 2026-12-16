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
MINIMUM_CONTIGUOUS_IDS = 199
TARGET_CONTIGUOUS_IDS = 200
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
        return ["https://www.minhchinh.com/xo-so-dien-toan/" + padded + ".html"]
    raise ValueError("Unapproved LOTOSI source: " + str(source))


def _capture_id(source, scope, url, body_sha):
    url_sha = raw.digest(url.encode("utf-8"))
    return source + ":" + scope + ":RESULT_SEARCH_PAGE:" + url_sha + ":" + body_sha


def _load_parsed_ids(manifest, bodies):
    result = {source: {product: set() for product in PRODUCTS} for source in SOURCES}
    rejected_ids = {source: {product: set() for product in PRODUCTS} for source in SOURCES}
    for capture in manifest.get("captures", []):
        if capture.get("role") != "RESULT_SEARCH_PAGE" or capture.get("httpStatus") != 200:
            continue
        body = bodies.get(capture.get("bodyPath", ""))
        if not body or result_parser.is_access_challenge(body):
            continue
        source, scope = capture.get("source"), capture.get("product")
        if source not in result:
            continue
        try:
            rejected = []
            candidates = result_parser.parse_capture(
                source, scope, "RESULT_SEARCH_PAGE", body,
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


def _contiguous(ids):
    return result_parser.latest_contiguous(sorted(ids, key=int), TARGET_CONTIGUOUS_IDS)


def _contiguous_from_latest_observed(parsed_ids, rejected_ids):
    """Count valid parsed IDs backwards from the newest card ID, including rejected cards."""
    observed = set(parsed_ids) | set(rejected_ids)
    if not observed:
        return 0
    expected = max((int(value) for value in observed))
    parsed = {int(value) for value in parsed_ids}
    count = 0
    while expected in parsed and count < TARGET_CONTIGUOUS_IDS:
        count += 1
        expected -= 1
    return count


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
    if rejections:
        return "PAGE_REJECTED", identities, rejections, None
    return ("RESULTS_FOUND" if identities else "NO_RESULT_ON_SEARCHED_DATE"), identities, rejections, None


def search_result_pages(manifest, bodies, *, now=None, max_dates_per_stream=4, opener_factory=None, sleep_seconds=0.15):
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
    report = {"pagesRequested": 0, "resultPagesWithCards": 0, "datesWithoutResultCards": 0,
              "providerFailures": 0, "accessChallenges": 0, "streams": {}, "rejectedCards": []}

    def query_page(source, scope, url):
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
            "nextDate": (today - timedelta(days=1)).isoformat(),
            "datesSearched": 0, "targetMinimum": MINIMUM_CONTIGUOUS_IDS,
            "targetMaximum": TARGET_CONTIGUOUS_IDS,
        })
        anchor = PRODUCT_ANCHORS[product]

        # Refresh today's result page on every run, independently from historical backfill.
        current_urls = result_search_urls(source, product, today)
        current_states = [query_page(source, product, url) for url in current_urls]
        checkpoint["lastCurrentDateChecked"] = today.isoformat()
        checkpoint["currentDateStates"] = current_states
        checkpoint["lastUpdatedAtUtc"] = raw.iso(current)

        cursor_day = date.fromisoformat(checkpoint.get("nextDate", (today - timedelta(days=1)).isoformat()))
        if cursor_day >= today:
            cursor_day = today - timedelta(days=1)
        day = cursor_day
        dates = 0
        history_paused = False
        current_blocked = any(
            value in {"ACCESS_CHALLENGE", "FETCH_FAILED", "NON_HTML"} or value.startswith("HTTP_")
            for value in current_states
        )

        # Backfill only older dates. The current date is never consumed by this cursor.
        while (
            not current_blocked
            and dates < max_dates_per_stream
            and day >= anchor
            and _contiguous_from_latest_observed(parsed[source][product], rejected_ids[source][product]) < MINIMUM_CONTIGUOUS_IDS
        ):
            states = [query_page(source, product, url) for url in result_search_urls(source, product, day)]
            checkpoint["lastAttemptedDate"] = day.isoformat()
            checkpoint["parsedDrawIdCount"] = len(parsed[source][product])
            checkpoint["rejectedDrawIdCount"] = len(rejected_ids[source][product])
            checkpoint["latestContiguousParsedDrawIds"] = _contiguous_from_latest_observed(
                parsed[source][product], rejected_ids[source][product]
            )
            checkpoint["targetReached"] = checkpoint["latestContiguousParsedDrawIds"] >= MINIMUM_CONTIGUOUS_IDS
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

        checkpoint["parsedDrawIdCount"] = len(parsed[source][product])
        checkpoint["rejectedDrawIdCount"] = len(rejected_ids[source][product])
        checkpoint["latestObservedDrawId"] = max(
            parsed[source][product] | rejected_ids[source][product], key=int
        ) if (parsed[source][product] | rejected_ids[source][product]) else None
        checkpoint["latestContiguousParsedDrawIds"] = _contiguous_from_latest_observed(
            parsed[source][product], rejected_ids[source][product]
        )
        checkpoint["targetReached"] = checkpoint["latestContiguousParsedDrawIds"] >= MINIMUM_CONTIGUOUS_IDS
        checkpoint["state"] = (
            "RESULT_DEPTH_TARGET_REACHED" if checkpoint["targetReached"] else
            "PAUSED_PROVIDER_RESPONSE" if (current_blocked or history_paused) else
            "SOURCE_SCAN_ANCHOR_REACHED_BEFORE_TARGET" if day < anchor else
            "SEARCHING_DATED_RESULT_PAGES"
        )
        report["streams"][key] = {
            "currentDateChecked": today.isoformat(),
            "currentDateStates": current_states,
            "datesSearchedThisRun": dates,
            "parsedDrawIdCount": len(parsed[source][product]),
            "rejectedDrawIdCount": len(rejected_ids[source][product]),
            "latestObservedDrawId": checkpoint["latestObservedDrawId"],
            "latestContiguousParsedDrawIds": checkpoint["latestContiguousParsedDrawIds"],
            "targetReached": checkpoint["targetReached"],
            "state": checkpoint["state"], "nextDate": checkpoint["nextDate"],
        }

    for source in ("XSKT_COM_VN", "MINH_NGOC_NET_VN"):
        for product in PRODUCTS:
            stream(source, product)

    mc_key = "MINH_CHINH::ALL_PRODUCTS"
    mc = cursors.setdefault(mc_key, {
        "source": "MINH_CHINH", "product": "ALL_PRODUCTS",
        "nextDate": (today - timedelta(days=1)).isoformat(), "datesSearched": 0,
        "targetMinimum": MINIMUM_CONTIGUOUS_IDS, "targetMaximum": TARGET_CONTIGUOUS_IDS,
    })

    # The dated Minh Chính page is refreshed for today every run and parsed for all five products.
    current_url = result_search_urls("MINH_CHINH", "MEGA_6_45", today)[0]
    current_state = query_page("MINH_CHINH", "ALL_PRODUCTS", current_url)
    mc["lastCurrentDateChecked"] = today.isoformat()
    mc["currentDateState"] = current_state
    mc["lastUpdatedAtUtc"] = raw.iso(current)

    anchor = min(PRODUCT_ANCHORS.values())
    cursor_day = date.fromisoformat(mc.get("nextDate", (today - timedelta(days=1)).isoformat()))
    if cursor_day >= today:
        cursor_day = today - timedelta(days=1)
    day = cursor_day
    dates = 0
    history_paused = False
    current_blocked = current_state in {"ACCESS_CHALLENGE", "FETCH_FAILED", "NON_HTML"} or current_state.startswith("HTTP_")

    while not current_blocked and dates < max_dates_per_stream and day >= anchor:
        pending = [
            product for product in PRODUCTS
            if _contiguous_from_latest_observed(
                parsed["MINH_CHINH"][product], rejected_ids["MINH_CHINH"][product]
            ) < MINIMUM_CONTIGUOUS_IDS
        ]
        if not pending:
            break
        url = result_search_urls("MINH_CHINH", pending[0], day)[0]
        result = query_page("MINH_CHINH", "ALL_PRODUCTS", url)
        mc["lastAttemptedDate"] = day.isoformat()
        mc["lastUpdatedAtUtc"] = raw.iso(current)
        dates += 1
        if blocked_result(result):
            mc["nextDate"] = day.isoformat()
            history_paused = True
            break
        mc["lastSearchedDate"] = day.isoformat()
        mc["datesSearched"] += 1
        day -= timedelta(days=1)
        mc["nextDate"] = day.isoformat()

    mc["parsedDrawIdCountByProduct"] = {
        product: len(parsed["MINH_CHINH"][product]) for product in PRODUCTS
    }
    mc["rejectedDrawIdCountByProduct"] = {
        product: len(rejected_ids["MINH_CHINH"][product]) for product in PRODUCTS
    }
    mc["latestContiguousParsedDrawIdsByProduct"] = {
        product: _contiguous_from_latest_observed(
            parsed["MINH_CHINH"][product], rejected_ids["MINH_CHINH"][product]
        ) for product in PRODUCTS
    }
    mc["targetReachedByProduct"] = {
        product: mc["latestContiguousParsedDrawIdsByProduct"][product] >= MINIMUM_CONTIGUOUS_IDS
        for product in PRODUCTS
    }
    mc_pending = [product for product in PRODUCTS if not mc["targetReachedByProduct"][product]]
    mc["state"] = (
        "RESULT_DEPTH_TARGET_REACHED" if not mc_pending else
        "PAUSED_PROVIDER_RESPONSE" if (current_blocked or history_paused) else
        "SOURCE_SCAN_ANCHOR_REACHED_BEFORE_TARGET" if day < anchor else
        "SEARCHING_DATED_RESULT_PAGES"
    )
    report["streams"][mc_key] = {
        "currentDateChecked": today.isoformat(),
        "currentDateState": current_state,
        "datesSearchedThisRun": dates,
        "pendingProducts": mc_pending,
        "parsedDrawIdCountByProduct": mc["parsedDrawIdCountByProduct"],
        "rejectedDrawIdCountByProduct": mc["rejectedDrawIdCountByProduct"],
        "latestContiguousParsedDrawIdsByProduct": mc["latestContiguousParsedDrawIdsByProduct"],
        "targetReachedByProduct": mc["targetReachedByProduct"],
        "state": mc["state"], "nextDate": mc["nextDate"],
    }
    report["sourceProductDepth"] = {
        source + "::" + product: {
            "parsedDrawIdCount": len(parsed[source][product]),
            "rejectedDrawIdCount": len(rejected_ids[source][product]),
            "latestObservedDrawId": max(
                parsed[source][product] | rejected_ids[source][product], key=int
            ) if (parsed[source][product] | rejected_ids[source][product]) else None,
            "latestContiguousParsedDrawIds": _contiguous_from_latest_observed(parsed[source][product], rejected_ids[source][product]),
            "targetMinimum": MINIMUM_CONTIGUOUS_IDS,
            "targetMaximum": TARGET_CONTIGUOUS_IDS,
            "targetReached": _contiguous_from_latest_observed(parsed[source][product], rejected_ids[source][product]) >= MINIMUM_CONTIGUOUS_IDS,
        }
        for source in SOURCES for product in PRODUCTS
    }
    manifest["resultSearchRun"] = {
        "capturedAtUtc": raw.iso(current),
        "method": state["method"],
        "pagesRequested": report["pagesRequested"],
        "resultPagesWithCards": report["resultPagesWithCards"],
        "datesWithoutResultCards": report["datesWithoutResultCards"],
        "providerFailures": report["providerFailures"],
        "accessChallenges": report["accessChallenges"],
        "sourceProductDepth": report["sourceProductDepth"],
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
        "sourceCommit": os.environ.get("GITHUB_SHA"),
        "capturedAtUtc": raw.iso(),
        "pagesRequested": report["pagesRequested"],
        "sourceProductDepth": report["sourceProductDepth"],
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
