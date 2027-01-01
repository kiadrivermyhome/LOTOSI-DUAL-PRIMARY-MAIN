#!/usr/bin/env python3
"""Append a server Canonical staging snapshot to the existing GitHub history."""
from __future__ import annotations

import argparse
import json
import shutil
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
import build_data_pool as pool
import merge_device_sync as merge


DATABASE_RELATIVE = Path(pool.DATABASE_PATH)
EVIDENCE_CANDIDATES = (
    Path("app_files/master-raw-lake/verified-source-evidence"),
    Path("app_files/immutable-source-evidence"),
)
RAW_CAPTURE_RELATIVE = Path("app_files/master-raw-lake/unparsed-captures")


def staging_inputs(staging_dir: Path) -> tuple[Path, Path, Path]:
    database = staging_dir / DATABASE_RELATIVE
    pool.require(database.is_file(), f"Canonical staging SQLite is missing: {database}")
    evidence = next(
        (staging_dir / path for path in EVIDENCE_CANDIDATES if (staging_dir / path).is_dir()),
        None,
    )
    pool.require(evidence is not None, "Canonical staging verified-evidence directory is missing.")
    raw_capture = staging_dir / RAW_CAPTURE_RELATIVE
    return database, evidence, raw_capture


def build_full_history_pool(
    staging_dir: Path,
    output_dir: Path,
    source_commit: str,
    base_pool: Path | None = None,
) -> dict:
    pool.require(
        len(source_commit) == 40 and all(ch in "0123456789abcdef" for ch in source_commit),
        "source-commit must be a full lowercase Git SHA.",
    )
    pool.require(staging_dir.is_dir(), f"Canonical staging directory does not exist: {staging_dir}")
    pool.require(not output_dir.exists() or not any(output_dir.iterdir()),
                 f"Output directory must be empty: {output_dir}")

    incoming_db, incoming_evidence, incoming_raw = staging_inputs(staging_dir)
    merge.validate_sqlite(incoming_db)
    pool.require(incoming_evidence.is_dir(), "Canonical staging evidence directory is missing.")

    output_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="lotosi-canonical-staging-merge-") as temporary:
        root = Path(temporary)
        if base_pool is not None:
            pool.require(base_pool.is_file(), f"Published base Data Pool is missing: {base_pool}")
            # Validate canonical schema, evidence quorum and the latest-161
            # readiness window before using the published archive as merge base.
            pool.validate_archive(base_pool)
            base = merge.extract_backup_archive(base_pool, root / "base")
            target_db = base["database"]
            target_evidence = base["evidence_dir"]
            target_raw = base["raw_capture_dir"]
            inserted = merge.merge_sqlite(target_db, incoming_db)
            evidence_added = merge.merge_evidence_files(target_evidence, incoming_evidence)
            if incoming_raw.is_dir():
                raw_added = merge.merge_raw_capture_files(target_raw, incoming_raw)
            else:
                raw_added = 0
        else:
            target_root = root / "initial"
            target_db = target_root / DATABASE_RELATIVE
            target_evidence = target_root / pool.EVIDENCE_PREFIX
            target_raw = target_root / pool.RAW_CAPTURE_PREFIX
            target_db.parent.mkdir(parents=True, exist_ok=True)
            target_evidence.mkdir(parents=True, exist_ok=True)
            target_raw.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(incoming_db, target_db)
            for source in incoming_evidence.iterdir():
                if source.is_file():
                    shutil.copyfile(source, target_evidence / source.name)
            raw_added = 0
            if incoming_raw.is_dir():
                raw_added = merge.merge_raw_capture_files(target_raw, incoming_raw)
            inserted = {
                "canonical_draws": 0,
                "canonical_draw_evidence": 0,
                "source_reconciliation_audits": 0,
                "source_reconciliation_source_audits": 0,
            }
            evidence_added = len([item for item in target_evidence.iterdir() if item.is_file()])

        merge.validate_sqlite(target_db)
        archive = output_dir / "LOTOSI_DATA_POOL.zip"
        pool.build_archive(target_db, target_evidence, archive, target_raw)
        manifest = pool.validate_archive(archive)
        digest = manifest["archiveSha256"]
        asset_name = f"LOTOSI_DATA_POOL_{digest[:16]}.zip"
        versioned_archive = output_dir / asset_name
        shutil.copyfile(archive, versioned_archive)
        manifest["sourceCommitSha"] = source_commit
        manifest["archiveName"] = asset_name
        manifest["downloadUrl"] = (
            "https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/"
            f"releases/download/data-pool-current/{asset_name}"
        )
        manifest["integrity"] = (
            "HTTPS download + SHA-256 bundle verification + LOTOSI backup manifest verification"
        )
        manifest["canonicalHistoryPolicy"] = "FULL_VERIFIED_APPEND_ONLY"
        manifest["distributionPolicy"] = "DISTRIBUTION_SLIDING_WINDOW_LATEST_200_PER_PRODUCT"
        manifest["mergedCanonicalStaging"] = {
            "databaseRowsInserted": inserted,
            "evidenceFilesAdded": evidence_added,
            "unparsedRawFilesAdded": raw_added,
            "usedPublishedBasePool": base_pool is not None,
        }
        manifest_path = output_dir / "LOTOSI_DATA_POOL_MANIFEST.json"
        manifest_path.write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
        return {
            "status": "READY",
            "archive": str(versioned_archive),
            "manifest": str(manifest_path),
            "assetName": asset_name,
            "archiveSha256": digest,
            "totalCanonicalRecords": manifest["totalCanonicalRecords"],
            "totalEvidenceReferences": manifest["totalEvidenceReferences"],
            "streamCounts": manifest["streamCounts"],
            "canonicalHistoryPolicy": manifest["canonicalHistoryPolicy"],
            "mergedCanonicalStaging": manifest["mergedCanonicalStaging"],
        }


def main() -> int:
    command = argparse.ArgumentParser(description=__doc__)
    command.add_argument("--staging-dir", type=Path, required=True)
    command.add_argument("--base-pool", type=Path)
    command.add_argument("--output-dir", type=Path, required=True)
    command.add_argument("--source-commit", required=True)
    command.add_argument("--result-json", type=Path, required=True)
    args = command.parse_args()
    result = build_full_history_pool(
        args.staging_dir,
        args.output_dir,
        args.source_commit,
        args.base_pool,
    )
    args.result_json.parent.mkdir(parents=True, exist_ok=True)
    args.result_json.write_text(
        json.dumps(result, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except pool.PoolValidationError as error:
        print(f"CANONICAL_STAGING_MERGE_BLOCKED: {error}", file=sys.stderr)
        raise SystemExit(2)
