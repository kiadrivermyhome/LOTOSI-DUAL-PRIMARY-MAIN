#!/usr/bin/env python3
"""Build LOTOSI SQLite v5 with full RAW-window Canonical history and latest-161 readiness.

The resulting directory is staging input for the existing manual
publish-data-pool workflow. This script never publishes a Release or changes APK data.
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import sqlite3
import sys
import tempfile
import uuid
from collections import defaultdict
from dataclasses import asdict
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "data-pool"))

import build_data_pool as pool
import lotosi_raw_lake as raw
import lotosi_server_parser as parser

DATABASE_RELATIVE_PATH = Path("database") / "lotosi-canonical-history.db"
DATABASE_VERSION = 5
POOL_IDS = {
    "POWER_6_55": "POWER_POOL",
    "MAX_3D_PRO": "MAX_3D_PRO_POOL",
    "MEGA_6_45": "MEGA_POOL",
    "MAX_3D": "THREED_SHARED_POOL",
    "LOTTO_5_35": "LOTTO_POOL",
}
SOURCE_ORDER = ("XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN", "VIETVUDANH_GITHUB")


class CanonicalBuildBlocked(RuntimeError):
    pass


def _epoch_ms(iso_value: str) -> int:
    return int(datetime.fromisoformat(iso_value.replace("Z", "+00:00")).timestamp() * 1000)


def _attempt_id(audit: parser.DrawAudit, source_rows: dict[str, parser.ParsedDraw]) -> str:
    ids = sorted(row.evidence_record_id for row in source_rows.values())
    identity = "|".join((audit.product_id, audit.draw_id, audit.draw_date, audit.draw_slot))
    stable = "LOTOSI_SOURCE_RECONCILIATION_V1|" + identity + "|" + "|".join(ids)
    return str(uuid.uuid5(uuid.NAMESPACE_URL, stable))


def _payload_json(product: str, result: dict[str, Any]) -> tuple[str, str]:
    if product in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}:
        payload = {
            "mainNumbers": result["mainNumbers"],
            "specialNumber": result.get("specialNumber"),
        }
        return "NUMBER_DRAW", json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
    if product in {"MAX_3D", "MAX_3D_PRO"}:
        groups = result["prizeGroups"]
        payload = {"prizeGroups": {key: groups[key] for key in sorted(groups)}}
        return "THREE_DIGIT_DRAW", json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
    raise CanonicalBuildBlocked(f"Unsupported Canonical product: {product}")


def _identity_collisions(audits: list[parser.DrawAudit]) -> list[str]:
    """Reject only natural Draw IDs with more than one independently verified TRUE identity."""
    verified: dict[tuple[str, int], set[tuple[str, str]]] = {}
    for audit in audits:
        if audit.status != "TRUE":
            continue
        key = (audit.product_id, int(audit.draw_id))
        verified.setdefault(key, set()).add((audit.draw_date, audit.draw_slot))
    collisions = []
    for (product, draw_id), variants in sorted(verified.items()):
        if len(variants) > 1:
            descriptions = ", ".join(
                f"{draw_date}::{slot}" for draw_date, slot in sorted(variants)
            )
            collisions.append(
                f"{product}/{str(draw_id).zfill(5)}: multiple TRUE date/session identities [{descriptions}]"
            )
    return collisions


def _non_true_identity_aliases(audits: list[parser.DrawAudit]) -> list[str]:
    """Describe unverified date/session aliases retained for audit but excluded from Canonical."""
    variants: dict[
        tuple[str, int],
        dict[tuple[str, str], set[str]],
    ] = {}
    for audit in audits:
        key = (audit.product_id, int(audit.draw_id))
        metadata = (audit.draw_date, audit.draw_slot)
        variants.setdefault(key, {}).setdefault(metadata, set()).add(audit.status)

    aliases = []
    for (product, draw_id), by_metadata in sorted(variants.items()):
        if len(by_metadata) < 2:
            continue
        verified_variants = [
            metadata for metadata, statuses in by_metadata.items()
            if "TRUE" in statuses
        ]
        if len(verified_variants) > 1:
            continue
        descriptions = ", ".join(
            f"{draw_date}::{slot} ({'/'.join(sorted(statuses))})"
            for (draw_date, slot), statuses in sorted(by_metadata.items())
        )
        aliases.append(f"{product}/{str(draw_id).zfill(5)}: {descriptions}")
    return aliases


def _schema(db: sqlite3.Connection) -> None:
    db.execute("PRAGMA foreign_keys=ON")
    db.executescript("""
        CREATE TABLE canonical_draws (
            product_id TEXT NOT NULL,
            draw_id TEXT NOT NULL,
            draw_at_epoch_ms INTEGER NOT NULL,
            draw_slot TEXT NOT NULL,
            pool_id TEXT NOT NULL,
            payload_kind TEXT NOT NULL,
            payload_data TEXT NOT NULL,
            verification_status TEXT NOT NULL CHECK (verification_status = 'TRUE'),
            saved_at_epoch_ms INTEGER,
            PRIMARY KEY (product_id, draw_id)
        );
        CREATE TABLE canonical_draw_evidence (
            product_id TEXT NOT NULL,
            draw_id TEXT NOT NULL,
            draw_at_epoch_ms INTEGER NOT NULL,
            draw_slot TEXT NOT NULL,
            source_id TEXT NOT NULL,
            evidence_sha256 TEXT NOT NULL CHECK (length(evidence_sha256) = 64),
            PRIMARY KEY (product_id, draw_id, source_id),
            FOREIGN KEY (product_id, draw_id)
                REFERENCES canonical_draws(product_id, draw_id)
                ON DELETE RESTRICT
        );
        CREATE INDEX idx_canonical_draws_product_time
            ON canonical_draws(product_id, draw_at_epoch_ms DESC);
        CREATE INDEX idx_canonical_draws_pool_time
            ON canonical_draws(pool_id, draw_at_epoch_ms DESC);
        CREATE TABLE source_reconciliation_audits (
            attempt_id TEXT PRIMARY KEY NOT NULL,
            product_id TEXT NOT NULL,
            draw_id TEXT NOT NULL,
            draw_at_epoch_ms INTEGER,
            draw_slot TEXT,
            evaluated_at_iso TEXT NOT NULL,
            verification_status TEXT,
            training_eligible INTEGER NOT NULL CHECK (training_eligible IN (0, 1)),
            agreeing_sources TEXT NOT NULL,
            dissenting_sources TEXT NOT NULL,
            unusable_sources TEXT NOT NULL,
            verification_reason TEXT NOT NULL,
            detail TEXT NOT NULL
        );
        CREATE TABLE source_reconciliation_source_audits (
            attempt_id TEXT NOT NULL,
            source_id TEXT NOT NULL,
            outcome TEXT NOT NULL,
            evidence_record_id TEXT,
            normalized_result TEXT,
            retrieved_at_iso TEXT,
            parser_version TEXT,
            raw_sha256 TEXT,
            PRIMARY KEY (attempt_id, source_id),
            FOREIGN KEY (attempt_id)
                REFERENCES source_reconciliation_audits(attempt_id)
                ON DELETE RESTRICT,
            CHECK (evidence_record_id IS NULL OR length(evidence_record_id) = 64)
        );
        CREATE INDEX idx_reconciliation_identity
            ON source_reconciliation_audits(
                product_id, draw_id, draw_at_epoch_ms, draw_slot, evaluated_at_iso
            );
    """)
    db.execute(f"PRAGMA user_version={DATABASE_VERSION}")


def _group_records(
    records: list[parser.ParsedDraw],
) -> dict[tuple[str, str, str, str], dict[str, list[parser.ParsedDraw]]]:
    grouped: dict[tuple[str, str, str, str], dict[str, list[parser.ParsedDraw]]] = defaultdict(
        lambda: defaultdict(list)
    )
    for row in records:
        grouped[row.key][row.source].append(row)
    return grouped


def _invalid_sources_for_identity(
    invalid: list[dict[str, Any]],
    audit: parser.DrawAudit,
) -> set[str]:
    result = set()
    for item in invalid:
        if (
            item.get("product") == audit.product_id
            and item.get("drawId") is not None
            and str(item.get("drawId")).isdigit()
            and str(int(item["drawId"])).zfill(5) == audit.draw_id
            and item.get("source") in parser.ACTIVE_SOURCES
        ):
            result.add(item["source"])
    return result


def build_sqlite_database(
    records: list[parser.ParsedDraw],
    audits: list[parser.DrawAudit],
    invalid: list[dict[str, Any]],
    output_path: Path,
) -> dict[str, int]:
    """Create a fresh SQLite v5 database with the exact app table/schema contract."""
    if output_path.exists():
        raise CanonicalBuildBlocked(f"Refusing to overwrite an existing Canonical database: {output_path}")
    collisions = _identity_collisions(audits)
    if collisions:
        raise CanonicalBuildBlocked(
            "Natural Draw ID is associated with more than one date/session: " + "; ".join(collisions[:20])
        )

    rows_by_draw: dict[tuple[str, str], dict[str, list[parser.ParsedDraw]]] = defaultdict(lambda: defaultdict(list))
    for row in records:
        rows_by_draw[(row.product_id, row.draw_id)][row.source].append(row)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    counts = {"canonicalRows": 0, "canonicalEvidenceReferences": 0, "auditAttempts": 0, "sourceAuditRows": 0}
    connection = sqlite3.connect(output_path)
    try:
        _schema(connection)
        connection.execute("BEGIN IMMEDIATE")

        # Store every source-reconciliation attempt, including PENDING and CONFLICT.
        # Only TRUE rows are admitted into canonical_draws.
        for audit in audits:
            key = (audit.product_id, audit.draw_id)
            if audit.status == "TRUE" and audit.metadata_status != "TRUE":
                raise CanonicalBuildBlocked(f"Result TRUE cannot enter Canonical without independent metadata TRUE: {key}")
            by_source = rows_by_draw.get(key, {})
            selected: dict[str, parser.ParsedDraw] = {
                source: parser.representative_source_observation(source_rows)
                for source, source_rows in by_source.items() if source_rows
            }
            attempt_id = _attempt_id(audit, selected)
            all_ids = sorted({
                row.evidence_record_id
                for source_rows in by_source.values()
                for row in source_rows
            })
            if all_ids:
                evaluated_at = max(
                    datetime.fromisoformat(row.retrieved_at_utc.replace("Z", "+00:00"))
                    for source_rows in by_source.values()
                    for row in source_rows
                ).astimezone(timezone.utc).isoformat().replace("+00:00", "Z")
            else:
                raise CanonicalBuildBlocked(
                    f"Reconciliation audit has no source evidence/retrieval timestamp: {key}"
                )
            metadata_verified = (
                audit.metadata_status == "TRUE"
                and bool(audit.draw_date)
                and bool(audit.draw_slot)
            )
            draw_at_ms = (
                _epoch_ms(parser.slot_anchor_utc(audit.draw_date, audit.draw_slot).isoformat())
                if metadata_verified else None
            )
            stored_draw_slot = audit.draw_slot if metadata_verified else None
            agreeing = tuple(sorted(audit.agreeing_sources))
            dissenting = tuple(sorted(audit.dissenting_sources))
            unusable = tuple(sorted(audit.unusable_sources))
            connection.execute(
                """
                INSERT INTO source_reconciliation_audits (
                    attempt_id, product_id, draw_id, draw_at_epoch_ms, draw_slot,
                    evaluated_at_iso, verification_status, training_eligible,
                    agreeing_sources, dissenting_sources, unusable_sources,
                    verification_reason, detail
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?)
                """,
                (
                    attempt_id, audit.product_id, audit.draw_id, draw_at_ms,
                    stored_draw_slot, evaluated_at, audit.status,
                    ",".join(agreeing), ",".join(dissenting), ",".join(unusable),
                    audit.detail, audit.detail,
                ),
            )
            counts["auditAttempts"] += 1

            invalid_sources = _invalid_sources_for_identity(invalid, audit)
            for source in SOURCE_ORDER:
                row = selected.get(source)
                if row is not None:
                    outcome = "CAPTURED"
                elif source in invalid_sources:
                    outcome = "PARSER_REJECTED"
                else:
                    outcome = "NOT_OBSERVED"
                connection.execute(
                    """
                    INSERT INTO source_reconciliation_source_audits (
                        attempt_id, source_id, outcome, evidence_record_id,
                        normalized_result, retrieved_at_iso, parser_version, raw_sha256
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        attempt_id, source, outcome,
                        row.evidence_record_id if row else None,
                        row.normalized_result if row else None,
                        row.retrieved_at_utc if row else None,
                        parser.PARSER_VERSION if row else None,
                        row.raw_sha256 if row else None,
                    ),
                )
                counts["sourceAuditRows"] += 1

            if audit.status != "TRUE":
                continue
            if len(agreeing) < 2:
                raise CanonicalBuildBlocked(f"TRUE audit has fewer than two agreeing sources: {key}")
            if audit.result is None:
                raise CanonicalBuildBlocked(f"TRUE audit has no selected canonical payload: {key}")
            agreeing_rows: dict[str, parser.ParsedDraw] = {}
            for source in agreeing:
                row = selected.get(source)
                if row is None or row.normalized_result != parser.normalized_result(audit.product_id, audit.result):
                    raise CanonicalBuildBlocked(
                        f"TRUE audit does not have a matching immutable source record for {source}: {key}"
                    )
                agreeing_rows[source] = row
            payload_kind, payload_data = _payload_json(audit.product_id, audit.result)
            connection.execute(
                """
                INSERT INTO canonical_draws (
                    product_id, draw_id, draw_at_epoch_ms, draw_slot, pool_id,
                    payload_kind, payload_data, verification_status, saved_at_epoch_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'TRUE', ?)
                """,
                (
                    audit.product_id, audit.draw_id, draw_at_ms, stored_draw_slot,
                    POOL_IDS[audit.product_id], payload_kind, payload_data,
                    max(_epoch_ms(row.retrieved_at_utc) for row in agreeing_rows.values()),
                ),
            )
            counts["canonicalRows"] += 1
            for source, row in agreeing_rows.items():
                connection.execute(
                    """
                    INSERT INTO canonical_draw_evidence (
                        product_id, draw_id, draw_at_epoch_ms, draw_slot,
                        source_id, evidence_sha256
                    ) VALUES (?, ?, ?, ?, ?, ?)
                    """,
                    (
                        audit.product_id, audit.draw_id, draw_at_ms, audit.draw_slot,
                        source, row.evidence_record_id,
                    ),
                )
                counts["canonicalEvidenceReferences"] += 1

        connection.execute("PRAGMA foreign_key_check")
        fk_errors = connection.execute("PRAGMA foreign_key_check").fetchall()
        if fk_errors:
            raise CanonicalBuildBlocked(f"SQLite foreign_key_check failed: {fk_errors[:10]}")
        connection.commit()
        integrity = connection.execute("PRAGMA integrity_check").fetchall()
        if integrity != [("ok",)]:
            raise CanonicalBuildBlocked(f"SQLite integrity_check failed: {integrity}")
        if connection.execute("PRAGMA user_version").fetchone()[0] != DATABASE_VERSION:
            raise CanonicalBuildBlocked("SQLite schema version does not match Android API.")
    except Exception:
        connection.rollback()
        connection.close()
        output_path.unlink(missing_ok=True)
        raise
    else:
        connection.close()
    return counts


def source_window_blockers(source_report: dict[str, Any]) -> list[str]:
    """Require the latest draw whose result-availability time has passed and its 161-ID TRUE suffix."""
    streams = source_report.get("streams")
    if not isinstance(streams, dict):
        return ["Source reconciliation report has no stream diagnostics."]
    expected = set(parser.STREAMS)
    if set(streams) != expected:
        return [f"Required stream set mismatch: expected={sorted(expected)}, actual={sorted(streams)}"]
    blockers: list[str] = []
    if source_report.get("sourceQuorumWindowReady") is not True:
        blockers.append("Global sourceQuorumWindowReady flag is not true.")
    for scope in sorted(expected):
        stream = streams[scope]
        latest_observed = stream.get("latestObservedDrawId")
        # New reports separate future observations from due draws. Retain the
        # legacy fallback for archived reports/tests that predate that field.
        latest_due = (
            stream.get("latestDueDrawId")
            if "latestDueDrawId" in stream
            else latest_observed
        )
        latest_true = stream.get("latestTrueDrawId")
        contiguous = int(stream.get("latestContiguousTrueDrawCount", 0) or 0)
        unclassified = stream.get("unclassifiedLatestObservedDrawIds", [])
        if latest_due is None or not str(latest_due).isdigit():
            blockers.append(
                f"{scope}: no valid draw with a known result-availability time has become due."
            )
        elif latest_true != latest_due:
            blockers.append(
                f"{scope}: latest due draw {latest_due} is not verified TRUE "
                f"(latest due TRUE={latest_true}); Canonical admission is blocked."
            )
        if unclassified:
            blockers.append(
                f"{scope}: newer observed Draw ID(s) {unclassified} have no reliable date/session "
                "to determine whether their result time is due; fail-closed."
            )
        if contiguous < parser.TRAINING_WINDOW_DRAWS:
            blockers.append(
                f"{scope}: only {contiguous} consecutive TRUE IDs from latest due "
                f"Draw ID {latest_due!r}; exactly {parser.TRAINING_WINDOW_DRAWS} required."
            )
        if stream.get("quorumWindowReady") is not True:
            blockers.append(f"{scope}: quorumWindowReady is not true.")
    return blockers



def select_canonical_history(
    audits: list[parser.DrawAudit],
    source_report: dict[str, Any],
) -> tuple[list[parser.DrawAudit], dict[str, dict[str, Any]]]:
    """Keep all observations/TRUE draws in the latest 200-ID RAW window.

    The latest 161 consecutive TRUE natural IDs are a readiness gate and
    immutable Training/Feature snapshot, not a Canonical storage limit.
    """
    blockers = source_window_blockers(source_report)
    if blockers:
        raise CanonicalBuildBlocked("; ".join(blockers[:20]))

    selected_audits: list[parser.DrawAudit] = []
    windows: dict[str, dict[str, Any]] = {}
    streams = source_report.get("streams", {})
    raw_count = parser.RAW_DRAW_WINDOW_SIZE
    training_count = parser.TRAINING_WINDOW_DRAWS

    for scope, (product, slots) in parser.STREAMS.items():
        stream = streams[scope]
        latest_value = str(
            stream.get("latestDueDrawId") or stream["latestObservedDrawId"]
        )
        latest = int(latest_value)
        raw_first = max(1, latest - raw_count + 1)
        training_first = latest - training_count + 1

        # Keep every RAW-window audit identity, including alternate-date PENDING
        # observations. For a natural Draw ID, exactly one TRUE date/session variant
        # is required for Canonical selection; a PENDING/CONFLICT alias cannot veto
        # that verified pair, but two independently TRUE variants remain fatal.
        by_id_variants: dict[str, list[parser.DrawAudit]] = {}
        for audit in audits:
            if audit.product_id != product or audit.draw_slot not in slots:
                continue
            numeric_id = int(audit.draw_id)
            if raw_first <= numeric_id <= latest:
                by_id_variants.setdefault(audit.draw_id, []).append(audit)

        verified_by_id: dict[str, parser.DrawAudit] = {}
        for draw_id, variants in by_id_variants.items():
            verified_variants = [item for item in variants if item.status == "TRUE" and item.metadata_status == "TRUE"]
            if len(verified_variants) > 1:
                raise CanonicalBuildBlocked(
                    f"{scope}: natural Draw ID {draw_id} has multiple TRUE date/session identities."
                )
            if len(verified_variants) == 1:
                verified_by_id[draw_id] = verified_variants[0]

        required_ids = [
            str(value).zfill(5)
            for value in range(training_first, latest + 1)
        ]
        missing = [draw_id for draw_id in required_ids if draw_id not in by_id_variants]
        non_true = [draw_id for draw_id in required_ids if draw_id not in verified_by_id]
        if missing or non_true:
            raise CanonicalBuildBlocked(
                f"{scope}: latest {training_count} Training Draw IDs are not all verified TRUE; "
                f"missing={missing[:10]}, non_true={non_true[:10]}."
            )

        stream_audits = sorted(
            (item for variants in by_id_variants.values() for item in variants),
            key=lambda item: (int(item.draw_id), item.draw_date, item.draw_slot, item.status),
        )
        stream_true = [
            verified_by_id[draw_id]
            for draw_id in sorted(verified_by_id, key=int)
        ]
        if len(stream_true) < training_count:
            raise CanonicalBuildBlocked(
                f"{scope}: only {len(stream_true)} TRUE Canonical rows are available; "
                f"{training_count} are required for readiness."
            )

        selected_audits.extend(stream_audits)
        true_ids = [int(audit.draw_id) for audit in stream_true]
        windows[scope] = {
            "rawWindowMaximumDraws": raw_count,
            "rawWindowFirstDrawId": str(raw_first).zfill(5),
            "latestObservedDrawId": latest_value.zfill(5),
            "canonicalHistoryDrawCount": len(stream_true),
            "canonicalAuditIdentityCount": len(stream_audits),
            "oldestCanonicalDrawId": stream_true[0].draw_id,
            "latestCanonicalDrawId": stream_true[-1].draw_id,
            "trainingWindowDraws": training_count,
            "trainingOldestDrawId": str(training_first).zfill(5),
            "trainingLatestDrawId": latest_value.zfill(5),
            "trainingWindowStatus": "EXACT_161_LATEST_CONSECUTIVE_TRUE",
            "canonicalRetention": "FULL_VERIFIED_HISTORY_APPEND_ONLY",
        }

    expected_minimum = training_count * len(parser.STREAMS)
    observed_training = sum(
        int(row["trainingWindowDraws"]) for row in windows.values()
    )
    if observed_training != expected_minimum:
        raise CanonicalBuildBlocked(
            f"Training snapshot inventory must contain at least {expected_minimum} latest-window rows."
        )
    return selected_audits, windows


def stored_evidence_admission_blockers(
    records: list[parser.ParsedDraw],
    audits: list[parser.DrawAudit],
    manifest: dict[str, Any],
    bodies: dict[str, bytes],
) -> list[str]:
    """Mirror the Kotlin stored-evidence admission checks before SQLite writes."""
    blockers: list[str] = []
    captures = {
        row.get("captureId"): row
        for row in manifest.get("captures", [])
        if row.get("captureId")
    }
    rows_by_draw: dict[tuple[str, str], dict[str, list[parser.ParsedDraw]]] = defaultdict(lambda: defaultdict(list))
    for row in records:
        rows_by_draw[(row.product_id, row.draw_id)][row.source].append(row)

    recomputed = parser.verify_reconciliation(records)
    recomputed_by_key = {(row.product_id, row.draw_id): row for row in recomputed}
    for audit in audits:
        if audit.status != "TRUE":
            continue
        key = (audit.product_id, audit.draw_id)
        verified_again = recomputed_by_key.get(key)
        if (
            verified_again is None
            or verified_again.status != "TRUE"
            or verified_again.metadata_status != "TRUE"
            or audit.metadata_status != "TRUE"
            or verified_again.draw_date != audit.draw_date
            or verified_again.draw_slot != audit.draw_slot
            or verified_again.agreeing_sources != audit.agreeing_sources
            or verified_again.dissenting_sources != audit.dissenting_sources
            or verified_again.unusable_sources != audit.unusable_sources
            or verified_again.result != audit.result
        ):
            blockers.append(f"{key}: result quorum or independent metadata quorum does not reproduce exactly from stored observations.")
            continue

        by_source = rows_by_draw.get(key, {})
        selected_rows = [row for source_rows in by_source.values() for row in source_rows]
        if not selected_rows:
            blockers.append(f"{key}: no source observations are available for stored-evidence admission.")
            continue
        evaluated_at = max(
            datetime.fromisoformat(row.retrieved_at_utc.replace("Z", "+00:00"))
            for row in selected_rows
        ).astimezone(timezone.utc)
        draw_at = parser.slot_anchor_utc(audit.draw_date, audit.draw_slot)

        expected_normalized = parser.normalized_result(audit.product_id, audit.result or {})
        payload_kind, payload_data = _payload_json(audit.product_id, audit.result or {})
        if not pool._payload_is_valid(audit.product_id, payload_kind, payload_data):
            blockers.append(f"{key}: canonical payload fails the production Data Pool schema.")
            continue

        for source in sorted(audit.agreeing_sources):
            source_rows = by_source.get(source, [])
            if not source_rows:
                blockers.append(f"{key}/{source}: no matching source observation is available.")
                continue

            # A provider contributes one vote regardless of how many immutable
            # pages/captures repeat the same draw. The receipt must account for
            # every parsed observation, and each capture must independently pass
            # provenance, chronology, body-integrity and V4 metadata checks.
            expected_evidence_ids = tuple(sorted(
                audit.evidence_record_ids_by_source.get(source, ())
            ))
            actual_evidence_ids = tuple(sorted(
                row.evidence_record_id for row in source_rows
            ))
            if actual_evidence_ids != expected_evidence_ids:
                blockers.append(
                    f"{key}/{source}: source-evidence inventory differs from its reconciliation receipt."
                )
                continue
            if any(row.normalized_result != expected_normalized for row in source_rows):
                blockers.append(
                    f"{key}/{source}: repeated observations from one source disagree with the canonical payload."
                )
                continue

            for row in sorted(
                source_rows,
                key=lambda item: (
                    item.retrieved_at_utc,
                    item.evidence_record_id,
                    item.capture_id,
                ),
            ):
                capture = captures.get(row.capture_id)
                if capture is None:
                    blockers.append(
                        f"{key}/{source}: immutable RAW capture metadata is missing for {row.evidence_record_id}."
                    )
                    continue
                body = bodies.get(capture.get("bodyPath", ""))
                if body is None or not body:
                    blockers.append(
                        f"{key}/{source}: immutable RAW body is missing or empty for {row.evidence_record_id}."
                    )
                    continue
                if parser.sha256(body) != row.raw_sha256 or len(body) != row.raw_bytes:
                    blockers.append(
                        f"{key}/{source}: immutable RAW SHA-256 or byte count does not match observation {row.evidence_record_id}."
                    )
                    continue
                if capture.get("httpStatus") != 200:
                    blockers.append(
                        f"{key}/{source}: stored evidence did not originate from HTTP 200."
                    )
                    continue
                content_type = str(capture.get("responseHeaders", {}).get("content-type", "")).lower()
                if source == "VIETVUDANH_GITHUB":
                    if (
                        capture.get("role") != "VIETVUDANH_JSONL_DATASET"
                        or not any(
                            value in content_type
                            for value in ("text/plain", "application/x-ndjson", "application/json")
                        )
                    ):
                        blockers.append(
                            f"{key}/{source}: stored evidence is not an approved VietVuDanh JSONL response."
                        )
                        continue
                elif "text/html" not in content_type and "application/xhtml+xml" not in content_type:
                    blockers.append(f"{key}/{source}: stored evidence is not an HTML response.")
                    continue
                try:
                    parser.approved_url(source, row.final_url)
                except parser.ParseError as error:
                    blockers.append(f"{key}/{source}: {error}")
                    continue
                retrieved = datetime.fromisoformat(
                    row.retrieved_at_utc.replace("Z", "+00:00")
                ).astimezone(timezone.utc)
                if retrieved < draw_at or retrieved > evaluated_at:
                    blockers.append(f"{key}/{source}: source retrieval chronology failed.")
                    continue
                if not parser.PARSER_VERSION:
                    blockers.append(f"{key}/{source}: parser version is missing.")
                    continue
                encoded = parser.encode_evidence_v4(row)
                if parser.sha256(encoded) != row.evidence_record_id:
                    blockers.append(
                        f"{key}/{source}: V4 immutable evidence metadata ID mismatch."
                    )
    return blockers


def _write_report(output_dir: Path, report: dict[str, Any]) -> None:
    output_dir.mkdir(parents=True, exist_ok=True)
    (output_dir / "LOTOSI_CANONICAL_BUILD_REPORT.json").write_text(
        json.dumps(report, ensure_ascii=False, sort_keys=True, indent=2) + "\n",
        encoding="utf-8",
    )


def build_from_raw_archive(
    base_archive: Path,
    output_dir: Path,
    source_commit: str,
) -> dict[str, Any]:
    if not __import__("re").fullmatch(r"[0-9a-f]{40}", source_commit):
        raise CanonicalBuildBlocked("source-commit must be a full 40-character Git SHA.")
    if output_dir.exists() and any(output_dir.iterdir()):
        raise CanonicalBuildBlocked(f"Output directory must be empty: {output_dir}")
    output_dir.mkdir(parents=True, exist_ok=True)

    manifest, bodies = parser.load_raw_archive(base_archive)
    records, invalid, metadata = parser.parse_raw_manifest(manifest, bodies)
    audits, receipt_stats = parser.verify_with_persisted_receipts(records, manifest)
    metadata["verificationReceiptStats"] = receipt_stats

    with tempfile.TemporaryDirectory(prefix="lotosi-canonical-preflight-") as temporary:
        preflight_dir = Path(temporary) / "preflight"
        source_report = parser.write_staging(records, invalid, audits, metadata, preflight_dir)
        readiness = {
            "schemaVersion": 1,
            "sourceCommitSha": source_commit,
            "sourceObservations": source_report["sourceObservations"],
            "distinctDrawIdentities": source_report["distinctDrawIdentities"],
            "trueIdentities": source_report["trueIdentities"],
            "pendingIdentities": source_report["pendingIdentities"],
            "conflictIdentities": source_report["conflictIdentities"],
            "invalidCaptureOrCardCount": source_report["invalidCaptureOrCardCount"],
            "streams": source_report["streams"],
            "sourceQuorumWindowReady": source_report["sourceQuorumWindowReady"],
            "canonicalDatabaseReady": False,
            "dataPoolReady": False,
            "canonicalRowsCreated": 0,
            "canonicalAdmission": "NOT_RUN",
            "trainingEligible": False,
            "status": "BLOCKED_SOURCE_QUORUM_WINDOW",
            "blockingReasons": [],
        }

        blockers = source_window_blockers(source_report)
        if blockers:
            readiness["blockingReasons"].extend(blockers)
            _write_report(output_dir, readiness)
            _set_github_output(False, readiness["status"])
            return readiness

        # RAW input is a rolling window of up to 200 draws per product.
        # There is no minimum RAW count or RAW continuity gate. Canonical
        # admission is decided only by exact identity, 2-of-4 TRUE, provenance, schema and evidence integrity.
        readiness["rawInputWindow"] = source_report.get("rawCaptureSummary", {}).get("rawDrawWindow", {})

        non_true_aliases = _non_true_identity_aliases(audits)
        readiness["nonTrueNaturalDrawIdAliasCount"] = len(non_true_aliases)
        readiness["nonTrueNaturalDrawIdAliases"] = non_true_aliases[:20]

        collisions = _identity_collisions(audits)
        if collisions:
            readiness["status"] = "BLOCKED_AMBIGUOUS_NATURAL_DRAW_ID"
            readiness["blockingReasons"].append(
                "Natural Draw ID has multiple independently verified TRUE dates/sessions: "
                + "; ".join(collisions[:20])
            )
            _write_report(output_dir, readiness)
            _set_github_output(False, readiness["status"])
            return readiness

        try:
            canonical_audits, canonical_windows = select_canonical_history(audits, source_report)
        except CanonicalBuildBlocked as error:
            readiness["status"] = "BLOCKED_CANONICAL_ROLLING_WINDOW_SELECTION"
            readiness["blockingReasons"].append(str(error))
            _write_report(output_dir, readiness)
            _set_github_output(False, readiness["status"])
            return readiness

        selected_keys = {
            (audit.product_id, audit.draw_id, audit.draw_date, audit.draw_slot)
            for audit in canonical_audits
        }
        canonical_records = [row for row in records if row.key in selected_keys]
        selected_draw_ids = {
            product: {audit.draw_id for audit in canonical_audits if audit.product_id == product}
            for product in parser.PRODUCTS
        }
        canonical_invalid = [
            item for item in invalid
            if item.get("product") in selected_draw_ids
            and item.get("drawId") is not None
            and str(item.get("drawId")).zfill(5) in selected_draw_ids[item["product"]]
        ]
        readiness["canonicalWindowSelection"] = canonical_windows
        readiness["minimumTrainingWindowRows"] = parser.TRAINING_WINDOW_DRAWS * len(parser.STREAMS)
        readiness["canonicalHistoryRetention"] = "FULL_VERIFIED_APPEND_ONLY"
        readiness["canonicalHistoryDrawCounts"] = {
            scope: window["canonicalHistoryDrawCount"]
            for scope, window in canonical_windows.items()
        }

        admission_blockers = stored_evidence_admission_blockers(
            canonical_records, canonical_audits, manifest, bodies
        )
        if admission_blockers:
            readiness["status"] = "BLOCKED_STORED_EVIDENCE_ADMISSION"
            readiness["blockingReasons"].extend(admission_blockers[:100])
            readiness["storedEvidenceAdmissionBlockerCount"] = len(admission_blockers)
            _write_report(output_dir, readiness)
            _set_github_output(False, readiness["status"])
            return readiness

        staged_evidence = preflight_dir / "app_files" / "master-raw-lake" / "verified-source-evidence"
        # Preserve all source observations, verified Canonical rows and immutable
        # evidence in this 200-ID RAW intake window. The 161 latest consecutive
        # TRUE rows gate readiness and form the Training snapshot; they are not
        # a Canonical History retention cap.
        shutil.rmtree(staged_evidence, ignore_errors=True)
        parser.add_raw_blobs(canonical_records, manifest, bodies, preflight_dir)
        final_evidence = output_dir / "app_files" / "master-raw-lake" / "verified-source-evidence"
        final_evidence.parent.mkdir(parents=True, exist_ok=True)
        shutil.copytree(staged_evidence, final_evidence)

        database_path = output_dir / DATABASE_RELATIVE_PATH
        try:
            counts = build_sqlite_database(
                canonical_records, canonical_audits, canonical_invalid, database_path
            )
            # The production Data Pool validator is the final gate for SQLite v4,
            # payload schemas, evidence metadata/raw SHA, 2-source references,
            # natural IDs, chronology, and at least 161 latest consecutive TRUE records per stream.
            with tempfile.TemporaryDirectory(prefix="lotosi-canonical-validate-") as validation:
                validation_archive = Path(validation) / "LOTOSI_DATA_POOL_VALIDATION.zip"
                pool.build_archive(database_path, final_evidence, validation_archive)
                validation_manifest = pool.validate_archive(
                    validation_archive
                )
        except Exception as error:
            database_path.unlink(missing_ok=True)
            shutil.rmtree(output_dir / "app_files", ignore_errors=True)
            readiness["status"] = "BLOCKED_CANONICAL_OR_DATA_POOL_VALIDATION"
            readiness["blockingReasons"].append(f"{type(error).__name__}: {error}")
            _write_report(output_dir, readiness)
            _set_github_output(False, readiness["status"])
            return readiness

    readiness.update({
        "status": "CANONICAL_SQLITE_V4_READY_AWAITING_MANUAL_RELEASE",
        "canonicalDatabaseReady": True,
        "dataPoolReady": True,
        "canonicalRowsCreated": counts["canonicalRows"],
        "canonicalRowsExpected": sum(
            1 for audit in canonical_audits if audit.status == "TRUE"
        ),
        "canonicalWindowSelection": canonical_windows,
        "canonicalEvidenceReferences": counts["canonicalEvidenceReferences"],
        "auditAttempts": counts["auditAttempts"],
        "sourceAuditRows": counts["sourceAuditRows"],
        "canonicalDatabaseBytes": database_path.stat().st_size,
        "canonicalDatabaseSha256": pool.sha256_file(database_path),
        "dataPoolValidation": validation_manifest,
        "canonicalAdmission": "2_OF_4_TRUE_FULL_HISTORY_LATEST_161_CONTIGUOUS",
        "trainingEligible": False,
        "releasePublished": False,
        "notice": "Staging artifact only. The existing manual publish-data-pool workflow must validate source-run provenance before publishing data-pool-current.",
    })
    _write_report(output_dir, readiness)
    _set_github_output(True, readiness["status"])
    return readiness


def _set_github_output(ready: bool, status: str) -> None:
    output = os.environ.get("GITHUB_OUTPUT")
    if output:
        with open(output, "a", encoding="utf-8") as stream:
            stream.write(f"data_pool_ready={'true' if ready else 'false'}\n")
            stream.write(f"canonical_status={status}\n")


def main(argv=None) -> int:
    command = argparse.ArgumentParser(description=__doc__)
    command.add_argument("--base-archive", type=Path, required=True)
    command.add_argument("--output-dir", type=Path, required=True)
    command.add_argument("--source-commit", required=True)
    args = command.parse_args(argv)
    result = build_from_raw_archive(args.base_archive, args.output_dir, args.source_commit)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (CanonicalBuildBlocked, parser.ParseError, pool.PoolValidationError, ValueError, OSError) as error:
        print(f"CANONICAL_BUILD_BLOCKED: {error}", file=sys.stderr)
        _set_github_output(False, "BLOCKED_ERROR")
        raise SystemExit(2)
