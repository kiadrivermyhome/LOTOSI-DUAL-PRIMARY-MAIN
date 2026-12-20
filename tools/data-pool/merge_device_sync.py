#!/usr/bin/env python3
"""Merge append-only phone snapshots into a verified LOTOSI GitHub data pool."""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sqlite3
import sys
import tempfile
import zipfile
from collections import Counter
from pathlib import Path, PurePosixPath

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
import build_data_pool as pool

DATABASE_PATH = pool.DATABASE_PATH
EVIDENCE_PREFIX = pool.EVIDENCE_PREFIX
LEGACY_EVIDENCE_PREFIX = pool.LEGACY_EVIDENCE_PREFIX
RAW_CAPTURE_PREFIX = pool.RAW_CAPTURE_PREFIX
REQUIRED_TABLES = (
    "canonical_draws",
    "canonical_draw_evidence",
    "source_reconciliation_audits",
    "source_reconciliation_source_audits",
)
TABLE_MERGE_ORDER = (
    "canonical_draws",
    "canonical_draw_evidence",
    "source_reconciliation_audits",
    "source_reconciliation_source_audits",
)


def safe_path(name: str) -> None:
    parsed = PurePosixPath(name)
    pool.require(
        bool(name) and not name.startswith("/") and "\\" not in name
        and all(part not in ("", ".", "..") for part in parsed.parts),
        f"Unsafe archive path: {name!r}",
    )


def extract_backup_archive(archive: Path, destination: Path) -> dict[str, Path]:
    pool.require(archive.is_file() and archive.stat().st_size > 0, f"Phone sync archive is empty: {archive}")
    destination.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(archive, "r") as zf:
        infos = zf.infolist()
        names = [item.filename for item in infos]
        pool.require(len(names) == len(set(names)), f"Duplicate paths in device archive: {archive.name}")
        pool.require(len(names) <= pool.MAX_CONTENT_FILES + 1, "Device archive contains too many files.")
        for name in names:
            safe_path(name)
        pool.require("backup-manifest.json" in names, f"Missing backup manifest: {archive.name}")
        manifest = json.loads(zf.read("backup-manifest.json"))
        pool.require(manifest.get("format") == pool.FORMAT, "Device archive format is not LOTOSI_BACKUP.")
        pool.require(manifest.get("formatVersion") == pool.FORMAT_VERSION, "Unsupported device archive manifest version.")
        entries = manifest.get("contentFiles")
        pool.require(isinstance(entries, list) and entries, "Device archive content manifest is empty.")
        expected = {}
        total = 0
        for entry in entries:
            name = entry.get("path")
            safe_path(name or "")
            allowed_evidence = (
                name.startswith(EVIDENCE_PREFIX) or name.startswith(LEGACY_EVIDENCE_PREFIX)
            )
            allowed_unparsed = name.startswith(RAW_CAPTURE_PREFIX)
            pool.require(
                name == DATABASE_PATH or allowed_evidence or allowed_unparsed,
                f"Device sync contains data outside Canonical History and the typed Master Raw Lake namespaces: {name}",
            )
            size = entry.get("sizeBytes")
            digest = entry.get("sha256")
            pool.require(isinstance(size, int) and 0 <= size <= pool.MAX_CONTENT_FILE_BYTES,
                         f"Invalid device sync file size: {name}")
            pool.require(isinstance(digest, str) and pool.SHA256_RE.fullmatch(digest),
                         f"Invalid device sync file hash: {name}")
            total += size
            pool.require(total <= pool.MAX_TOTAL_CONTENT_BYTES, "Device sync expanded size exceeds limit.")
            pool.require(name in names and name not in expected, f"Missing or duplicate device sync path: {name}")
            body = zf.read(name)
            pool.require(len(body) == size and pool.sha256_bytes(body) == digest,
                         f"Device sync file failed size/SHA-256 validation: {name}")
            expected[name] = (size, digest)

        pool.require(set(names) - {"backup-manifest.json"} == set(expected),
                     "Device sync archive contents do not match its manifest.")
        pool.require(DATABASE_PATH in expected, "Device sync is missing canonical SQLite.")
        evidence_names = [
            name for name in expected
            if name.startswith(EVIDENCE_PREFIX) or name.startswith(LEGACY_EVIDENCE_PREFIX)
        ]
        raw_capture_names = [name for name in expected if name.startswith(RAW_CAPTURE_PREFIX)]
        for name in evidence_names:
            filename = name.removeprefix(EVIDENCE_PREFIX).removeprefix(LEGACY_EVIDENCE_PREFIX)
            pool.require(pool.EVIDENCE_FILE_RE.fullmatch(filename) is not None,
                         f"Unexpected phone verified-evidence file: {name}")
        for name in raw_capture_names:
            filename = name.removeprefix(RAW_CAPTURE_PREFIX)
            pool.require(pool.RAW_CAPTURE_FILE_RE.fullmatch(filename) is not None,
                         f"Unexpected phone UNPARSED capture file: {name}")
        pool.verify_raw_capture_files(zf, raw_capture_names)

        database = destination / DATABASE_PATH
        database.parent.mkdir(parents=True, exist_ok=True)
        database.write_bytes(zf.read(DATABASE_PATH))
        evidence_dir = destination / EVIDENCE_PREFIX
        raw_capture_dir = destination / RAW_CAPTURE_PREFIX
        evidence_dir.mkdir(parents=True, exist_ok=True)
        raw_capture_dir.mkdir(parents=True, exist_ok=True)
        for name in evidence_names:
            filename = name.removeprefix(EVIDENCE_PREFIX).removeprefix(LEGACY_EVIDENCE_PREFIX)
            (evidence_dir / filename).write_bytes(zf.read(name))
        for name in raw_capture_names:
            filename = name.removeprefix(RAW_CAPTURE_PREFIX)
            (raw_capture_dir / filename).write_bytes(zf.read(name))

        validate_sqlite(database)
        return {
            "database": database,
            "evidence_dir": evidence_dir,
            "raw_capture_dir": raw_capture_dir,
            "manifest": manifest,
        }


def validate_sqlite(path: Path) -> None:
    connection = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    try:
        integrity = connection.execute("PRAGMA integrity_check").fetchall()
        pool.require(integrity == [("ok",)], f"SQLite integrity_check failed in {path.name}.")
        version = connection.execute("PRAGMA user_version").fetchone()[0]
        pool.require(version == pool.DATABASE_VERSION, f"Unsupported SQLite schema version {version}.")
        tables = {row[0] for row in connection.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        pool.require(set(REQUIRED_TABLES) <= tables, "Device SQLite is missing canonical/evidence/audit tables.")
        fk_errors = connection.execute("PRAGMA foreign_key_check").fetchall()
        pool.require(not fk_errors, "Device SQLite has foreign-key violations.")
    finally:
        connection.close()


def merge_table(target: sqlite3.Connection, source: sqlite3.Connection, table: str) -> int:
    target_info = target.execute(f'PRAGMA table_info("{table}")').fetchall()
    source_info = source.execute(f'PRAGMA table_info("{table}")').fetchall()
    target_columns = [row[1] for row in target_info]
    source_columns = [row[1] for row in source_info]
    pool.require(target_columns == source_columns, f"SQLite table schema differs for {table}.")
    primary_key = [row[1] for row in sorted(target_info, key=lambda item: item[5]) if row[5] > 0]
    pool.require(primary_key, f"SQLite table {table} has no primary key.")
    columns_sql = ", ".join(f'"{column}"' for column in target_columns)
    placeholders = ", ".join("?" for _ in target_columns)
    where_sql = " AND ".join(f'"{column}" = ?' for column in primary_key)
    inserted = 0

    rows = source.execute(f'SELECT {columns_sql} FROM "{table}"')
    for row in rows:
        by_name = dict(zip(target_columns, row))
        key = tuple(by_name[column] for column in primary_key)
        existing = target.execute(
            f'SELECT {columns_sql} FROM "{table}" WHERE {where_sql}',
            key,
        ).fetchone()
        if existing is not None:
            pool.require(tuple(existing) == tuple(row),
                         f"Immutable data conflict in {table} for key {key!r}.")
            continue
        target.execute(
            f'INSERT INTO "{table}" ({columns_sql}) VALUES ({placeholders})',
            tuple(row),
        )
        inserted += 1
    return inserted


def merge_sqlite(target_path: Path, incoming_path: Path) -> dict[str, int]:
    validate_sqlite(target_path)
    validate_sqlite(incoming_path)
    target = sqlite3.connect(target_path)
    source = sqlite3.connect(f"file:{incoming_path}?mode=ro", uri=True)
    target.execute("PRAGMA foreign_keys=ON")
    try:
        target.execute("BEGIN IMMEDIATE")
        counts = {}
        for table in TABLE_MERGE_ORDER:
            counts[table] = merge_table(target, source, table)
        target.commit()
        target.execute("PRAGMA foreign_key_check")
        pool.require(
            target.execute("PRAGMA foreign_key_check").fetchall() == [],
            "Merged SQLite contains foreign-key violations.",
        )
        return counts
    except Exception:
        target.rollback()
        raise
    finally:
        source.close()
        target.close()


def merge_evidence_files(target_dir: Path, incoming_dir: Path) -> int:
    target_dir.mkdir(parents=True, exist_ok=True)
    copied = 0
    for source in sorted(incoming_dir.iterdir()):
        if not source.is_file():
            continue
        if not pool.EVIDENCE_FILE_RE.fullmatch(source.name):
            raise pool.PoolValidationError(f"Unexpected phone evidence file: {source.name}")
        destination = target_dir / source.name
        if destination.exists():
            pool.require(destination.read_bytes() == source.read_bytes(),
                         f"Immutable evidence file collision: {source.name}")
        else:
            shutil.copyfile(source, destination)
            copied += 1
    return copied



def merge_raw_capture_files(target_dir: Path, incoming_dir: Path) -> int:
    """Append-merge UNPARSED HTTP captures, without parsing or changing their bytes."""
    target_dir.mkdir(parents=True, exist_ok=True)
    copied = 0
    for source in sorted(incoming_dir.iterdir()):
        if not source.is_file():
            continue
        if not pool.RAW_CAPTURE_FILE_RE.fullmatch(source.name):
            raise pool.PoolValidationError(f"Unexpected phone UNPARSED Raw Lake file: {source.name}")
        destination = target_dir / source.name
        if destination.exists():
            if source.name.endswith(".body.gz"):
                try:
                    pool.require(
                        __import__("gzip").decompress(destination.read_bytes()) ==
                        __import__("gzip").decompress(source.read_bytes()),
                        f"Immutable UNPARSED body collision: {source.name}",
                    )
                except (OSError, EOFError) as exc:
                    raise pool.PoolValidationError(
                        f"Cannot verify UNPARSED body collision {source.name}: {exc}"
                    ) from exc
            else:
                pool.require(destination.read_bytes() == source.read_bytes(),
                             f"Immutable UNPARSED capture metadata collision: {source.name}")
        else:
            shutil.copyfile(source, destination)
            copied += 1
    return copied


def stream_counts(database: Path) -> dict[str, int]:
    connection = sqlite3.connect(f"file:{database}?mode=ro", uri=True)
    try:
        rows = connection.execute(
            "SELECT product_id, draw_slot, COUNT(*) FROM canonical_draws "
            "WHERE verification_status='TRUE' GROUP BY product_id, draw_slot"
        ).fetchall()
    finally:
        connection.close()
    counts = {scope: 0 for scope in pool.STREAMS}
    for product, slot, count in rows:
        scope = pool._stream_scope(product, slot)
        pool.require(scope in counts, f"Unexpected canonical product stream in phone sync: {product}::{slot}")
        counts[scope] += count
    return counts



def retain_latest_canonical_window(database: Path, evidence_dir: Path) -> dict[str, dict[str, str | int]]:
    """Publish exactly the latest 161 consecutive TRUE draws per stream.

    Phone databases remain append-only and may contain older Canonical history.
    The public GitHub Data Pool is a rolling snapshot, not the device's full
    local history. This function trims only the temporary server-side merge
    workspace used to build that published snapshot.
    """
    connection = sqlite3.connect(database)
    connection.execute("PRAGMA foreign_keys=ON")
    selected_by_scope: dict[str, list[tuple[str, str, int, str]]] = {
        scope: [] for scope in pool.STREAMS
    }
    retention_report: dict[str, dict[str, str | int]] = {}
    try:
        rows = connection.execute(
            """
            SELECT product_id, draw_id, draw_at_epoch_ms, draw_slot
            FROM canonical_draws
            WHERE verification_status='TRUE'
            """
        ).fetchall()
        grouped: dict[str, list[tuple[str, str, int, str]]] = {
            scope: [] for scope in pool.STREAMS
        }
        seen_ids: dict[str, set[int]] = {scope: set() for scope in pool.STREAMS}
        for product, draw_id, draw_at_ms, draw_slot in rows:
            scope = pool._stream_scope(product, draw_slot)
            pool.require(scope in grouped, f"Unexpected Canonical stream in merged phone pool: {scope}")
            pool.require(isinstance(draw_id, str) and draw_id.isdigit() and int(draw_id) > 0,
                         f"Non-natural Canonical Draw ID in {scope}: {draw_id!r}")
            numeric_id = int(draw_id)
            pool.require(numeric_id not in seen_ids[scope],
                         f"Duplicate natural Draw ID in merged Canonical stream {scope}: {draw_id}")
            seen_ids[scope].add(numeric_id)
            grouped[scope].append((product, draw_id, int(draw_at_ms), draw_slot))

        for scope, values in grouped.items():
            ordered = sorted(values, key=lambda item: int(item[1]))
            pool.require(
                len(ordered) >= pool.CANONICAL_DRAWS_PER_STREAM,
                f"{scope}: only {len(ordered)} verified TRUE draws; "
                f"{pool.CANONICAL_DRAWS_PER_STREAM} are required.",
            )
            latest_window = ordered[-pool.CANONICAL_DRAWS_PER_STREAM:]
            numeric_ids = [int(item[1]) for item in latest_window]
            pool.require(
                all(right == left + 1 for left, right in zip(numeric_ids, numeric_ids[1:])),
                f"{scope}: latest 161 verified TRUE Draw IDs contain a gap; refusing to publish.",
            )
            selected_by_scope[scope] = latest_window
            retention_report[scope] = {
                "observedCanonicalRows": len(ordered),
                "publishedCanonicalRows": len(latest_window),
                "oldestDrawId": latest_window[0][1],
                "latestDrawId": latest_window[-1][1],
            }

        selected = [row for rows_for_scope in selected_by_scope.values() for row in rows_for_scope]
        connection.execute("BEGIN IMMEDIATE")
        connection.execute(
            """
            CREATE TEMP TABLE retained_canonical_identity (
                product_id TEXT NOT NULL,
                draw_id TEXT NOT NULL,
                draw_at_epoch_ms INTEGER NOT NULL,
                draw_slot TEXT NOT NULL,
                PRIMARY KEY (product_id, draw_id, draw_at_epoch_ms, draw_slot)
            )
            """
        )
        connection.executemany(
            "INSERT INTO retained_canonical_identity VALUES (?, ?, ?, ?)",
            selected,
        )

        # Remove child references before old canonical rows. This occurs only in
        # the temporary GitHub publication workspace; APK history is untouched.
        connection.execute(
            """
            DELETE FROM canonical_draw_evidence
            WHERE NOT EXISTS (
                SELECT 1 FROM retained_canonical_identity AS keep
                WHERE keep.product_id = canonical_draw_evidence.product_id
                  AND keep.draw_id = canonical_draw_evidence.draw_id
                  AND keep.draw_at_epoch_ms = canonical_draw_evidence.draw_at_epoch_ms
                  AND keep.draw_slot = canonical_draw_evidence.draw_slot
            )
            """
        )
        connection.execute(
            """
            DELETE FROM canonical_draws
            WHERE NOT EXISTS (
                SELECT 1 FROM retained_canonical_identity AS keep
                WHERE keep.product_id = canonical_draws.product_id
                  AND keep.draw_id = canonical_draws.draw_id
                  AND keep.draw_at_epoch_ms = canonical_draws.draw_at_epoch_ms
                  AND keep.draw_slot = canonical_draws.draw_slot
            )
            """
        )
        connection.execute(
            """
            CREATE TEMP TABLE retained_audit_attempts AS
            SELECT audit.attempt_id
            FROM source_reconciliation_audits AS audit
            JOIN retained_canonical_identity AS keep
              ON keep.product_id = audit.product_id
             AND keep.draw_id = audit.draw_id
             AND keep.draw_at_epoch_ms = audit.draw_at_epoch_ms
             AND keep.draw_slot = audit.draw_slot
            """
        )
        connection.execute(
            """
            DELETE FROM source_reconciliation_source_audits
            WHERE NOT EXISTS (
                SELECT 1 FROM retained_audit_attempts AS keep
                WHERE keep.attempt_id = source_reconciliation_source_audits.attempt_id
            )
            """
        )
        connection.execute(
            """
            DELETE FROM source_reconciliation_audits
            WHERE NOT EXISTS (
                SELECT 1 FROM retained_audit_attempts AS keep
                WHERE keep.attempt_id = source_reconciliation_audits.attempt_id
            )
            """
        )
        connection.execute("PRAGMA foreign_key_check")
        pool.require(
            connection.execute("PRAGMA foreign_key_check").fetchall() == [],
            "Rolling Canonical retention produced SQLite foreign-key violations.",
        )
        connection.commit()

        required_evidence_ids = {
            row[0] for row in connection.execute(
                """
                SELECT evidence_sha256 FROM canonical_draw_evidence
                UNION
                SELECT evidence_record_id FROM source_reconciliation_source_audits
                WHERE evidence_record_id IS NOT NULL
                """
            ).fetchall()
        }
    except Exception:
        connection.rollback()
        raise
    finally:
        connection.close()

    # Retain only evidence metadata referenced by the rolling Canonical window,
    # plus each referenced raw-body SHA. Immutable files are removed only from
    # this temporary publication workspace, never from the APK's local store.
    required_raw_hashes: set[str] = set()
    for evidence_file in sorted(evidence_dir.iterdir()):
        if not evidence_file.is_file():
            continue
        name = evidence_file.name
        if name.endswith(".evidence.gz") or name.endswith(".evidence"):
            record_id = name.removesuffix(".evidence.gz").removesuffix(".evidence")
            if record_id not in required_evidence_ids:
                evidence_file.unlink()
                continue
            encoded = (
                __import__("gzip").decompress(evidence_file.read_bytes())
                if name.endswith(".gz") else evidence_file.read_bytes()
            )
            parsed = pool._parse_evidence_metadata(encoded)
            required_raw_hashes.add(parsed[5])
        elif name.endswith(".raw.gz"):
            raw_hash = name.removesuffix(".raw.gz")
            if raw_hash not in required_raw_hashes:
                # Raw body files are revisited after retained metadata has been read.
                continue
        else:
            raise pool.PoolValidationError(f"Unexpected evidence file during rolling retention: {name}")

    for evidence_file in sorted(evidence_dir.glob("*.raw.gz")):
        raw_hash = evidence_file.name.removesuffix(".raw.gz")
        if raw_hash not in required_raw_hashes:
            evidence_file.unlink()

    return retention_report

def build_latest_pool(
    base_pool: Path | None,
    incoming_archives: list[Path],
    output_dir: Path,
    source_commit: str,
) -> dict:
    pool.require(incoming_archives, "No phone sync snapshots were found in the inbox.")
    with tempfile.TemporaryDirectory(prefix="lotosi-phone-merge-") as tmp:
        root = Path(tmp)
        if base_pool is not None:
            pool.validate_archive(base_pool)
            base = extract_backup_archive(base_pool, root / "base")
            target_db = base["database"]
            target_evidence = base["evidence_dir"]
            target_raw_captures = base["raw_capture_dir"]
            incoming_to_merge = incoming_archives
        else:
            base = extract_backup_archive(incoming_archives[0], root / "initial")
            target_db = base["database"]
            target_evidence = base["evidence_dir"]
            target_raw_captures = base["raw_capture_dir"]
            incoming_to_merge = incoming_archives[1:]

        merge_summary = []
        for index, incoming_archive in enumerate(incoming_to_merge):
            extracted = extract_backup_archive(incoming_archive, root / f"incoming-{index}")
            db_counts = merge_sqlite(target_db, extracted["database"])
            evidence_count = merge_evidence_files(target_evidence, extracted["evidence_dir"])
            unparsed_file_count = merge_raw_capture_files(
                target_raw_captures, extracted["raw_capture_dir"]
            )
            merge_summary.append({
                "asset": incoming_archive.name,
                "databaseRowsInserted": db_counts,
                "evidenceFilesCopied": evidence_count,
                "unparsedRawFilesCopied": unparsed_file_count,
            })

        counts = stream_counts(target_db)
        shortfalls = {key: 161 - value for key, value in counts.items() if value < 161}
        if shortfalls:
            return {
                "status": "WAITING_FOR_HISTORY",
                "streamCounts": counts,
                "shortfalls": shortfalls,
                "mergedSnapshots": merge_summary,
            }

        canonical_windows = retain_latest_canonical_window(target_db, target_evidence)
        counts = stream_counts(target_db)
        validate_sqlite(target_db)
        output_dir.mkdir(parents=True, exist_ok=True)
        archive = output_dir / "LOTOSI_DATA_POOL.zip"
        manifest_path = output_dir / "LOTOSI_DATA_POOL_MANIFEST.json"
        pool.build_archive(target_db, target_evidence, archive, target_raw_captures)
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
        manifest["integrity"] = "HTTPS download + SHA-256 bundle verification + LOTOSI backup manifest verification"
        manifest["mergedPhoneSnapshots"] = merge_summary
        manifest["canonicalRetention"] = "LATEST_161_CONSECUTIVE_TRUE_PER_STREAM"
        manifest["canonicalWindows"] = canonical_windows
        manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        return {
            "status": "READY",
            "archive": str(versioned_archive),
            "manifest": str(manifest_path),
            "assetName": asset_name,
            "archiveSha256": digest,
            "streamCounts": counts,
            "canonicalWindows": canonical_windows,
            "mergedSnapshots": merge_summary,
        }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-pool", type=Path)
    parser.add_argument("--incoming-dir", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--source-commit", required=True)
    parser.add_argument("--result-json", type=Path, required=True)
    args = parser.parse_args()
    pool.require(len(args.source_commit) == 40, "source-commit must be a full Git commit SHA.")
    incoming = sorted(args.incoming_dir.glob("LOTOSI_DEVICE_*.zip"))
    result = build_latest_pool(
        args.base_pool,
        incoming,
        args.output_dir,
        args.source_commit,
    )
    args.result_json.parent.mkdir(parents=True, exist_ok=True)
    args.result_json.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except pool.PoolValidationError as error:
        print(f"DEVICE_SYNC_BLOCKED: {error}", file=sys.stderr)
        raise SystemExit(2)
