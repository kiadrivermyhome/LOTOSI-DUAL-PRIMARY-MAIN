from __future__ import annotations

import json
import sqlite3
import tempfile
import unittest
import sys
from unittest.mock import patch
from dataclasses import replace
from datetime import datetime, timedelta, timezone
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS_DIR / "data-pool"))

import build_data_pool as pool
import lotosi_server_parser as parser
import lotosi_raw_lake as raw_lake
import lotosi_canonical_sqlite_builder as builder


def make_parsed_row(source: str, product: str, draw_id: int, day: str, slot: str, result: dict):
    draw_at = parser.slot_anchor_utc(day, slot)
    retrieved = draw_at + timedelta(minutes=20)
    body = f"raw-evidence:{source}:{product}:{draw_id}:{day}:{slot}:{json.dumps(result, sort_keys=True)}".encode()
    raw_sha = parser.sha256(body)
    hosts = {
        "XSKT_COM_VN": "xskt.com.vn",
        "MINH_CHINH": "www.minhchinh.com",
        "MINH_NGOC_NET_VN": "xosominhngoc.net.vn",
    }
    url = f"https://{hosts[source]}/fixture/{product}/{draw_id}"
    row = parser.ParsedDraw(
        source=source,
        product_id=product,
        draw_id=str(draw_id).zfill(5),
        draw_date=day,
        draw_slot=slot,
        result=result,
        normalized_result=parser.normalized_result(product, result),
        draw_at_utc=draw_at.isoformat().replace("+00:00", "Z"),
        retrieved_at_utc=retrieved.isoformat().replace("+00:00", "Z"),
        raw_sha256=raw_sha,
        raw_bytes=len(body),
        requested_url=url,
        final_url=url,
        http_status=200,
        response_headers={"content-type": "text/html; charset=utf-8"},
        capture_id=f"CAPTURE:{source}:{product}:{draw_id}:{raw_sha}",
        evidence_record_id="",
    )
    evidence_id = parser.sha256(parser.encode_evidence_v4(row))
    row = replace(row, evidence_record_id=evidence_id)
    body_path = f"raw/{source}/{product}/{raw_sha}.body"
    capture = {
        "captureId": row.capture_id,
        "source": source,
        "product": product,
        "role": "OBSERVED_HISTORY_PAGE",
        "classification": "UNPARSED_OBSERVED_HISTORY_PAGE",
        "parserStatus": "NOT_APPLIED",
        "quorumStatus": "NOT_EVALUATED",
        "canonicalAdmission": False,
        "requestedUrl": url,
        "finalUrl": url,
        "httpStatus": 200,
        "retrievedAtUtc": row.retrieved_at_utc,
        "responseHeaders": row.response_headers,
        "bodyBytes": len(body),
        "sha256": raw_sha,
        "bodyPath": body_path,
    }
    return row, body, capture


def payload_for(product: str, variant: int = 0):
    if product == "MEGA_6_45":
        start = 1 + variant
        return {"mainNumbers": [str(x) for x in range(start, start + 6)], "specialNumber": None}
    if product == "POWER_6_55":
        start = 1 + variant
        return {"mainNumbers": [str(x) for x in range(start, start + 6)], "specialNumber": None}
    if product == "LOTTO_5_35":
        start = 1 + variant
        return {"mainNumbers": [str(x) for x in range(start, start + 5)], "specialNumber": str(start + 5)}
    return {
        "prizeGroups": {
            "SPECIAL": ["001", "002"],
            "FIRST": ["003", "004", "005", "006"],
            "SECOND": ["007", "008", "009", "010", "011", "012"],
            "THIRD": ["013", "014", "015", "016", "017", "018", "019", "020"],
        }
    }


def make_vietvudanh_parsed_row(product: str, draw_id: int, day: str, slot: str, result: dict):
    draw_at = parser.slot_anchor_utc(day, slot)
    retrieved = draw_at + timedelta(minutes=30)
    files = {
        "MEGA_6_45": "power645.jsonl",
        "POWER_6_55": "power655.jsonl",
        "LOTTO_5_35": "power535.jsonl",
        "MAX_3D": "3d.jsonl",
        "MAX_3D_PRO": "3d_pro.jsonl",
    }
    url = (
        "https://raw.githubusercontent.com/vietvudanh/vietlott-data/main/data/"
        + files[product]
    )
    body = (
        json.dumps({
            "id": str(draw_id).zfill(5),
            "date": day,
            "result": (
                [int(value) for value in result["mainNumbers"]]
                + ([int(result["specialNumber"])] if result.get("specialNumber") else [])
            ) if product in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}
            else {
                "Giai dac biet": result["prizeGroups"]["SPECIAL"],
                "Giai nhat": result["prizeGroups"]["FIRST"],
                "Giai nhi": result["prizeGroups"]["SECOND"],
                "Giai ba": result["prizeGroups"]["THIRD"],
            },
        }, ensure_ascii=False) + "\n"
    ).encode("utf-8")
    raw_sha = parser.sha256(body)
    row = parser.ParsedDraw(
        source="VIETVUDANH_GITHUB",
        product_id=product,
        draw_id=str(draw_id).zfill(5),
        draw_date=day,
        draw_slot=slot,
        result=result,
        normalized_result=parser.normalized_result(product, result),
        draw_at_utc=draw_at.isoformat().replace("+00:00", "Z"),
        retrieved_at_utc=retrieved.isoformat().replace("+00:00", "Z"),
        raw_sha256=raw_sha,
        raw_bytes=len(body),
        requested_url=url,
        final_url=url,
        http_status=200,
        response_headers={"content-type": "text/plain; charset=utf-8"},
        capture_id=f"CAPTURE:VIETVUDANH_GITHUB:{product}:{draw_id}:{raw_sha}",
        evidence_record_id="",
    )
    row = replace(row, evidence_record_id=parser.sha256(parser.encode_evidence_v4(row)))
    body_path = f"raw/VIETVUDANH_GITHUB/{product}/{raw_sha}.body"
    capture = {
        "captureId": row.capture_id,
        "source": "VIETVUDANH_GITHUB",
        "product": product,
        "role": "VIETVUDANH_JSONL_DATASET",
        "classification": "UNPARSED_VIETVUDANH_JSONL_DATASET",
        "parserStatus": "NOT_APPLIED",
        "quorumStatus": "NOT_EVALUATED",
        "canonicalAdmission": False,
        "requestedUrl": url,
        "finalUrl": url,
        "httpStatus": 200,
        "retrievedAtUtc": row.retrieved_at_utc,
        "responseHeaders": row.response_headers,
        "bodyBytes": len(body),
        "sha256": raw_sha,
        "bodyPath": body_path,
    }
    return row, body, capture


class CanonicalSqliteBuilderTests(unittest.TestCase):
    def test_sqlite_v4_admits_only_true_pair_and_keeps_pending_conflict_and_dissent_in_audit(self):
        records = []
        true_day = "2026-12-15"
        for source, variant in (("XSKT_COM_VN", 0), ("MINH_CHINH", 0), ("MINH_NGOC_NET_VN", 1)):
            row, _, _ = make_parsed_row(source, "LOTTO_5_35", 1, true_day, "DAY_13", payload_for("LOTTO_5_35", variant))
            records.append(row)
        row, _, _ = make_parsed_row("XSKT_COM_VN", "LOTTO_5_35", 2, "2026-12-15", "NIGHT_21", payload_for("LOTTO_5_35"))
        records.append(row)
        for source, variant in (("XSKT_COM_VN", 0), ("MINH_CHINH", 1)):
            row, _, _ = make_parsed_row(source, "LOTTO_5_35", 3, "2026-12-16", "DAY_13", payload_for("LOTTO_5_35", variant))
            records.append(row)

        audits = parser.verify_reconciliation(records)
        self.assertEqual(["CONFLICT", "PENDING", "TRUE"], sorted(a.status for a in audits))

        with tempfile.TemporaryDirectory(prefix="lotosi-canonical-audit-") as temp:
            database = Path(temp) / "database" / "lotosi-canonical-history.db"
            counts = builder.build_sqlite_database(records, audits, [], database)
            self.assertEqual(1, counts["canonicalRows"])
            self.assertEqual(2, counts["canonicalEvidenceReferences"])
            self.assertEqual(3, counts["auditAttempts"])
            self.assertEqual(12, counts["sourceAuditRows"])

            db = sqlite3.connect(database)
            try:
                self.assertEqual(5, db.execute("PRAGMA user_version").fetchone()[0])

                # P0.3.3: assert the Python-generated v5 table/index contract
                # consumed by Android, not only the schema version.
                canonical_info = db.execute("PRAGMA table_info(canonical_draws)").fetchall()
                self.assertEqual(
                    ["product_id", "draw_id", "draw_at_epoch_ms", "draw_slot", "pool_id",
                     "payload_kind", "payload_data", "verification_status", "saved_at_epoch_ms"],
                    [row[1] for row in canonical_info],
                )
                self.assertEqual(
                    [1, 2],
                    [row[5] for row in canonical_info if row[1] in {"product_id", "draw_id"}],
                )
                self.assertTrue(all(row[3] == 1 for row in canonical_info if row[1] != "saved_at_epoch_ms"))
                evidence_info = db.execute("PRAGMA table_info(canonical_draw_evidence)").fetchall()
                self.assertEqual(
                    ["product_id", "draw_id", "draw_at_epoch_ms", "draw_slot", "source_id", "evidence_sha256"],
                    [row[1] for row in evidence_info],
                )
                self.assertEqual(
                    [1, 2, 3],
                    [row[5] for row in evidence_info if row[1] in {"product_id", "draw_id", "source_id"}],
                )
                index_columns = {
                    row[1]: [item[2] for item in db.execute("PRAGMA index_info('" + row[1] + "')")]
                    for row in db.execute("PRAGMA index_list(canonical_draws)")
                }
                self.assertEqual(["product_id", "draw_at_epoch_ms"], index_columns["idx_canonical_draws_product_time"])
                self.assertEqual(["pool_id", "draw_at_epoch_ms"], index_columns["idx_canonical_draws_pool_time"])
                audit_columns = {
                    row[1]: row[3]
                    for row in db.execute("PRAGMA table_info(source_reconciliation_audits)")
                }
                self.assertEqual(0, audit_columns["draw_at_epoch_ms"])
                self.assertEqual(0, audit_columns["draw_slot"])
                canonical_pk = {row[1]: row[5] for row in db.execute("PRAGMA table_info(canonical_draws)")}
                evidence_pk = {row[1]: row[5] for row in db.execute("PRAGMA table_info(canonical_draw_evidence)")}
                self.assertEqual(1, canonical_pk["product_id"])
                self.assertEqual(2, canonical_pk["draw_id"])
                self.assertEqual(1, evidence_pk["product_id"])
                self.assertEqual(2, evidence_pk["draw_id"])
                self.assertEqual(3, evidence_pk["source_id"])
                evidence_fk = db.execute("PRAGMA foreign_key_list(canonical_draw_evidence)").fetchall()
                self.assertEqual({"product_id", "draw_id"}, {row[3] for row in evidence_fk})
                self.assertEqual(1, db.execute("SELECT COUNT(*) FROM canonical_draws").fetchone()[0])
                canonical_sources = {
                    row[0] for row in db.execute("SELECT source_id FROM canonical_draw_evidence")
                }
                self.assertEqual({"XSKT_COM_VN", "MINH_CHINH"}, canonical_sources)
                audit_rows = db.execute(
                    "SELECT verification_status, training_eligible, agreeing_sources, dissenting_sources "
                    "FROM source_reconciliation_audits ORDER BY draw_id"
                ).fetchall()
                self.assertEqual(
                    [("TRUE", 0, "MINH_CHINH,XSKT_COM_VN", "MINH_NGOC_NET_VN"), ("PENDING", 0, "", ""), ("CONFLICT", 0, "", "")],
                    audit_rows,
                )
                dissent = db.execute(
                    "SELECT outcome, evidence_record_id FROM source_reconciliation_source_audits "
                    "WHERE source_id='MINH_NGOC_NET_VN' AND attempt_id IN "
                    "(SELECT attempt_id FROM source_reconciliation_audits WHERE draw_id='00001')"
                ).fetchone()
                self.assertEqual("CAPTURED", dissent[0])
                self.assertIsNotNone(dissent[1])
                self.assertEqual([], db.execute("PRAGMA foreign_key_check").fetchall())
            finally:
                db.close()


    def test_sqlite_writer_rejects_true_audit_without_two_independent_sources(self):
        product = "MEGA_6_45"
        row, _, _ = make_parsed_row(
            "XSKT_COM_VN", product, 1701, "2026-12-15", "EVENING",
            payload_for(product),
        )
        observed = parser.verify_reconciliation([row])[0]
        forged_true = replace(
            observed,
            status="TRUE",
            metadata_status="TRUE",
            agreeing_sources=("XSKT_COM_VN",),
            result=row.result,
            evidence_record_ids_by_source={"XSKT_COM_VN": (row.evidence_record_id,)},
        )

        with tempfile.TemporaryDirectory(prefix="lotosi-single-source-canonical-block-") as temp:
            database = Path(temp) / "database" / "lotosi-canonical-history.db"
            with self.assertRaisesRegex(builder.CanonicalBuildBlocked, "fewer than two agreeing sources"):
                builder.build_sqlite_database([row], [forged_true], [], database)
            self.assertFalse(database.exists())

    def test_vietvudanh_jsonl_pair_passes_stored_evidence_admission(self):
        product = "MEGA_6_45"
        draw_id = 1603
        day = "2026-12-15"
        slot = "EVENING"
        result = payload_for(product)

        html_row, html_body, html_capture = make_parsed_row(
            "XSKT_COM_VN", product, draw_id, day, slot, result
        )
        vvd_row, vvd_body, vvd_capture = make_vietvudanh_parsed_row(
            product, draw_id, day, slot, result
        )
        records = [html_row, vvd_row]
        audits = parser.verify_reconciliation(records)
        self.assertEqual(1, len(audits))
        self.assertEqual("TRUE", audits[0].status)
        self.assertEqual(
            {"XSKT_COM_VN", "VIETVUDANH_GITHUB"},
            set(audits[0].agreeing_sources),
        )

        manifest = {"captures": [html_capture, vvd_capture]}
        bodies = {
            html_capture["bodyPath"]: html_body,
            vvd_capture["bodyPath"]: vvd_body,
        }
        blockers = builder.stored_evidence_admission_blockers(
            records, audits, manifest, bodies
        )
        self.assertEqual([], blockers)

        with tempfile.TemporaryDirectory(prefix="lotosi-vvd-canonical-") as temp:
            database = Path(temp) / "database" / "lotosi-canonical-history.db"
            counts = builder.build_sqlite_database(
                records, audits, [], database
            )
            self.assertEqual(1, counts["canonicalRows"])
            self.assertEqual(2, counts["canonicalEvidenceReferences"])
            connection = sqlite3.connect(database)
            try:
                sources = {
                    row[0] for row in connection.execute(
                        "SELECT source_id FROM canonical_draw_evidence"
                    )
                }
                self.assertEqual(
                    {"XSKT_COM_VN", "VIETVUDANH_GITHUB"},
                    sources,
                )
            finally:
                connection.close()

    def test_real_build_entrypoint_stops_before_creating_sqlite_when_any_stream_is_short(self):
        manifest = raw_lake.empty_manifest()
        with tempfile.TemporaryDirectory(prefix="lotosi-blocked-build-") as temp:
            root = Path(temp)
            base_dir = root / "raw-base"
            base_dir.mkdir()
            base_archive, _, _ = raw_lake.write_bundle(
                manifest, {}, base_dir,
                {"workflow": "blocked-build-test", "canonicalRowsCreated": 0},
            )
            output_dir = root / "canonical-staging"
            incomplete_streams = {
                name: {
                    "latestObservedDrawId": "00162" if name == "LOTTO_5_35" else "00161",
                    "latestTrueDrawId": "00161",
                    "latestContiguousTrueDrawCount": 0 if name == "LOTTO_5_35" else 161,
                    "minimumRequired": 161,
                    "quorumWindowReady": name != "LOTTO_5_35",
                }
                for name in parser.STREAMS
            }
            source_report = {
                "sourceObservations": 900,
                "distinctDrawIdentities": 800,
                "trueIdentities": 700,
                "pendingIdentities": 100,
                "conflictIdentities": 0,
                "invalidCaptureOrCardCount": 1,
                "streams": incomplete_streams,
                "sourceQuorumWindowReady": False,
            }
            with (
                patch.object(parser, "parse_raw_manifest", return_value=([], [], {})),
                patch.object(parser, "verify_with_persisted_receipts", return_value=([], {})),
                patch.object(parser, "write_staging", return_value=source_report),
            ):
                result = builder.build_from_raw_archive(
                    base_archive, output_dir, "a" * 40
                )

            self.assertEqual("BLOCKED_SOURCE_QUORUM_WINDOW", result["status"])
            self.assertFalse(result["canonicalDatabaseReady"])
            self.assertFalse(result["dataPoolReady"])
            self.assertEqual(0, result["canonicalRowsCreated"])
            self.assertTrue(result["blockingReasons"])
            self.assertTrue((output_dir / "LOTOSI_CANONICAL_BUILD_REPORT.json").is_file())
            self.assertFalse((output_dir / "database" / "lotosi-canonical-history.db").exists())
            self.assertFalse((output_dir / "app_files").exists())


    def test_future_latest_observed_draw_does_not_block_a_ready_due_draw_window(self):
        source_report = {
            "sourceQuorumWindowReady": True,
            "streams": {
                name: {
                    "latestObservedDrawId": "00162",
                    "latestDueDrawId": "00161",
                    "latestTrueDrawId": "00161",
                    "latestContiguousTrueDrawCount": 161,
                    "quorumWindowReady": True,
                    "futureObservedDrawIds": ["00162"],
                    "unclassifiedLatestObservedDrawIds": [],
                }
                for name in parser.STREAMS
            },
        }
        self.assertEqual([], builder.source_window_blockers(source_report))

    def test_unclassified_newer_draw_id_remains_fail_closed(self):
        source_report = {
            "sourceQuorumWindowReady": False,
            "streams": {
                name: {
                    "latestObservedDrawId": "00162",
                    "latestDueDrawId": "00161",
                    "latestTrueDrawId": "00161",
                    "latestContiguousTrueDrawCount": 161,
                    "quorumWindowReady": False,
                    "unclassifiedLatestObservedDrawIds": (
                        ["00162"] if name == "LOTTO_5_35" else []
                    ),
                }
                for name in parser.STREAMS
            },
        }
        blockers = builder.source_window_blockers(source_report)
        self.assertTrue(any("LOTTO_5_35" in item and "no reliable date/session" in item for item in blockers))

    def test_latest_observed_anchor_blocks_stale_true_window(self):
        source_report = {
            "sourceQuorumWindowReady": False,
            "streams": {
                name: {
                    "latestObservedDrawId": "00162" if name == "LOTTO_5_35" else "00161",
                    "latestTrueDrawId": "00161",
                    "latestContiguousTrueDrawCount": 0 if name == "LOTTO_5_35" else 161,
                    "quorumWindowReady": name != "LOTTO_5_35",
                }
                for name in parser.STREAMS
            },
        }
        blockers = builder.source_window_blockers(source_report)
        self.assertTrue(blockers)
        self.assertTrue(any("LOTTO_5_35" in item for item in blockers))
        self.assertTrue(any("00162" in item for item in blockers))

    def test_stored_admission_accepts_matching_captures_without_double_voting(self):
        records = []
        captures = []
        bodies = {}
        for source in ("XSKT_COM_VN", "MINH_CHINH"):
            row, body, capture = make_parsed_row(
                source, "LOTTO_5_35", 1, "2026-12-15", "DAY_13", payload_for("LOTTO_5_35")
            )
            records.append(row)
            captures.append(capture)
            bodies[capture["bodyPath"]] = body
        duplicate, duplicate_body, duplicate_capture = make_parsed_row(
            "XSKT_COM_VN", "LOTTO_5_35", 1, "2026-12-15", "DAY_13", payload_for("LOTTO_5_35")
        )
        # A second immutable capture from the same provider repeats the same
        # identity and payload. It remains a separate evidence object but only
        # one provider vote is counted.
        duplicate_body = duplicate_body + b"-second-capture"
        duplicate = replace(
            duplicate,
            raw_sha256=parser.sha256(duplicate_body),
            raw_bytes=len(duplicate_body),
            capture_id=duplicate.capture_id + ":second",
            evidence_record_id="",
        )
        duplicate = replace(
            duplicate,
            evidence_record_id=parser.sha256(parser.encode_evidence_v4(duplicate)),
        )
        duplicate_capture.update({
            "captureId": duplicate.capture_id,
            "sha256": duplicate.raw_sha256,
            "bodyBytes": duplicate.raw_bytes,
            "bodyPath": f"raw/XSKT_COM_VN/LOTTO_5_35/{duplicate.raw_sha256}.body",
        })
        records.append(duplicate)
        captures.append(duplicate_capture)
        bodies[duplicate_capture["bodyPath"]] = duplicate_body

        audits = parser.verify_reconciliation(records)
        self.assertEqual(1, len(audits))
        self.assertEqual("TRUE", audits[0].status)
        self.assertEqual(("MINH_CHINH", "XSKT_COM_VN"), audits[0].agreeing_sources)
        self.assertEqual(
            2,
            len(audits[0].evidence_record_ids_by_source["XSKT_COM_VN"]),
        )
        selected_xskt = parser.representative_source_observation(
            [row for row in records if row.source == "XSKT_COM_VN"]
        )

        blockers = builder.stored_evidence_admission_blockers(
            records, audits,
            {"captures": captures},
            bodies,
        )
        self.assertEqual([], blockers)

        with tempfile.TemporaryDirectory(prefix="lotosi-duplicate-source-evidence-") as temp:
            database = Path(temp) / "database" / "lotosi-canonical-history.db"
            counts = builder.build_sqlite_database(records, audits, [], database)
            self.assertEqual(1, counts["canonicalRows"])
            self.assertEqual(2, counts["canonicalEvidenceReferences"])
            connection = sqlite3.connect(database)
            try:
                evidence = dict(connection.execute(
                    "SELECT source_id, evidence_sha256 FROM canonical_draw_evidence"
                ).fetchall())
                self.assertEqual(
                    selected_xskt.evidence_record_id,
                    evidence["XSKT_COM_VN"],
                )
                source_audit = connection.execute(
                    "SELECT evidence_record_id FROM source_reconciliation_source_audits "
                    "WHERE source_id='XSKT_COM_VN'"
                ).fetchone()
                self.assertEqual(selected_xskt.evidence_record_id, source_audit[0])
            finally:
                connection.close()

        # Every repeated capture is still checked, rather than silently ignored.
        corrupt_duplicate = replace(duplicate, raw_sha256="0" * 64)
        corrupt_records = [records[0], records[1], corrupt_duplicate]
        corrupt_audits = parser.verify_reconciliation(corrupt_records)
        corrupt_blockers = builder.stored_evidence_admission_blockers(
            corrupt_records, corrupt_audits,
            {"captures": captures},
            bodies,
        )
        self.assertTrue(any(
            "XSKT_COM_VN" in item and "SHA-256 or byte count" in item
            for item in corrupt_blockers
        ))

    def test_pending_natural_draw_id_alias_does_not_veto_a_unique_true_identity(self):
        records = []
        product = "MEGA_6_45"
        draw_id = 1598
        true_day = "2026-12-04"
        alias_day = "2026-12-06"
        for source in ("XSKT_COM_VN", "MINH_CHINH"):
            row, _, _ = make_parsed_row(
                source, product, draw_id, true_day, "EVENING", payload_for(product)
            )
            records.append(row)
        pending_row, _, _ = make_parsed_row(
            "MINH_NGOC_NET_VN", product, draw_id, alias_day, "EVENING",
            payload_for(product, variant=1),
        )
        records.append(pending_row)

        audits = parser.verify_reconciliation(records)
        self.assertEqual(1, len(audits))
        self.assertEqual("TRUE", audits[0].status)
        self.assertEqual("TRUE", audits[0].metadata_status)
        self.assertEqual(true_day, audits[0].draw_date)
        self.assertEqual([], builder._identity_collisions(audits))
        self.assertEqual([], builder._non_true_identity_aliases(audits))

        with tempfile.TemporaryDirectory(prefix="lotosi-pending-id-alias-") as temp:
            database = Path(temp) / "lotosi.db"
            counts = builder.build_sqlite_database(records, audits, [], database)
            self.assertEqual(1, counts["canonicalRows"])
            # Reconciliation is one audit per product + natural Draw ID.
            # The pending metadata alias remains in the receipt evidence
            # fingerprint; it is not a second Draw ID audit row.
            self.assertEqual(1, counts["auditAttempts"])
            db = sqlite3.connect(database)
            try:
                self.assertEqual(
                    1,
                    db.execute(
                        "SELECT COUNT(*) FROM canonical_draws WHERE product_id=? AND draw_id=?",
                        (product, str(draw_id).zfill(5)),
                    ).fetchone()[0],
                )
                statuses = {
                    row[0]: row[1]
                    for row in db.execute(
                        "SELECT verification_status, COUNT(*) FROM source_reconciliation_audits "
                        "GROUP BY verification_status"
                    )
                }
                self.assertEqual({"TRUE": 1}, statuses)
            finally:
                db.close()

    def test_two_true_natural_draw_id_variants_still_block_sqlite_build(self):
        records = []
        product = "LOTTO_5_35"
        draw_id = 1070
        for slot in ("DAY_13", "NIGHT_21"):
            for source in ("XSKT_COM_VN", "MINH_CHINH"):
                row, _, _ = make_parsed_row(
                    source, product, draw_id, "2026-12-15", slot,
                    payload_for(product),
                )
                records.append(row)
        audits = parser.verify_reconciliation(records)
        self.assertEqual(1, len(audits))
        self.assertEqual("TRUE", audits[0].status)
        self.assertEqual("CONFLICT", audits[0].metadata_status)
        self.assertEqual([], builder._identity_collisions(audits))
        with tempfile.TemporaryDirectory(prefix="lotosi-ambiguous-true-id-") as temp:
            with self.assertRaisesRegex(
                builder.CanonicalBuildBlocked, "independent metadata TRUE"
            ):
                builder.build_sqlite_database(records, audits, [], Path(temp) / "lotosi.db")

    def test_canonical_window_preserves_pending_id_alias_beside_unique_true_draw(self):
        records = []
        start = datetime(2026, 1, 1)
        products = [value[0] for value in parser.STREAMS.values()]
        for product in products:
            for draw_number in range(1, 162):
                day = (start + timedelta(days=draw_number - 1)).date().isoformat()
                slot = (
                    "DAY_13" if draw_number % 2 else "NIGHT_21"
                ) if product == "LOTTO_5_35" else "EVENING"
                result = payload_for(product)
                for source in ("XSKT_COM_VN", "MINH_CHINH"):
                    row, _, _ = make_parsed_row(
                        source, product, draw_number, day, slot, result
                    )
                    records.append(row)

        alias_row, _, _ = make_parsed_row(
            "MINH_NGOC_NET_VN",
            "MEGA_6_45",
            158,
            (start + timedelta(days=159)).date().isoformat(),
            "EVENING",
            payload_for("MEGA_6_45", variant=1),
        )
        records.append(alias_row)
        audits = parser.verify_reconciliation(records)
        source_report = {
            "sourceQuorumWindowReady": True,
            "streams": {
                scope: {
                    "latestObservedDrawId": "00161",
                    "latestTrueDrawId": "00161",
                    "latestContiguousTrueDrawCount": 161,
                    "minimumRequired": 161,
                    "quorumWindowReady": True,
                }
                for scope in parser.STREAMS
            },
            "rawCaptureSummary": {
                "rawDrawWindow": {
                    product: {
                        "windowLimit": 200,
                        "drawCount": 161,
                        "latestDrawId": "00161",
                        "oldestDrawId": "00001",
                    }
                    for product in parser.PRODUCTS
                }
            },
        }

        selected, windows = builder.select_canonical_history(audits, source_report)
        self.assertEqual(805, len(selected))
        mega_aliases = [
            audit for audit in selected
            if audit.product_id == "MEGA_6_45" and audit.draw_id == "00158"
        ]
        self.assertEqual(1, len(mega_aliases))
        self.assertEqual("TRUE", mega_aliases[0].status)
        self.assertEqual(161, windows["MEGA_6_45"]["canonicalHistoryDrawCount"])
        self.assertEqual(161, windows["MEGA_6_45"]["canonicalAuditIdentityCount"])
        self.assertEqual(161, windows["MEGA_6_45"]["trainingWindowDraws"])

    def test_latest_200_raw_and_latest_161_canonical_windows_are_independent_for_five_products(self):
        products = ["POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"]
        records = []
        observed = {}
        start = datetime(2026, 1, 1)
        for product in products:
            observed[product] = []
            for index in range(200):
                draw_id = index + 1
                if product == "LOTTO_5_35":
                    slot = "DAY_13" if index % 2 == 0 else "NIGHT_21"
                    draw_date = (start + timedelta(days=index // 2)).date().isoformat()
                else:
                    slot = "EVENING"
                    draw_date = (start + timedelta(days=index)).date().isoformat()
                observed[product].append(str(draw_id).zfill(5))
                for source in ("XSKT_COM_VN", "MINH_CHINH"):
                    row, _, _ = make_parsed_row(
                        source, product, draw_id, draw_date, slot, payload_for(product)
                    )
                    records.append(row)

        raw_records, raw_invalid, raw_metadata = parser.select_latest_raw_window(
            records, [], {"observedDrawIdsByProduct": observed}
        )
        self.assertEqual(2000, len(raw_records))
        self.assertEqual(1000, raw_metadata["rawDrawWindowTotal"])
        self.assertEqual([], raw_invalid)
        self.assertEqual(5, len(raw_metadata["rawDrawWindow"]))
        for product in products:
            with self.subTest(product=product):
                window = raw_metadata["rawDrawWindow"][product]
                self.assertEqual(200, window["drawCount"])
                self.assertEqual("00200", window["latestDrawId"])
                self.assertEqual("00001", window["oldestDrawId"])

        audits = parser.verify_reconciliation(raw_records)
        self.assertEqual(1000, len(audits))
        self.assertTrue(all(row.status == "TRUE" for row in audits))
        source_report = {
            "sourceQuorumWindowReady": True,
            "streams": {
                scope: {
                    "latestObservedDrawId": "00200",
                    "latestTrueDrawId": "00200",
                    "latestContiguousTrueDrawCount": 200,
                    "quorumWindowReady": True,
                }
                for scope in parser.STREAMS
            },
            "rawCaptureSummary": {
                "rawDrawWindow": raw_metadata["rawDrawWindow"]
            },
        }
        selected, windows = builder.select_canonical_history(audits, source_report)
        self.assertEqual(1000, len(selected))
        self.assertEqual(5, len(windows))
        for scope, window in windows.items():
            with self.subTest(scope=scope):
                rows = [
                    row for row in selected
                    if row.product_id == parser.STREAMS[scope][0]
                    and (parser.STREAMS[scope][1] == "ALL_SESSIONS" or row.draw_slot in parser.STREAMS[scope][1])
                ]
                self.assertEqual(200, len(rows))
                self.assertEqual(200, window["canonicalHistoryDrawCount"])
                self.assertEqual(161, window["trainingWindowDraws"])
                self.assertEqual("00200", window["latestCanonicalDrawId"])
                self.assertEqual("00040", window["trainingOldestDrawId"])
                self.assertEqual("00001", window["oldestCanonicalDrawId"])
                self.assertTrue(all(row.status == "TRUE" for row in rows))

    def test_raw_199_and_198_draws_are_accepted_when_latest_161_are_true(self):
        products = ["POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"]
        start = datetime(2026, 1, 1)
        for available_count in (199, 198):
            with self.subTest(available_raw_draws_per_product=available_count):
                records = []
                observed = {}
                for product in products:
                    observed[product] = []
                    for index in range(available_count):
                        draw_id = index + 1
                        if product == "LOTTO_5_35":
                            slot = "DAY_13" if index % 2 == 0 else "NIGHT_21"
                            draw_date = (start + timedelta(days=index // 2)).date().isoformat()
                        else:
                            slot = "EVENING"
                            draw_date = (start + timedelta(days=index)).date().isoformat()
                        observed[product].append(str(draw_id).zfill(5))
                        for source in ("XSKT_COM_VN", "MINH_CHINH"):
                            row, _, _ = make_parsed_row(
                                source, product, draw_id, draw_date, slot, payload_for(product)
                            )
                            records.append(row)

                raw_records, raw_invalid, raw_metadata = parser.select_latest_raw_window(
                    records, [], {"observedDrawIdsByProduct": observed}
                )
                self.assertEqual(available_count * 10, len(raw_records))
                self.assertEqual(available_count * 5, raw_metadata["rawDrawWindowTotal"])
                self.assertEqual([], raw_invalid)
                self.assertTrue(all(
                    row["drawCount"] == available_count
                    for row in raw_metadata["rawDrawWindow"].values()
                ))

                audits = parser.verify_reconciliation(raw_records)
                self.assertEqual(available_count * 5, len(audits))
                self.assertTrue(all(audit.status == "TRUE" for audit in audits))
                with tempfile.TemporaryDirectory(prefix="lotosi-partial-raw-window-") as temp:
                    source_report = parser.write_staging(
                        raw_records, [], audits,
                        {"observedDrawIdsByProduct": observed},
                        Path(temp),
                    )
                self.assertTrue(source_report["sourceQuorumWindowReady"])
                self.assertEqual([], builder.source_window_blockers(source_report))

                selected, windows = builder.select_canonical_history(audits, source_report)
                self.assertEqual(available_count * 5, len(selected))
                self.assertEqual(5, len(windows))
                self.assertTrue(all(
                    window["canonicalHistoryDrawCount"] == available_count
                    and window["trainingWindowDraws"] == 161
                    and window["latestCanonicalDrawId"] == str(available_count).zfill(5)
                    and window["trainingOldestDrawId"] == str(available_count - 160).zfill(5)
                    for window in windows.values()
                ))

    def test_canonical_selection_does_not_require_200_raw_records(self):
        audits = []
        for product, slots in parser.STREAMS.values():
            for value in range(200, 39, -1):
                slot = "DAY_13" if product == "LOTTO_5_35" and value % 2 == 0 else (
                    "NIGHT_21" if product == "LOTTO_5_35" else "EVENING"
                )
                audits.append(parser.DrawAudit(
                    product_id=product,
                    draw_id=str(value).zfill(5),
                    draw_date="2026-12-15",
                    draw_slot=slot,
                    status="TRUE",
                    agreeing_sources=("MINH_CHINH", "XSKT_COM_VN"),
                    dissenting_sources=(),
                    unusable_sources=(),
                    observed_sources=("MINH_CHINH", "XSKT_COM_VN"),
                    result=payload_for(product),
                    evidence_record_ids_by_source={"MINH_CHINH": ("a" * 64,), "XSKT_COM_VN": ("b" * 64,)},
                    detail="test TRUE",
                    metadata_status="TRUE",
                ))
        for raw_count in (200, 199, 198, 161):
            source_report = {
                "streams": {
                    scope: {"latestObservedDrawId": "00200",
                            "latestTrueDrawId": "00200",
                            "latestContiguousTrueDrawCount": 161,
                            "quorumWindowReady": True}
                    for scope in parser.STREAMS
                },
                "sourceQuorumWindowReady": True,
                "rawCaptureSummary": {
                    "rawDrawWindow": {
                        product: {"windowLimit": 200, "drawCount": raw_count,
                                  "latestDrawId": "00200",
                                  "oldestDrawId": str(201-raw_count).zfill(5)}
                        for product in parser.PRODUCTS
                    }
                },
            }
            with self.subTest(raw_count=raw_count):
                self.assertEqual([], builder.source_window_blockers(source_report))
                selected, windows = builder.select_canonical_history(audits, source_report)
                self.assertEqual(805, len(selected))
                self.assertEqual(5, len(windows))
                self.assertTrue(all(
                    window["canonicalHistoryDrawCount"] == 161
                    for window in windows.values()
                ))

    def test_production_pool_validator_accepts_full_200_raw_window_with_latest161_training_gate(self):
        products = ["POWER_6_55", "MAX_3D_PRO", "MEGA_6_45", "MAX_3D", "LOTTO_5_35"]
        records = []
        bodies = {}
        captures = []
        observed = {}
        start = datetime(2025, 1, 1)
        for product in products:
            observed[product] = []
            for index in range(200):
                draw_number = index + 1
                if product == "LOTTO_5_35":
                    slot = "DAY_13" if index % 2 == 0 else "NIGHT_21"
                    draw_date = (start + timedelta(days=index // 2)).date().isoformat()
                else:
                    slot = "EVENING"
                    draw_date = (start + timedelta(days=index)).date().isoformat()
                observed[product].append(str(draw_number).zfill(5))
                result = payload_for(product)
                for source in ("XSKT_COM_VN", "MINH_CHINH"):
                    row, body, capture = make_parsed_row(
                        source, product, draw_number, draw_date, slot, result
                    )
                    records.append(row)
                    body_path = f"raw/{source}/{product}/{row.raw_sha256}.body"
                    bodies[body_path] = body
                    capture["bodyPath"] = body_path
                    captures.append(capture)

        audits = parser.verify_reconciliation(records)
        self.assertEqual(1_000, len(audits))
        self.assertTrue(all(a.status == "TRUE" for a in audits))
        metadata = {"observedDrawIdsByProduct": observed}

        with tempfile.TemporaryDirectory(prefix="lotosi-canonical-full-pool-") as temp:
            root = Path(temp)
            staging = root / "staging"
            source_report = parser.write_staging(records, [], audits, metadata, staging)
            self.assertTrue(source_report["sourceQuorumWindowReady"])
            manifest = {"lakeId": "LOTOSI_RAW_EVIDENCE_LAKE", "captures": captures}
            admission_blockers = builder.stored_evidence_admission_blockers(
                records, audits, manifest, bodies
            )
            self.assertEqual([], admission_blockers)
            parser.add_raw_blobs(records, manifest, bodies, staging)
            database = staging / "database" / "lotosi-canonical-history.db"
            counts = builder.build_sqlite_database(records, audits, [], database)
            self.assertEqual(1_000, counts["canonicalRows"])
            self.assertEqual(2_000, counts["canonicalEvidenceReferences"])
            evidence_dir = staging / "app_files" / "master-raw-lake" / "verified-source-evidence"
            archive = root / "LOTOSI_DATA_POOL_VALIDATION.zip"
            pool.build_archive(database, evidence_dir, archive)
            validation = pool.validate_archive(archive)
            self.assertEqual("READY", validation["status"])
            self.assertEqual(1_000, validation["totalCanonicalRecords"])
            self.assertEqual(2_000, validation["totalEvidenceReferences"])
            self.assertTrue(all(count == 200 for count in validation["streamCounts"].values()))
            self.assertEqual(161, validation["trainingWindowDraws"])
            self.assertEqual("FULL_VERIFIED_APPEND_ONLY", validation["canonicalHistoryPolicy"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
