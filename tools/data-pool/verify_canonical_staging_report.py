#!/usr/bin/env python3
"""Fail-closed provenance and readiness validator for the manual Data Pool publisher."""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path
from typing import Any

MINIMUM_DRAWS = 161
EXPECTED_STREAMS = {
    "POWER_6_55::EVENING",
    "MAX_3D_PRO::EVENING",
    "MEGA_6_45::EVENING",
    "MAX_3D::EVENING",
    "LOTTO_5_35::ALL_SESSIONS",
}
SHA256 = re.compile(r"^[a-f0-9]{64}$")
GIT_SHA = re.compile(r"^[a-f0-9]{40}$")


class StagingReportRejected(RuntimeError):
    pass


def require(condition: bool, message: str) -> None:
    if not condition:
        raise StagingReportRejected(message)


def _natural_id(value: Any) -> bool:
    return isinstance(value, str) and value.isdigit() and int(value) > 0


def validate_staging_report(
    report: dict[str, Any],
    expected_source_commit: str,
    database_path: Path,
) -> dict[str, Any]:
    require(GIT_SHA.fullmatch(expected_source_commit) is not None,
            "Trusted source run commit is not a full lowercase Git SHA.")
    require(report.get("schemaVersion") == 1, "Unsupported Canonical build report schema.")
    require(report.get("status") == "CANONICAL_SQLITE_V3_READY_AWAITING_MANUAL_RELEASE",
            "Canonical build report is not in the releasable staging state.")
    require(report.get("sourceCommitSha") == expected_source_commit,
            "Canonical build report source commit does not match the trusted successful workflow run.")
    require(report.get("canonicalDatabaseReady") is True, "Canonical SQLite is not ready.")
    require(report.get("dataPoolReady") is True, "Production Data Pool validation is not ready.")
    require(report.get("canonicalAdmission") == "2_OF_4_TRUE_FULL_HISTORY_LATEST_161_CONTIGUOUS",
            "Canonical admission reason does not match the production gate.")
    require(report.get("trainingEligible") is False, "A Data Pool staging artifact must not authorize AI training.")
    require(report.get("releasePublished") is False, "Staging report must not claim a Release was already published.")

    database_sha = report.get("canonicalDatabaseSha256")
    require(isinstance(database_sha, str) and SHA256.fullmatch(database_sha) is not None,
            "Canonical SQLite SHA-256 is missing or invalid.")
    require(isinstance(report.get("canonicalDatabaseBytes"), int) and report["canonicalDatabaseBytes"] > 0,
            "Canonical SQLite byte count is missing or invalid.")
    require(database_path.is_file(), "Canonical SQLite file is missing from the trusted staging artifact.")
    actual_bytes = database_path.stat().st_size
    require(actual_bytes == report["canonicalDatabaseBytes"],
            "Canonical SQLite file size does not match the build report.")
    digest = hashlib.sha256(database_path.read_bytes()).hexdigest()
    require(digest == database_sha,
            "Canonical SQLite file SHA-256 does not match the build report.")
    canonical_rows = report.get("canonicalRowsCreated")
    evidence_refs = report.get("canonicalEvidenceReferences")
    require(isinstance(canonical_rows, int) and canonical_rows >= MINIMUM_DRAWS * len(EXPECTED_STREAMS),
            "Canonical TRUE row count is below the five-stream 161-draw minimum.")
    require(isinstance(evidence_refs, int) and evidence_refs >= canonical_rows * 2,
            "Canonical evidence references do not cover at least two sources per draw.")

    streams = report.get("streams")
    require(isinstance(streams, dict), "Canonical build report has no stream coverage map.")
    require(set(streams) == EXPECTED_STREAMS,
            f"Required five-stream coverage mismatch: {sorted(set(streams)) if isinstance(streams, dict) else 'invalid'}")
    for name in sorted(EXPECTED_STREAMS):
        row = streams[name]
        require(isinstance(row, dict), f"Missing stream diagnostic: {name}")
        observed = row.get("latestObservedDrawId")
        true_id = row.get("latestTrueDrawId")
        require(_natural_id(observed), f"{name}: latest provider-observed Draw ID is missing or invalid.")
        require(_natural_id(true_id), f"{name}: latest TRUE Draw ID is missing or invalid.")
        require(int(observed) == int(true_id), f"{name}: latest TRUE Draw ID does not equal latest provider-observed Draw ID.")
        require(row.get("latestContiguousTrueDrawCount", 0) >= MINIMUM_DRAWS,
                f"{name}: fewer than 161 consecutive TRUE draws from the latest observed ID.")
        require(row.get("minimumRequired") == MINIMUM_DRAWS,
                f"{name}: stream minimum is not fixed at 161.")
        require(row.get("quorumWindowReady") is True, f"{name}: quorum window is not ready.")
        counts = row.get("statusCounts")
        require(isinstance(counts, dict) and counts.get("TRUE", 0) >= MINIMUM_DRAWS,
                f"{name}: fewer than 161 TRUE audit identities.")

    validation = report.get("dataPoolValidation")
    require(isinstance(validation, dict), "Production Data Pool validation report is missing.")
    require(validation.get("status") == "READY", "Production Data Pool validator did not return READY.")
    require(validation.get("minimumDrawsPerStream") == MINIMUM_DRAWS,
            "Production Data Pool validator minimum is not 161.")
    require(validation.get("canonicalHistoryPolicy") == "FULL_VERIFIED_APPEND_ONLY",
            "Production Data Pool does not preserve full append-only Canonical History.")
    require(validation.get("totalCanonicalRecords") == canonical_rows,
            "Production Data Pool record count differs from the Canonical builder report.")
    require(validation.get("totalEvidenceReferences") == evidence_refs,
            "Production Data Pool evidence-reference count differs from the Canonical builder report.")
    validation_streams = validation.get("streamCounts")
    require(isinstance(validation_streams, dict) and set(validation_streams) == EXPECTED_STREAMS,
            "Production Data Pool validation does not contain exactly the five required streams.")
    require(sum(validation_streams.values()) == canonical_rows,
            "Production Data Pool per-stream counts do not sum to the Canonical row count.")
    for name, count in validation_streams.items():
        require(isinstance(count, int) and count >= MINIMUM_DRAWS,
                f"Production Data Pool stream is below 161: {name}={count}")
        require(count == streams[name]["statusCounts"]["TRUE"],
                f"Production Data Pool stream count differs from reconciliation TRUE count: {name}")

    return {
        "status": "CANONICAL_STAGING_PROVENANCE_AND_READINESS_PASS",
        "sourceCommitSha": expected_source_commit,
        "canonicalRows": canonical_rows,
        "evidenceReferences": evidence_refs,
        "fiveStreamsValidated": len(EXPECTED_STREAMS),
        "minimumDrawsPerStream": MINIMUM_DRAWS,
        "trainingEligible": False,
        "releasePublished": False,
    }


def main(argv=None) -> int:
    command = argparse.ArgumentParser(description=__doc__)
    command.add_argument("--report", type=Path, required=True)
    command.add_argument("--source-commit", required=True)
    command.add_argument("--database", type=Path, required=True)
    args = command.parse_args(argv)
    try:
        report = json.loads(args.report.read_text(encoding="utf-8"))
        result = validate_staging_report(report, args.source_commit, args.database)
    except (OSError, json.JSONDecodeError, StagingReportRejected) as error:
        print(f"STAGING_REPORT_REJECTED: {error}", file=sys.stderr)
        return 2
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
