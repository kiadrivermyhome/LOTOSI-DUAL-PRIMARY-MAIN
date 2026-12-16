#!/usr/bin/env python3
"""Append-only GitHub-side collector for UNPARSED index and observed-history evidence."""
from __future__ import annotations
import argparse, hashlib, json, os, urllib.error, urllib.parse, urllib.request, zipfile
from datetime import datetime, timedelta, timezone
from pathlib import Path, PurePosixPath
from typing import Any

SCHEMA_VERSION = 1
RAW_LAKE_TAG = "raw-evidence-lake-current"
MAX_RESPONSE_BYTES = 8 * 1024 * 1024
REQUEST_TIMEOUT_SECONDS = 25
BLOCK_COOLDOWN_HOURS = 6
TRANSIENT_COOLDOWN_MINUTES = 30
PRODUCTION_USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
ALLOWED_HOSTS = {
    "xskt.com.vn", "www.xskt.com.vn",
    "xosominhngoc.net.vn", "www.xosominhngoc.net.vn",
    "minhchinh.com", "www.minhchinh.com",
}
SOURCE_HOSTS = {
    "XSKT_COM_VN": {"xskt.com.vn", "www.xskt.com.vn"},
    "MINH_NGOC_NET_VN": {"xosominhngoc.net.vn", "www.xosominhngoc.net.vn"},
    "MINH_CHINH": {"minhchinh.com", "www.minhchinh.com"},
}
CAPTURED_HEADERS = {
    "content-type", "content-length", "content-encoding", "last-modified",
    "etag", "cache-control", "date", "expires", "vary", "server", "age",
}

# Exact URLs already used by PR #31's verified live-index capture workflow.
# No guessed date routes, pagination URLs, or additional providers are allowed.
TARGETS = [
    ("XSKT_COM_VN", "MEGA_6_45", "xskt_index_mega", "https://xskt.com.vn/xsmega645/200-ngay"),
    ("XSKT_COM_VN", "POWER_6_55", "xskt_index_power", "https://xskt.com.vn/xspower/200-ngay"),
    ("XSKT_COM_VN", "MAX_3D", "xskt_index_max3d", "https://xskt.com.vn/xsmax3d/200-ngay"),
    ("XSKT_COM_VN", "MAX_3D_PRO", "xskt_index_max3dpro", "https://xskt.com.vn/xsmax3dpro/200-ngay"),
    ("XSKT_COM_VN", "LOTTO_5_35", "xskt_index_lotto535", "https://xskt.com.vn/xslotto-5-35/200-ngay"),
    ("MINH_NGOC_NET_VN", "MEGA_6_45", "minhngoc_index_mega", "https://xosominhngoc.net.vn/kqxs-mega-645"),
    ("MINH_NGOC_NET_VN", "POWER_6_55", "minhngoc_index_power", "https://xosominhngoc.net.vn/kqxs-power-655"),
    ("MINH_NGOC_NET_VN", "MAX_3D", "minhngoc_index_max3d", "https://xosominhngoc.net.vn/kqxs-max3d"),
    ("MINH_NGOC_NET_VN", "MAX_3D_PRO", "minhngoc_index_max3dpro", "https://xosominhngoc.net.vn/kqxs-max3d-pro"),
    ("MINH_NGOC_NET_VN", "LOTTO_5_35", "minhngoc_index_lotto535", "https://xosominhngoc.net.vn/kqxs-lotto-535"),
    ("MINH_CHINH", "MEGA_6_45", "minhchinh_index_mega", "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-mega-645.html"),
    ("MINH_CHINH", "POWER_6_55", "minhchinh_index_power", "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-power-655.html"),
    ("MINH_CHINH", "MAX_3D", "minhchinh_index_max3d", "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-max-3d.html"),
    ("MINH_CHINH", "MAX_3D_PRO", "minhchinh_index_max3dpro", "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-max-3d-pro.html"),
    ("MINH_CHINH", "LOTTO_5_35", "minhchinh_index_lotto535", "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html"),
]
TARGETS = [{"source": s, "product": p, "name": n, "url": u} for s, p, n, u in TARGETS]


def now_utc() -> datetime:
    return datetime.now(timezone.utc)


def iso(value: datetime | None = None) -> str:
    return (value or now_utc()).astimezone(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def source_commit_sha() -> str | None:
    # GITHUB_SHA is the PR merge ref on pull_request events. Evidence must be
    # attributed to the exact checked-out PR head via this custom variable.
    return os.environ.get("LOTOSI_SOURCE_COMMIT_SHA") or os.environ.get("GITHUB_SHA")


def parse_time(value: str | None) -> datetime | None:
    try:
        return datetime.fromisoformat(value.replace("Z", "+00:00")).astimezone(timezone.utc) if value else None
    except (TypeError, ValueError):
        return None


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def is_access_challenge_body(body: bytes) -> bool:
    """Mirror the parser's anti-bot markers without importing it (avoids a cycle)."""
    text = body[:200_000].decode("utf-8", "replace").lower()
    return any(marker in text for marker in (
        "đang kiểm tra truy cập",
        "phát hiện nhiều truy cập",
        "access denied",
        "security verification",
        "checking your browser",
        "verify you are human",
    ))


def key(target: dict[str, str]) -> str:
    return f"{target['source']}::{target['product']}::DISCOVERY_INDEX"


def validate_url(url: str, expected_source: str | None = None) -> None:
    parsed = urllib.parse.urlsplit(url)
    host = (parsed.hostname or "").lower()
    allowed_hosts = SOURCE_HOSTS.get(expected_source, ALLOWED_HOSTS)
    if (parsed.scheme.lower() != "https" or host not in allowed_hosts
            or parsed.username is not None or parsed.password is not None
            or parsed.port not in (None, 443) or parsed.fragment):
        raise ValueError(f"URL outside approved HTTPS provider policy: {url}")


def validate_target(target: dict[str, str]) -> None:
    expected = next((item for item in TARGETS if item["name"] == target.get("name")), None)
    if expected is None or any(target.get(field) != expected[field] for field in ("source", "product", "url")):
        raise ValueError(f"Not one of the 15 approved discovery endpoints: {target!r}")
    validate_url(target["url"], target["source"])


def empty_manifest() -> dict[str, Any]:
    stamp = iso()
    return {
        "schemaVersion": SCHEMA_VERSION,
        "lakeId": "LOTOSI_RAW_EVIDENCE_LAKE",
        "lakeKind": "UNPARSED_PROVIDER_SOURCE_EVIDENCE",
        "createdAtUtc": stamp,
        "updatedAtUtc": stamp,
        "policy": {
            "approvedSources": ["XSKT_COM_VN", "MINH_NGOC_NET_VN", "MINH_CHINH"],
            "products": ["MEGA_6_45", "POWER_6_55", "MAX_3D", "MAX_3D_PRO", "LOTTO_5_35"],
            "targetCount": 15,
            "captureRoles": ["DISCOVERY_INDEX", "RESULT_SEARCH_PAGE", "OBSERVED_HISTORY_PAGE"],
            "rawOnly": True,
            "canonicalAdmissionEnabled": False,
            "resultSearchMethod": "Direct dated provider result-page queries; no HTML anchor/link following.",
            "rawDrawIdScope": "Only complete Draw IDs extracted from provider result cards count as draw records; link labels never count as records.",
            "lotto535Slots": ["DAY_13", "NIGHT_21"],
            "noSyntheticDrawIdentity": True,
        },
        "sourceCheckpoints": {},
        "latestAttempts": {},
        "captures": [],
        "verificationReceipts": {},
        "verificationPolicy": {
            "quorum": "2_OF_3_APPROVED_PRIMARY_SOURCES",
            "trueReceiptImmutable": True,
            "reverifyTrueIdentity": False,
            "reverifyPendingOrConflictOnlyWhenEvidenceChanges": True,
            "parsedCaptureCacheBoundToRawSha256": True,
        },
    }


def safe_headers(headers: Any) -> dict[str, str]:
    result = {}
    if headers is not None:
        for name, value in headers.items():
            lowered = str(name).lower()
            if lowered in CAPTURED_HEADERS:
                result[lowered] = str(value)[:4096]
    return result


class SafeRedirect(urllib.request.HTTPRedirectHandler):
    def __init__(self, source: str):
        super().__init__()
        self.source = source

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        validate_url(newurl, self.source)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def read_response(request: urllib.request.Request, opener: Any, source: str):
    try:
        response = opener.open(request, timeout=REQUEST_TIMEOUT_SECONDS)
    except urllib.error.HTTPError as error:
        response = error
    try:
        status = int(response.getcode())
        final_url = response.geturl()
        validate_url(final_url, source)
        body = response.read(MAX_RESPONSE_BYTES + 1)
        if len(body) > MAX_RESPONSE_BYTES:
            raise ValueError(f"Response exceeds {MAX_RESPONSE_BYTES} bytes; refusing a truncated capture.")
        return status, body, response.headers, final_url
    finally:
        try:
            response.close()
        except Exception:
            pass


def capture_entry(target, status, body, headers, timestamp, final_url):
    sha = digest(body)
    return {
        "captureId": f"{target['source']}:{target['product']}:DISCOVERY_INDEX:{sha}",
        "source": target["source"], "product": target["product"],
        "role": "DISCOVERY_INDEX",
        "classification": "UNPARSED_DISCOVERY_INDEX" if status == 200 else "UNPARSED_HTTP_RESPONSE",
        "parserStatus": "NOT_APPLIED", "quorumStatus": "NOT_EVALUATED",
        "canonicalAdmission": False,
        "requestedUrl": target["url"], "finalUrl": final_url,
        "httpStatus": status, "retrievedAtUtc": timestamp,
        "responseHeaders": safe_headers(headers), "bodyBytes": len(body),
        "sha256": sha,
        "bodyPath": f"raw/{target['source']}/{target['product']}/{sha}.body",
    }


def collect_target(target, manifest, bodies, *, now=None, opener=None):
    validate_target(target)
    current = (now or now_utc()).astimezone(timezone.utc)
    timestamp = iso(current)
    checkpoint_key = key(target)
    checkpoints = manifest.setdefault("sourceCheckpoints", {})
    checkpoint = checkpoints.get(checkpoint_key, {})
    # Discovery index pages seed the initial rolling window once. Daily refreshes
    # use dated result pages instead; do not re-request an index already captured.
    existing_index = next((
        row for row in reversed(manifest.get("captures", []))
        if row.get("source") == target["source"]
        and row.get("product") == target["product"]
        and row.get("role") == "DISCOVERY_INDEX"
        and row.get("httpStatus") == 200
        and row.get("bodyPath") in bodies
        and len(bodies[row["bodyPath"]]) == row.get("bodyBytes")
        and digest(bodies[row["bodyPath"]]) == row.get("sha256")
        and not is_access_challenge_body(bodies[row["bodyPath"]])
    ), None)
    if existing_index is not None:
        manifest.setdefault("latestAttempts", {})[checkpoint_key] = {
            "source": target["source"], "product": target["product"],
            "role": "DISCOVERY_INDEX", "requestedUrl": target["url"],
            "checkedAtUtc": timestamp, "httpStatus": 200,
            "state": "INITIAL_INDEX_ALREADY_CAPTURED_NO_REQUEST",
            "reusedRawSha256": existing_index["sha256"],
        }
        return "INITIAL_INDEX_ALREADY_CAPTURED_NO_REQUEST"

    cooldown = parse_time(checkpoint.get("cooldownUntilUtc"))
    if cooldown and cooldown > current:
        manifest.setdefault("latestAttempts", {})[checkpoint_key] = {
            "source": target["source"], "product": target["product"],
            "role": "DISCOVERY_INDEX", "requestedUrl": target["url"],
            "checkedAtUtc": timestamp, "httpStatus": None,
            "state": "SKIPPED_COOLDOWN",
            "reusedRawSha256": checkpoint.get("lastCaptureSha256"),
        }
        return "SKIPPED_COOLDOWN"

    headers = {
        "User-Agent": PRODUCTION_USER_AGENT,
        "Accept": "text/html,application/xhtml+xml",
        "Cache-Control": "no-cache", "Pragma": "no-cache",
        "Accept-Encoding": "identity",
    }
    if checkpoint.get("etag"):
        headers["If-None-Match"] = checkpoint["etag"]
    if checkpoint.get("lastModified"):
        headers["If-Modified-Since"] = checkpoint["lastModified"]
    request = urllib.request.Request(target["url"], headers=headers, method="GET")
    opener = opener or urllib.request.build_opener(SafeRedirect(target["source"]))

    try:
        status, body, response_headers, final_url = read_response(request, opener, target["source"])
        meta = safe_headers(response_headers)
        previous_sha = checkpoint.get("lastCaptureSha256")
        if status == 304:
            checkpoint.update({"lastCheckedAtUtc": timestamp, "lastHttpStatus": 304})
            checkpoint.pop("cooldownUntilUtc", None)
            if meta.get("etag"):
                checkpoint["etag"] = meta["etag"]
            if meta.get("last-modified"):
                checkpoint["lastModified"] = meta["last-modified"]
            checkpoints[checkpoint_key] = checkpoint
            state = "NOT_MODIFIED_REUSED_RAW"
            manifest.setdefault("latestAttempts", {})[checkpoint_key] = {
                "source": target["source"], "product": target["product"],
                "role": "DISCOVERY_INDEX", "requestedUrl": target["url"],
                "finalUrl": final_url, "checkedAtUtc": timestamp,
                "httpStatus": 304, "state": state, "reusedRawSha256": previous_sha,
            }
            return state

        entry = capture_entry(target, status, body, response_headers, timestamp, final_url)
        capture_ids = {row.get("captureId") for row in manifest.setdefault("captures", [])}
        if body and entry["captureId"] not in capture_ids:
            bodies[entry["bodyPath"]] = body
            manifest["captures"].append(entry)
            state = "RAW_CAPTURE_APPENDED"
        elif body:
            state = "RAW_CAPTURE_REUSED"
        else:
            state = "EMPTY_HTTP_RESPONSE_UNPARSED"

        checkpoint.update({"lastCheckedAtUtc": timestamp, "lastHttpStatus": status})
        result_state = state
        access_challenge = status == 200 and is_access_challenge_body(body)
        if access_challenge:
            # HTTP 200 challenge documents are captured as UNPARSED evidence,
            # but they do not count as a successful discovery index and trigger cooldown.
            checkpoint["lastAccessChallengeAtUtc"] = timestamp
            checkpoint["cooldownUntilUtc"] = iso(current + timedelta(hours=BLOCK_COOLDOWN_HOURS))
            result_state = "ACCESS_CHALLENGE_UNPARSED"
        elif status == 200:
            checkpoint["lastSuccessfulHttp200AtUtc"] = timestamp
            checkpoint.pop("cooldownUntilUtc", None)
            if meta.get("etag"):
                checkpoint["etag"] = meta["etag"]
            if meta.get("last-modified"):
                checkpoint["lastModified"] = meta["last-modified"]
            if body:
                checkpoint["lastCaptureSha256"] = entry["sha256"]
        elif status in (403, 429) or status >= 500:
            checkpoint["cooldownUntilUtc"] = iso(current + timedelta(hours=BLOCK_COOLDOWN_HOURS))
        checkpoints[checkpoint_key] = checkpoint
        manifest.setdefault("latestAttempts", {})[checkpoint_key] = {
            "source": target["source"], "product": target["product"],
            "role": "DISCOVERY_INDEX", "requestedUrl": target["url"],
            "finalUrl": final_url, "checkedAtUtc": timestamp,
            "httpStatus": status, "state": result_state, "captureState": state,
            "reusedRawSha256": entry["sha256"] if body else previous_sha,
        }
        return result_state
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as error:
        checkpoint.update({
            "lastCheckedAtUtc": timestamp, "lastHttpStatus": None,
            "cooldownUntilUtc": iso(current + timedelta(minutes=TRANSIENT_COOLDOWN_MINUTES)),
        })
        checkpoints[checkpoint_key] = checkpoint
        manifest.setdefault("latestAttempts", {})[checkpoint_key] = {
            "source": target["source"], "product": target["product"],
            "role": "DISCOVERY_INDEX", "requestedUrl": target["url"],
            "checkedAtUtc": timestamp, "httpStatus": None,
            "state": "FETCH_FAILED_UNPARSED",
            "error": f"{type(error).__name__}: {error}"[:500],
            "reusedRawSha256": checkpoint.get("lastCaptureSha256"),
        }
        return "FETCH_FAILED_UNPARSED"


def load_archive(path: Path | None):
    if path is None:
        return empty_manifest(), {}
    bodies = {}
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)) or "manifest.json" not in names:
            raise ValueError("Base RAW Lake ZIP has duplicate members or no manifest.json.")
        manifest = json.loads(archive.read("manifest.json").decode("utf-8"))
        if manifest.get("schemaVersion") != SCHEMA_VERSION or manifest.get("lakeId") != "LOTOSI_RAW_EVIDENCE_LAKE":
            raise ValueError("Unsupported RAW Lake schema or lake identity.")
        for capture in manifest.get("captures", []):
            body_path = capture.get("bodyPath")
            if not isinstance(body_path, str) or not body_path.startswith("raw/"):
                raise ValueError("Invalid RAW Lake body path.")
            member = PurePosixPath(body_path)
            if member.is_absolute() or ".." in member.parts or body_path not in names:
                raise ValueError("RAW Lake body path is missing or unsafe.")
            body = archive.read(body_path)
            if len(body) != capture.get("bodyBytes") or digest(body) != capture.get("sha256"):
                raise ValueError(f"RAW Lake body SHA-256/size mismatch: {body_path}")
            bodies[body_path] = body
    return manifest, bodies


def write_bundle(manifest, bodies, output_dir: Path, run_metadata):
    output_dir.mkdir(parents=True, exist_ok=True)
    manifest["updatedAtUtc"] = iso()
    manifest["lastRun"] = run_metadata
    manifest["captures"] = sorted(
        manifest.get("captures", []),
        key=lambda x: (x.get("source", ""), x.get("product", ""), x.get("retrievedAtUtc", ""), x.get("sha256", "")),
    )
    internal = output_dir / "manifest.json"
    internal.write_text(json.dumps(manifest, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    temporary_archive = output_dir / "raw-lake.tmp.zip"
    with zipfile.ZipFile(temporary_archive, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        archive.writestr("manifest.json", internal.read_bytes())
        for body_path in sorted(bodies):
            archive.writestr(body_path, bodies[body_path])
    archive_bytes = temporary_archive.read_bytes()
    archive_sha = digest(archive_bytes)
    archive_name = f"LOTOSI_RAW_EVIDENCE_LAKE_{archive_sha[:16]}.zip"
    external = {
        "manifestVersion": 1, "lakeId": "LOTOSI_RAW_EVIDENCE_LAKE",
        "releaseTag": RAW_LAKE_TAG, "archiveName": archive_name,
        "archiveBytes": len(archive_bytes), "archiveSha256": archive_sha,
        "schemaVersion": SCHEMA_VERSION,
        "captureCount": len(manifest.get("captures", [])), "bodyCount": len(bodies),
        "parsedCaptureCacheCount": sum(bool(row.get("_parsedCaptureCache")) for row in manifest.get("captures", [])),
        "verificationReceiptCount": len(manifest.get("verificationReceipts", {})),
        "immutableTrueReceiptCount": sum(
            row.get("status") == "TRUE"
            for row in manifest.get("verificationReceipts", {}).values()
            if isinstance(row, dict)
        ),
        "lastRun": run_metadata, "canonicalAdmissionEnabled": False,
        "notice": "Raw source bytes remain immutable UNPARSED evidence. SHA-bound parser caches and per-draw 2-of-3 receipts are downstream metadata; TRUE receipts are immutable and reused without another source comparison. Canonical admission and AI Training remain separate gated steps.",
    }
    external_path = output_dir / "LOTOSI_RAW_EVIDENCE_LAKE_MANIFEST.json"
    external_path.write_text(json.dumps(external, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    archive_path = output_dir / archive_name
    os.replace(temporary_archive, archive_path)
    return archive_path, external_path, external


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-archive", type=Path)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args(argv)
    manifest, bodies = load_archive(args.base_archive)
    counts = {}
    for target in TARGETS:
        state = collect_target(target, manifest, bodies)
        counts[state] = counts.get(state, 0) + 1
        print(f"{target['source']} {target['product']}: {state}")
    run_metadata = {
        "workflow": "LOTOSI Server-Side Data Ingestion",
        "runId": os.environ.get("GITHUB_RUN_ID"),
        "sourceCommit": source_commit_sha(),
        "capturedAtUtc": iso(), "targetsAttempted": len(TARGETS),
        "states": counts, "canonicalRowsCreated": 0,
        "canonicalAdmission": "NOT_RUN", "quorum": "NOT_EVALUATED",
    }
    archive, _, external = write_bundle(manifest, bodies, args.output_dir, run_metadata)
    print(json.dumps({
        "status": "RAW_LAKE_UPDATED", "archiveName": archive.name,
        "archiveBytes": external["archiveBytes"], "archiveSha256": external["archiveSha256"],
        "captureCount": external["captureCount"], "bodyCount": external["bodyCount"],
        "attemptStates": counts, "canonicalRowsCreated": 0,
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
