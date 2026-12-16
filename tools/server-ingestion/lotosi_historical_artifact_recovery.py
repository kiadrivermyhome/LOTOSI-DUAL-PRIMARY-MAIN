#!/usr/bin/env python3
"""Recover previously saved LOTOSI GitHub source artifacts into the durable RAW Lake.

This is a no-provider-network, raw-only recovery utility. It verifies outer and
inner SHA-256/byte lengths, imports approved-source HTML bodies, preserves GitHub
artifact provenance, and deduplicates exact capture identities. It never treats
probe candidate Draw IDs as results, copies requested Lotto slots as observed
slots, creates 2-of-3 receipts, writes Canonical SQLite, or admits AI training.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import tempfile
import zipfile
from copy import deepcopy
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath
from typing import Any

import lotosi_raw_lake as raw

PRODUCTS = (
    "MEGA_6_45", "POWER_6_55", "MAX_3D", "MAX_3D_PRO", "LOTTO_5_35",
)
ACTIVE_SOURCES = set(raw.SOURCE_HOSTS)
SOURCE_BY_PREFIX = {
    "xskt": "XSKT_COM_VN",
    "minhchinh": "MINH_CHINH",
    "minhngoc": "MINH_NGOC_NET_VN",
}
ALLOWED_ROLES = {"DISCOVERY_INDEX", "OBSERVED_HISTORY_PAGE", "RESULT_SEARCH_PAGE"}


class RecoveryError(ValueError):
    """Raised when an artifact is unsafe, incomplete, or outside the recovery contract."""


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _safe_member(name: Any, members: set[str]) -> str:
    if not isinstance(name, str) or not name:
        raise RecoveryError("Artifact manifest contains an empty file member.")
    path = PurePosixPath(name)
    if path.is_absolute() or ".." in path.parts or name not in members:
        raise RecoveryError(f"Artifact member is missing or unsafe: {name!r}")
    return name


def _source_for(item: dict[str, Any]) -> str:
    source = item.get("source")
    name = str(item.get("name") or item.get("bodyFile") or "").lower()
    if source is None:
        prefix = name.split("_", 1)[0]
        source = SOURCE_BY_PREFIX.get(prefix)
    if source not in ACTIVE_SOURCES:
        raise RecoveryError(f"Capture source is not approved: {source!r}")
    return source


def _infer_scopes(item: dict[str, Any], source: str) -> list[str]:
    explicit = item.get("productIds")
    if explicit:
        if not isinstance(explicit, list) or not all(p in PRODUCTS for p in explicit):
            raise RecoveryError(f"Invalid productIds in artifact item {item.get('name')!r}.")
        scopes = sorted(set(explicit), key=PRODUCTS.index)
        if not scopes:
            raise RecoveryError("An explicit productIds list must not be empty.")
        return scopes

    target = str(item.get("baseTarget") or item.get("name") or item.get("bodyFile") or "").lower()
    if "aggregate" in target or "daily" in target or "index_shared" in target:
        return list(PRODUCTS)
    if "lotto" in target or "lotto535" in target:
        return ["LOTTO_5_35"]
    if "max3dpro" in target or "max_3d_pro" in target or "max-3d-pro" in target:
        return ["MAX_3D_PRO"]
    if "max3d" in target or "max_3d" in target or "max-3d" in target:
        return ["MAX_3D"]
    if "mega" in target:
        return ["MEGA_6_45"]
    if "power" in target:
        return ["POWER_6_55"]
    raise RecoveryError(
        f"Cannot infer a product scope from artifact item {item.get('name')!r}; refusing to invent one."
    )


def _role_for(item: dict[str, Any], capture_kind: str) -> str:
    declared = item.get("endpointRole")
    if declared in ALLOWED_ROLES:
        return str(declared)
    if declared == "DATED_EVIDENCE":
        # App/research captures are date-scoped evidence pages, not discovery indexes.
        return "OBSERVED_HISTORY_PAGE"
    if declared:
        raise RecoveryError(f"Unsupported endpointRole: {declared!r}")
    if capture_kind in {"dated-raw-http-response", "raw-http-response", "live-discovery-index"}:
        return "RESULT_SEARCH_PAGE"
    raise RecoveryError(f"Cannot determine role for capture kind {capture_kind!r}.")


def _capture_id(source: str, product: str, role: str, url: str, body_sha: str) -> str:
    if role == "DISCOVERY_INDEX":
        # Match lotosi_raw_lake.capture_entry() so existing index content deduplicates.
        return f"{source}:{product}:DISCOVERY_INDEX:{body_sha}"
    url_sha = sha256(url.encode("utf-8"))
    # Match lotosi_result_search._capture_id() for dated result pages.
    return f"{source}:{product}:{role}:{url_sha}:{body_sha}"


def _utc(value: Any, fallback: Any = None) -> str:
    value = value or fallback
    if isinstance(value, str) and value:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
        if parsed.tzinfo is None:
            parsed = parsed.replace(tzinfo=timezone.utc)
        return parsed.astimezone(timezone.utc).isoformat().replace("+00:00", "Z")
    if value is not None:
        return datetime.fromtimestamp(int(value), timezone.utc).isoformat().replace("+00:00", "Z")
    raise RecoveryError("Capture timestamp is missing.")


def _artifact_origin(metadata: dict[str, Any]) -> dict[str, Any]:
    return {
        "artifactId": int(metadata["artifactId"]),
        "artifactName": metadata.get("name"),
        "workflowRunId": metadata.get("workflowRunId"),
        "headBranch": metadata.get("headBranch"),
        "headSha": metadata.get("headSha"),
        "kind": metadata.get("kind"),
    }


def _append_capture(
    capture: dict[str, Any],
    body: bytes,
    metadata: dict[str, Any],
    manifest: dict[str, Any],
    bodies: dict[str, bytes],
) -> tuple[str, str]:
    source = capture.get("source")
    product = capture.get("product")
    role = capture.get("role")
    if source not in ACTIVE_SOURCES or product not in PRODUCTS or role not in ALLOWED_ROLES:
        raise RecoveryError("Imported capture has an inactive source, product, or role.")
    requested_url = str(capture.get("requestedUrl") or "")
    final_url = str(capture.get("finalUrl") or requested_url)
    raw.validate_url(requested_url, source)
    raw.validate_url(final_url, source)
    body_sha = str(capture.get("sha256") or "").lower()
    if not re.fullmatch(r"[0-9a-f]{64}", body_sha) or sha256(body) != body_sha:
        raise RecoveryError("Imported capture body SHA-256 is invalid.")
    if int(capture.get("bodyBytes", -1)) != len(body):
        raise RecoveryError("Imported capture body byte count is invalid.")
    body_path = str(capture.get("bodyPath") or "")
    expected_path = f"raw/{source}/{product}/{body_sha}.body"
    if body_path != expected_path:
        raise RecoveryError(f"Unexpected content-addressed body path: {body_path!r}")
    capture_id = str(capture.get("captureId") or "")
    if not capture_id:
        raise RecoveryError("Imported capture has no captureId.")

    capture_list = manifest.setdefault("captures", [])
    existing = next((row for row in capture_list if row.get("captureId") == capture_id), None)
    prior_body = bodies.get(body_path)
    if prior_body is not None and (sha256(prior_body) != body_sha or prior_body != body):
        raise RecoveryError(f"Content-addressed RAW body path collision: {body_path}")

    origin = _artifact_origin(metadata)
    if existing is not None:
        if (
            existing.get("sha256") != body_sha
            or existing.get("bodyPath") != body_path
            or existing.get("source") != source
            or existing.get("product") != product
            or existing.get("role") != role
        ):
            raise RecoveryError(f"Capture ID collision with different capture identity: {capture_id}")
        origins = existing.setdefault("recoveredArtifactOrigins", [])
        if origin not in origins:
            origins.append(origin)
        bodies.setdefault(body_path, body)
        return "REUSED", capture_id

    entry = deepcopy(capture)
    # A cache created on a PR branch is not trusted as the active parser's result.
    # The parser on canonical main will re-parse each recovered body.
    entry.pop("_parsedCaptureCache", None)
    if int(entry.get("httpStatus", 0)) == 200:
        entry["classification"] = {
            "DISCOVERY_INDEX": "UNPARSED_DISCOVERY_INDEX",
            "OBSERVED_HISTORY_PAGE": "UNPARSED_OBSERVED_HISTORY_PAGE",
            "RESULT_SEARCH_PAGE": "UNPARSED_RESULT_SEARCH_PAGE",
        }[role]
    else:
        entry["classification"] = "UNPARSED_HTTP_RESPONSE"
    entry["parserStatus"] = "NOT_APPLIED"
    entry["quorumStatus"] = "NOT_EVALUATED"
    entry["canonicalAdmission"] = False
    entry["originArtifactId"] = origin["artifactId"]
    entry["originArtifactName"] = origin["artifactName"]
    entry["originWorkflowRunId"] = origin["workflowRunId"]
    entry["originBranch"] = origin["headBranch"]
    entry["originHeadSha"] = origin["headSha"]
    entry["recoveredArtifactOrigins"] = [origin]
    bodies[body_path] = body
    capture_list.append(entry)
    return "APPENDED", capture_id


def _record_artifact(
    manifest: dict[str, Any],
    metadata: dict[str, Any],
    digest: str,
    size: int,
    source_items: list[dict[str, Any]],
    appended: list[str],
    reused: list[str],
    extra: dict[str, Any] | None = None,
) -> dict[str, Any]:
    imports = manifest.setdefault("githubSourceArtifactImports", [])
    artifact_id = int(metadata["artifactId"])
    previous = next((x for x in imports if int(x.get("artifactId", -1)) == artifact_id), None)
    if previous:
        if previous.get("outerSha256") != digest:
            raise RecoveryError(f"Artifact ID {artifact_id} was previously recorded with a different digest.")
        return {
            "artifactId": artifact_id,
            "status": "ALREADY_IMPORTED",
            "sourceItems": previous.get("sourceItemCount", 0),
            "capturesAppended": 0,
            "capturesReused": previous.get("captureCount", 0),
        }
    record = {
        **_artifact_origin(metadata),
        "outerSha256": digest,
        "outerBytes": size,
        "sourceItemCount": len(source_items),
        "captureCount": len(set(appended) | set(reused)),
        "capturesAppended": len(appended),
        "capturesReused": len(reused),
        "captureIds": sorted(set(appended) | set(reused)),
        "sourceItems": source_items,
        "importedAtUtc": raw.iso(),
        "networkRequests": 0,
        "canonicalAdmission": False,
        "trainingAdmission": False,
    }
    if extra:
        record.update(extra)
    imports.append(record)
    return {
        "artifactId": artifact_id,
        "status": "IMPORTED",
        "sourceItems": len(source_items),
        "capturesAppended": len(appended),
        "capturesReused": len(reused),
    }


def _verify_outer(artifact_path: Path, metadata: dict[str, Any]) -> tuple[bytes, str]:
    data = artifact_path.read_bytes()
    actual = sha256(data)
    expected = str(metadata.get("sha256") or "").lower()
    if not expected or actual != expected:
        raise RecoveryError(
            f"Outer artifact SHA-256 mismatch for {metadata.get('artifactId')}: expected {expected}, got {actual}."
        )
    if len(data) != int(metadata.get("sizeBytes", -1)):
        raise RecoveryError(f"Outer artifact size mismatch for {metadata.get('artifactId')}.")
    return data, actual


def _import_capture_items(
    archive: zipfile.ZipFile,
    artifact_manifest: dict[str, Any],
    metadata: dict[str, Any],
    manifest: dict[str, Any],
    bodies: dict[str, bytes],
) -> tuple[list[dict[str, Any]], list[str], list[str]]:
    capture_kind = artifact_manifest.get("captureKind")
    allowed_kinds = {"dated-raw-http-response", "raw-http-response", "live-discovery-index"}
    if capture_kind not in allowed_kinds:
        raise RecoveryError(f"Unsupported provider captureKind: {capture_kind!r}.")
    items = artifact_manifest.get("items")
    if not isinstance(items, list) or not items:
        raise RecoveryError("Provider artifact manifest has no capture items.")
    members_list = archive.namelist()
    if len(members_list) != len(set(members_list)):
        raise RecoveryError("Provider artifact ZIP contains duplicate member names.")
    members = set(members_list)
    source_items: list[dict[str, Any]] = []
    appended: list[str] = []
    reused: list[str] = []
    for item in items:
        if not isinstance(item, dict):
            raise RecoveryError("Provider artifact has a non-object manifest item.")
        if not item.get("bodyFile"):
            if not item.get("error"):
                raise RecoveryError(f"Provider item has neither bodyFile nor error: {item.get('name')!r}")
            source = item.get("source")
            if source is None:
                source = _source_for(item)
            if source not in ACTIVE_SOURCES:
                raise RecoveryError(f"Failed request belongs to an unapproved source: {source!r}")
            source_items.append({
                "name": item.get("name"),
                "source": source,
                "requestedUrl": item.get("requestedUrl"),
                "httpStatus": item.get("httpStatus"),
                "status": "FETCH_FAILED_UNCAPTURED",
                "error": str(item.get("error"))[:500],
                "userAgentProfile": item.get("userAgentProfile"),
                "captureIds": [],
            })
            continue
        body_file = _safe_member(item.get("bodyFile"), members)
        body = archive.read(body_file)
        body_sha = str(item.get("sha256") or "").lower()
        if not re.fullmatch(r"[0-9a-f]{64}", body_sha) or sha256(body) != body_sha:
            raise RecoveryError(f"Provider body SHA-256 mismatch: {body_file}")
        if len(body) != int(item.get("bodyBytes", -1)):
            raise RecoveryError(f"Provider body byte count mismatch: {body_file}")
        status = int(item.get("httpStatus", 0))
        content_type = str(
            item.get("contentType")
            or item.get("responseHeaders", {}).get("content-type")
            or ""
        )
        if "html" not in content_type.lower() and "xhtml" not in content_type.lower():
            raise RecoveryError(f"Provider body is not HTML: {body_file}")
        source = _source_for(item)
        requested_url = str(item.get("requestedUrl") or "")
        final_url = str(item.get("finalUrl") or requested_url)
        raw.validate_url(requested_url, source)
        raw.validate_url(final_url, source)
        scopes = _infer_scopes(item, source)
        role = _role_for(item, str(capture_kind))
        retrieved = _utc(
            item.get("retrievedAtUtc"),
            item.get("retrievedAtEpoch") or artifact_manifest.get("capturedAtEpoch"),
        )
        headers = raw.safe_headers(item.get("responseHeaders") or {})
        headers.setdefault("content-type", content_type)
        capture_ids: list[str] = []
        for product in scopes:
            capture_id = _capture_id(source, product, role, requested_url, body_sha)
            capture_ids.append(capture_id)
            body_path = f"raw/{source}/{product}/{body_sha}.body"
            capture = {
                "captureId": capture_id,
                "source": source,
                "product": product,
                "role": role,
                "classification": "UNPARSED_DISCOVERY_INDEX" if role == "DISCOVERY_INDEX" else "UNPARSED_RESULT_SEARCH_PAGE",
                "parserStatus": "NOT_APPLIED",
                "quorumStatus": "NOT_EVALUATED",
                "canonicalAdmission": False,
                "requestedUrl": requested_url,
                "finalUrl": final_url,
                "httpStatus": status,
                "retrievedAtUtc": retrieved,
                "responseHeaders": headers,
                "bodyBytes": len(body),
                "sha256": body_sha,
                "bodyPath": body_path,
                "originBodyFile": body_file,
                "originUserAgentProfile": item.get("userAgentProfile"),
            }
            result, _ = _append_capture(capture, body, metadata, manifest, bodies)
            (appended if result == "APPENDED" else reused).append(capture_id)
        source_items.append({
            "name": item.get("name") or body_file,
            "source": source,
            "productScopes": scopes,
            "role": role,
            "requestedUrl": requested_url,
            "finalUrl": final_url,
            "retrievedAtUtc": retrieved,
            "httpStatus": status,
            "bodyBytes": len(body),
            "sha256": body_sha,
            "originBodyFile": body_file,
            "userAgentProfile": item.get("userAgentProfile"),
            "captureIds": capture_ids,
        })
    return source_items, appended, reused


def _import_history_probe(
    archive: zipfile.ZipFile,
    metadata: dict[str, Any],
    manifest: dict[str, Any],
    bodies: dict[str, bytes],
) -> tuple[list[dict[str, Any]], list[str], list[str]]:
    members_list = archive.namelist()
    if len(members_list) != len(set(members_list)) or "manifest.json" not in members_list:
        raise RecoveryError("History probe ZIP has duplicate members or no manifest.json.")
    members = set(members_list)
    try:
        probe_manifest = json.loads(archive.read("manifest.json").decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise RecoveryError("History probe manifest is invalid.") from exc
    if (
        probe_manifest.get("scope") != "LATEST_VISIBLE_INDEX_ONLY"
        or int(probe_manifest.get("targetDrawsPerProductSource", 0)) != 200
        or probe_manifest.get("deepHistoryPaginationRequired") is not False
    ):
        raise RecoveryError("History probe manifest does not match the approved bounded latest-visible scope.")
    results = probe_manifest.get("results")
    if not isinstance(results, list) or not results:
        raise RecoveryError("History probe manifest has no per-source/product results.")

    source_items: list[dict[str, Any]] = []
    appended: list[str] = []
    reused: list[str] = []
    for result_row in results:
        source = result_row.get("source")
        product = result_row.get("productId")
        if source not in ACTIVE_SOURCES or product not in PRODUCTS:
            raise RecoveryError("History probe contains an unapproved source or product.")
        body_info = result_row.get("rawHtml")
        if not isinstance(body_info, dict) or not body_info.get("file"):
            source_items.append({
                "source": source,
                "product": product,
                "status": "PROBE_BODY_NOT_CAPTURED",
                "candidateDrawIdCount": int(result_row.get("candidateCount", 0)),
                "targetReached": bool(result_row.get("targetReached", False)),
                "candidateDrawIds": list(result_row.get("drawIds", [])),
                "captureIds": [],
            })
            continue
        html_name = _safe_member(body_info.get("file"), members)
        json_name = str(PurePosixPath(html_name).with_suffix(".json"))
        json_name = _safe_member(json_name, members)
        try:
            detail = json.loads(archive.read(json_name).decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise RecoveryError(f"History probe detail JSON is invalid: {json_name}") from exc
        if detail.get("source") != source or detail.get("productId") != product:
            raise RecoveryError(f"History probe source/product metadata mismatch: {json_name}")
        if detail.get("rawHtml", {}).get("file") != html_name:
            raise RecoveryError(f"History probe HTML path mismatch: {json_name}")
        body = archive.read(html_name)
        body_sha = str(body_info.get("sha256") or detail.get("rawHtml", {}).get("sha256") or "").lower()
        body_bytes = int(body_info.get("bytes", detail.get("rawHtml", {}).get("bytes", -1)))
        if sha256(body) != body_sha or len(body) != body_bytes:
            raise RecoveryError(f"History probe HTML body hash/size mismatch: {html_name}")
        status = int(result_row.get("httpStatus", detail.get("httpStatus", 0)))
        requested_url = str(detail.get("indexUrl") or "")
        raw.validate_url(requested_url, source)
        retrieved = _utc(detail.get("requestedAt"), probe_manifest.get("capturedAt"))
        capture_id = _capture_id(source, product, "DISCOVERY_INDEX", requested_url, body_sha)
        body_path = f"raw/{source}/{product}/{body_sha}.body"
        capture = {
            "captureId": capture_id,
            "source": source,
            "product": product,
            "role": "DISCOVERY_INDEX",
            "classification": "UNPARSED_DISCOVERY_INDEX" if status == 200 else "UNPARSED_HTTP_RESPONSE",
            "parserStatus": "NOT_APPLIED",
            "quorumStatus": "NOT_EVALUATED",
            "canonicalAdmission": False,
            "requestedUrl": requested_url,
            "finalUrl": requested_url,
            "httpStatus": status,
            "retrievedAtUtc": retrieved,
            "responseHeaders": {"content-type": "text/html; charset=utf-8"},
            "bodyBytes": len(body),
            "sha256": body_sha,
            "bodyPath": body_path,
            "originBodyFile": html_name,
            "originUserAgentProfile": "HISTORY_PAGINATION_PROBE",
        }
        outcome, _ = _append_capture(capture, body, metadata, manifest, bodies)
        (appended if outcome == "APPENDED" else reused).append(capture_id)
        # Candidate IDs are audit metadata only. The production parser reads HTML.
        source_items.append({
            "source": source,
            "product": product,
            "role": "DISCOVERY_INDEX",
            "requestedUrl": requested_url,
            "retrievedAtUtc": retrieved,
            "httpStatus": status,
            "bodyBytes": len(body),
            "sha256": body_sha,
            "candidateDrawIdCount": int(result_row.get("candidateCount", 0)),
            "targetReached": bool(result_row.get("targetReached", False)),
            "candidateDrawIds": list(result_row.get("drawIds", [])),
            "probeTitle": detail.get("title"),
            "probeReportedUniqueCandidateCount": detail.get("uniqueCandidateCount"),
            "probeClassification": "UNVERIFIED_CANDIDATE_LIST_NOT_ADMISSION",
            "captureIds": [capture_id],
        })
    return source_items, appended, reused


def _import_lotto_session(
    outer: zipfile.ZipFile,
    metadata: dict[str, Any],
    manifest: dict[str, Any],
    bodies: dict[str, bytes],
) -> tuple[list[dict[str, Any]], list[str], list[str], dict[str, Any]]:
    outer_names = outer.namelist()
    if len(outer_names) != len(set(outer_names)) or len(outer_names) != 1:
        raise RecoveryError("Lotto session outer artifact must contain exactly one nested ZIP.")
    nested_bytes = outer.read(outer_names[0])
    try:
        nested = zipfile.ZipFile(__import__("io").BytesIO(nested_bytes))
    except zipfile.BadZipFile as exc:
        raise RecoveryError("Lotto session nested ZIP is invalid.") from exc
    source_items: list[dict[str, Any]] = []
    appended: list[str] = []
    reused: list[str] = []
    with nested:
        names_list = nested.namelist()
        if len(names_list) != len(set(names_list)) or "manifest.json" not in names_list:
            raise RecoveryError("Lotto session nested ZIP has duplicate members or no manifest.")
        members = set(names_list)
        try:
            session_manifest = json.loads(nested.read("manifest.json").decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise RecoveryError("Lotto session manifest is invalid.") from exc
        if (
            session_manifest.get("captureKind") != "lotto-5-35-session-raw-http-poll"
            or session_manifest.get("product") != "LOTTO_5_35"
        ):
            raise RecoveryError("Lotto session artifact has an unsupported capture contract.")
        requested_slot = session_manifest.get("drawSlot")
        if requested_slot not in {"DAY_13", "NIGHT_21"}:
            raise RecoveryError("Lotto session requested slot context is invalid.")
        items = session_manifest.get("items")
        if not isinstance(items, list) or not items:
            raise RecoveryError("Lotto session manifest has no provider responses.")
        for item in items:
            if item.get("product") != "LOTTO_5_35":
                raise RecoveryError("Lotto session item has an unexpected product scope.")
            source = item.get("source")
            if source not in ACTIVE_SOURCES:
                raise RecoveryError("Lotto session item has an unapproved source.")
            if not item.get("bodyFile"):
                source_items.append({
                    "source": source,
                    "product": "LOTTO_5_35",
                    "requestedUrl": item.get("requestedUrl"),
                    "status": "FETCH_FAILED_UNCAPTURED",
                    "captureIds": [],
                })
                continue
            body_file = _safe_member(item.get("bodyFile"), members)
            body = nested.read(body_file)
            body_sha = str(item.get("sha256") or "").lower()
            if sha256(body) != body_sha or len(body) != int(item.get("bodyBytes", -1)):
                raise RecoveryError(f"Lotto session response SHA/size mismatch: {body_file}")
            status = int(item.get("httpStatus", 0))
            content_type = str(item.get("contentType") or "")
            if "html" not in content_type.lower() and "xhtml" not in content_type.lower():
                raise RecoveryError(f"Lotto session response is not HTML: {body_file}")
            requested_url = str(item.get("requestedUrl") or "")
            final_url = str(item.get("finalUrl") or requested_url)
            raw.validate_url(requested_url, source)
            raw.validate_url(final_url, source)
            retrieved = _utc(item.get("retrievedAtEpoch"), session_manifest.get("captureStartedAtVietnam"))
            role = "RESULT_SEARCH_PAGE"
            capture_id = _capture_id(source, "LOTTO_5_35", role, requested_url, body_sha)
            body_path = f"raw/{source}/LOTTO_5_35/{body_sha}.body"
            capture = {
                "captureId": capture_id,
                "source": source,
                "product": "LOTTO_5_35",
                "role": role,
                "classification": "UNPARSED_RESULT_SEARCH_PAGE" if status == 200 else "UNPARSED_HTTP_RESPONSE",
                "parserStatus": "NOT_APPLIED",
                "quorumStatus": "NOT_EVALUATED",
                "canonicalAdmission": False,
                "requestedUrl": requested_url,
                "finalUrl": final_url,
                "httpStatus": status,
                "retrievedAtUtc": retrieved,
                "responseHeaders": {"content-type": content_type},
                "bodyBytes": len(body),
                "sha256": body_sha,
                "bodyPath": body_path,
                "requestedSlotContext": requested_slot,
                "requestedSessionHourVietnam": session_manifest.get("sessionHourVietnam"),
                "slotEvidencePolicy": "REQUESTED_SLOT_IS_NOT_RESULT_EVIDENCE",
                "originBodyFile": body_file,
            }
            outcome, _ = _append_capture(capture, body, metadata, manifest, bodies)
            (appended if outcome == "APPENDED" else reused).append(capture_id)
            source_items.append({
                "source": source,
                "product": "LOTTO_5_35",
                "role": role,
                "requestedUrl": requested_url,
                "finalUrl": final_url,
                "requestedSlotContext": requested_slot,
                "slotEvidencePolicy": "REQUESTED_SLOT_IS_NOT_RESULT_EVIDENCE",
                "retrievedAtUtc": retrieved,
                "httpStatus": status,
                "bodyBytes": len(body),
                "sha256": body_sha,
                "originBodyFile": body_file,
                "captureIds": [capture_id],
            })
    extra = {
        "nestedArchiveName": outer_names[0],
        "nestedArchiveSha256": sha256(nested_bytes),
        "nestedArchiveBytes": len(nested_bytes),
        "requestedLocalDrawDate": session_manifest.get("localDrawDate"),
        "requestedSlotContext": requested_slot,
        "slotEvidencePolicy": "REQUESTED_SLOT_IS_NOT_RESULT_EVIDENCE",
    }
    return source_items, appended, reused, extra


def _import_pr_live_search(
    outer: zipfile.ZipFile,
    metadata: dict[str, Any],
    manifest: dict[str, Any],
    bodies: dict[str, bytes],
) -> tuple[list[dict[str, Any]], list[str], list[str], dict[str, Any]]:
    names_list = outer.namelist()
    if len(names_list) != len(set(names_list)):
        raise RecoveryError("PR live-search artifact has duplicate ZIP members.")
    raw_zips = [
        name for name in names_list
        if name.startswith("lotosi-pr-result-search/") and name.endswith(".zip")
    ]
    external_manifests = [
        name for name in names_list
        if name.endswith("/LOTOSI_RAW_EVIDENCE_LAKE_MANIFEST.json")
    ]
    if len(raw_zips) != 1 or len(external_manifests) != 1:
        raise RecoveryError("PR live-search artifact must have one inner RAW ZIP and one external manifest.")
    nested_bytes = outer.read(raw_zips[0])
    try:
        external = json.loads(outer.read(external_manifests[0]).decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise RecoveryError("PR live-search external RAW manifest is invalid.") from exc
    nested_sha = sha256(nested_bytes)
    if (
        external.get("archiveName") != PurePosixPath(raw_zips[0]).name
        or int(external.get("archiveBytes", -1)) != len(nested_bytes)
        or external.get("archiveSha256") != nested_sha
        or external.get("lakeId") != "LOTOSI_RAW_EVIDENCE_LAKE"
    ):
        raise RecoveryError("PR live-search inner RAW ZIP does not match its external manifest.")
    with tempfile.TemporaryDirectory(prefix="lotosi-pr-raw-") as temp_dir:
        raw_path = Path(temp_dir) / "nested-raw.zip"
        raw_path.write_bytes(nested_bytes)
        nested_manifest, nested_bodies = raw.load_archive(raw_path)
    if nested_manifest.get("lakeId") != "LOTOSI_RAW_EVIDENCE_LAKE":
        raise RecoveryError("PR live-search inner ZIP is not a LOTOSI RAW Lake.")
    inner_captures = nested_manifest.get("captures", [])
    if int(external.get("captureCount", -1)) != len(inner_captures):
        raise RecoveryError("PR live-search inner capture count disagrees with its external manifest.")
    if int(external.get("bodyCount", -1)) != len(nested_bodies):
        raise RecoveryError("PR live-search inner body count disagrees with its external manifest.")

    appended: list[str] = []
    reused: list[str] = []
    source_items: list[dict[str, Any]] = []
    for original in inner_captures:
        capture = deepcopy(original)
        body_path = str(capture.get("bodyPath") or "")
        body = nested_bodies.get(body_path)
        if body is None:
            raise RecoveryError(f"PR live-search capture body missing: {body_path}")
        source = capture.get("source")
        product = capture.get("product")
        role = capture.get("role")
        if source not in ACTIVE_SOURCES or product not in PRODUCTS or role not in ALLOWED_ROLES:
            raise RecoveryError("PR live-search bundle includes an inactive source/product/role.")
        # Validate provider URLs and reparse on canonical main. Never import PR receipts.
        raw.validate_url(str(capture.get("requestedUrl") or ""), source)
        raw.validate_url(str(capture.get("finalUrl") or capture.get("requestedUrl") or ""), source)
        outcome, capture_id = _append_capture(capture, body, metadata, manifest, bodies)
        (appended if outcome == "APPENDED" else reused).append(capture_id)
        source_items.append({
            "source": source,
            "product": product,
            "role": role,
            "captureId": capture_id,
            "bodyPath": body_path,
            "sha256": capture.get("sha256"),
            "httpStatus": capture.get("httpStatus"),
        })

    audit_summary = None
    report_path = "lotosi-pr-reconciliation/LOTOSI_SOURCE_RECONCILIATION_REPORT.json"
    if report_path in names_list:
        try:
            report = json.loads(outer.read(report_path).decode("utf-8"))
            audit_summary = {
                "status": report.get("status", "RESEARCH_ONLY"),
                "sourceObservations": report.get("sourceObservations"),
                "distinctDrawIdentities": report.get("distinctDrawIdentities"),
                "trueIdentities": report.get("trueIdentities"),
                "pendingIdentities": report.get("pendingIdentities"),
                "conflictIdentities": report.get("conflictIdentities"),
                "identityMismatchCount": report.get("identityMismatchCount"),
                "canonicalRowsCreated": report.get("canonicalRowsCreated", 0),
                "dataPoolReady": report.get("dataPoolReady", False),
                "trainingEligible": report.get("trainingEligible", False),
                "streams": report.get("streams"),
                "classification": "RESEARCH_REPORT_ONLY_RECOMPUTE_ON_CANONICAL_MAIN",
            }
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise RecoveryError("PR live-search reconciliation report is invalid JSON.") from exc

    extra = {
        "nestedArchiveName": raw_zips[0],
        "nestedArchiveSha256": nested_sha,
        "nestedArchiveBytes": len(nested_bytes),
        "nestedCaptureCount": len(inner_captures),
        "nestedBodyCount": len(nested_bodies),
        "researchReconciliationSummary": audit_summary,
        "researchReconciliationIsAdmission": False,
    }
    return source_items, appended, reused, extra


def _import_one_artifact(
    artifact_path: Path,
    metadata: dict[str, Any],
    manifest: dict[str, Any],
    bodies: dict[str, bytes],
) -> dict[str, Any]:
    outer_bytes, outer_sha = _verify_outer(artifact_path, metadata)
    imports = manifest.setdefault("githubSourceArtifactImports", [])
    artifact_id = int(metadata["artifactId"])
    previous = next((x for x in imports if int(x.get("artifactId", -1)) == artifact_id), None)
    if previous:
        if previous.get("outerSha256") != outer_sha:
            raise RecoveryError(f"Artifact ID {artifact_id} was previously recorded with a different digest.")
        return {
            "artifactId": artifact_id,
            "kind": metadata.get("kind"),
            "status": "ALREADY_IMPORTED",
            "sourceItems": previous.get("sourceItemCount", 0),
            "capturesAppended": 0,
            "capturesReused": previous.get("captureCount", 0),
        }
    try:
        outer = zipfile.ZipFile(artifact_path)
    except zipfile.BadZipFile as exc:
        raise RecoveryError(f"Artifact {artifact_id} is not a valid ZIP.") from exc

    kind = metadata.get("kind")
    with outer:
        if kind == "provider-capture":
            names = outer.namelist()
            if len(names) != len(set(names)) or "manifest.json" not in names:
                raise RecoveryError(f"Provider artifact {artifact_id} has duplicate members or no manifest.")
            try:
                artifact_manifest = json.loads(outer.read("manifest.json").decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError) as exc:
                raise RecoveryError(f"Provider artifact {artifact_id} manifest is invalid.") from exc
            source_items, appended, reused = _import_capture_items(
                outer, artifact_manifest, metadata, manifest, bodies
            )
            extra = {
                "captureKind": artifact_manifest.get("captureKind"),
                "timezone": artifact_manifest.get("timezone"),
                "targetLocalDate": artifact_manifest.get("targetLocalDate"),
            }
        elif kind == "history-pagination-probe":
            source_items, appended, reused = _import_history_probe(
                outer, metadata, manifest, bodies
            )
            extra = {
                "probePolicy": "LATEST_VISIBLE_INDEX_ONLY",
                "probeCandidateListsAreAdmission": False,
            }
        elif kind == "lotto-session-raw-capture":
            source_items, appended, reused, extra = _import_lotto_session(
                outer, metadata, manifest, bodies
            )
        elif kind == "pr-live-result-search":
            source_items, appended, reused, extra = _import_pr_live_search(
                outer, metadata, manifest, bodies
            )
        else:
            raise RecoveryError(f"Unsupported GitHub artifact kind: {kind!r}.")

    return _record_artifact(
        manifest, metadata, outer_sha, len(outer_bytes),
        source_items, appended, reused, extra,
    )


def recover_artifacts(
    base_archive: Path,
    artifact_dir: Path,
    inventory_path: Path,
    output_dir: Path,
) -> tuple[Path, Path, dict[str, Any], list[dict[str, Any]]]:
    manifest, bodies = raw.load_archive(base_archive)
    inventory = json.loads(inventory_path.read_text(encoding="utf-8"))
    if inventory.get("schemaVersion") not in {1, 2} or not isinstance(inventory.get("artifacts"), list):
        raise RecoveryError("Unsupported GitHub artifact recovery inventory schema.")
    results: list[dict[str, Any]] = []
    for metadata in inventory["artifacts"]:
        artifact_id = int(metadata["artifactId"])
        file_path = artifact_dir / f"{artifact_id}.zip"
        if not file_path.is_file():
            raise RecoveryError(f"Downloaded GitHub artifact {artifact_id} is missing: {file_path}")
        results.append(_import_one_artifact(file_path, metadata, manifest, bodies))

    kind_counts: dict[str, int] = {}
    for row in inventory["artifacts"]:
        kind = str(row.get("kind") or "unknown")
        kind_counts[kind] = kind_counts.get(kind, 0) + 1
    appended = sum(row["capturesAppended"] for row in results)
    reused = sum(row["capturesReused"] for row in results)
    run_metadata = {
        "workflow": "LOTOSI GitHub Source Artifact Recovery",
        "artifactCount": len(inventory["artifacts"]),
        "artifactKindCounts": kind_counts,
        "artifactIds": [int(x["artifactId"]) for x in inventory["artifacts"]],
        "capturesAppended": appended,
        "capturesReused": reused,
        "networkRequests": 0,
        "canonicalRowsCreated": 0,
        "canonicalAdmission": "NOT_RUN",
        "quorum": "NOT_EVALUATED",
        "trainingAdmission": False,
    }
    archive, external_path, external = raw.write_bundle(
        manifest, bodies, output_dir, run_metadata
    )
    return archive, external_path, external, results


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-archive", type=Path, required=True)
    parser.add_argument("--artifact-dir", type=Path, required=True)
    parser.add_argument("--inventory", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args(argv)
    archive, _, external, results = recover_artifacts(
        args.base_archive, args.artifact_dir, args.inventory, args.output_dir
    )
    print(json.dumps({
        "status": "RAW_LAKE_GITHUB_SOURCE_ARTIFACTS_RECOVERED",
        "archiveName": archive.name,
        "archiveBytes": external["archiveBytes"],
        "archiveSha256": external["archiveSha256"],
        "captureCount": external["captureCount"],
        "bodyCount": external["bodyCount"],
        "artifactCount": len(results),
        "artifactResults": results,
        "canonicalRowsCreated": 0,
        "canonicalAdmission": "NOT_RUN",
        "trainingAdmission": False,
        "networkRequests": 0,
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (RecoveryError, ValueError, RuntimeError, KeyError, TypeError, zipfile.BadZipFile) as exc:
        raise SystemExit(f"LOTOSI SOURCE ARTIFACT RECOVERY FAILED: {type(exc).__name__}: {exc}")
