from __future__ import annotations

import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import verify_canonical_staging_report as validator


SOURCE_COMMIT = "a" * 40
DATABASE_BYTES = b"synthetic canonical sqlite v3 bytes for publisher hash contract"


def ready_report():
    streams = {}
    stream_counts = {}
    counts = {
        "POWER_6_55::EVENING": 180,
        "MAX_3D_PRO::EVENING": 161,
        "MEGA_6_45::EVENING": 200,
        "MAX_3D::EVENING": 190,
        "LOTTO_5_35::ALL_SESSIONS": 200,
    }
    for name in sorted(validator.EXPECTED_STREAMS):
        streams[name] = {
            "trueDrawCount": counts[name],
            "latestObservedDrawId": "00200",
            "latestTrueDrawId": "00200",
            "latestContiguousTrueDrawCount": 161,
            "minimumRequired": 161,
            "quorumWindowReady": True,
            "statusCounts": {"TRUE": counts[name], "PENDING": 0, "CONFLICT": 0},
        }
        stream_counts[name] = counts[name]
    canonical_rows = sum(counts.values())
    evidence_refs = canonical_rows * 2
    return {
        "schemaVersion": 1,
        "status": "CANONICAL_SQLITE_V3_READY_AWAITING_MANUAL_RELEASE",
        "sourceCommitSha": SOURCE_COMMIT,
        "canonicalDatabaseReady": True,
        "dataPoolReady": True,
        "canonicalAdmission": "2_OF_4_TRUE_FULL_HISTORY_LATEST_161_CONTIGUOUS",
        "trainingEligible": False,
        "releasePublished": False,
        "canonicalRowsCreated": canonical_rows,
        "canonicalEvidenceReferences": evidence_refs,
        "canonicalDatabaseBytes": len(DATABASE_BYTES),
        "canonicalDatabaseSha256": hashlib.sha256(DATABASE_BYTES).hexdigest(),
        "streams": streams,
        "dataPoolValidation": {
            "status": "READY",
            "minimumDrawsPerStream": 161,
            "minimumDrawsPerStream": 161,
            "canonicalHistoryPolicy": "FULL_VERIFIED_APPEND_ONLY",
            "totalCanonicalRecords": canonical_rows,
            "totalEvidenceReferences": evidence_refs,
            "streamCounts": stream_counts,
        },
    }


class CanonicalStagingProvenanceTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="lotosi-staging-validator-")
        self.root = Path(self.temp.name)
        self.database = self.root / "lotosi-canonical-history.db"
        self.database.write_bytes(DATABASE_BYTES)

    def tearDown(self):
        self.temp.cleanup()

    def verify(self, report=None, source_commit=SOURCE_COMMIT, database=None):
        return validator.validate_staging_report(
            report or ready_report(),
            source_commit,
            database or self.database,
        )

    def test_accepts_only_a_complete_same_commit_five_stream_ready_report_and_real_file_hash(self):
        result = self.verify()
        self.assertEqual("CANONICAL_STAGING_PROVENANCE_AND_READINESS_PASS", result["status"])
        self.assertEqual(5, result["fiveStreamsValidated"])
        self.assertEqual(931, result["canonicalRows"])
        self.assertFalse(result["trainingEligible"])
        self.assertFalse(result["releasePublished"])

    def test_rejects_report_from_a_different_commit(self):
        with self.assertRaisesRegex(validator.StagingReportRejected, "source commit"):
            self.verify(source_commit="c" * 40)

    def test_rejects_missing_or_extra_stream(self):
        report = ready_report()
        report["streams"].pop("LOTTO_5_35::ALL_SESSIONS")
        with self.assertRaisesRegex(validator.StagingReportRejected, "coverage mismatch"):
            self.verify(report)

    def test_rejects_latest_true_id_older_than_latest_observed_id(self):
        report = ready_report()
        report["streams"]["LOTTO_5_35::ALL_SESSIONS"]["latestTrueDrawId"] = "00160"
        with self.assertRaisesRegex(validator.StagingReportRejected, "does not equal"):
            self.verify(report)

    def test_rejects_stale_160_true_window(self):
        report = ready_report()
        row = report["streams"]["MEGA_6_45::EVENING"]
        row["latestContiguousTrueDrawCount"] = 160
        row["quorumWindowReady"] = False
        with self.assertRaisesRegex(validator.StagingReportRejected, "fewer than 161"):
            self.verify(report)

    def test_rejects_training_authorization_or_claimed_prior_release(self):
        for field, value in (("trainingEligible", True), ("releasePublished", True)):
            report = ready_report()
            report[field] = value
            with self.subTest(field=field), self.assertRaises(validator.StagingReportRejected):
                self.verify(report)

    def test_rejects_a_truncated_canonical_history_manifest(self):
        report = ready_report()
        report["dataPoolValidation"]["canonicalHistoryPolicy"] = "LATEST_161_ONLY"
        with self.assertRaisesRegex(validator.StagingReportRejected, "full append-only"):
            self.verify(report)

    def test_rejects_if_production_data_pool_validator_is_not_ready(self):
        report = ready_report()
        report["dataPoolValidation"]["status"] = "BLOCKED"
        with self.assertRaisesRegex(validator.StagingReportRejected, "did not return READY"):
            self.verify(report)

    def test_rejects_mismatched_sqlite_and_validated_archive_counts(self):
        report = ready_report()
        report["dataPoolValidation"]["totalCanonicalRecords"] = 804
        with self.assertRaisesRegex(validator.StagingReportRejected, "record count differs"):
            self.verify(report)

    def test_rejects_missing_canonical_database(self):
        report = ready_report()
        with self.assertRaisesRegex(validator.StagingReportRejected, "file is missing"):
            self.verify(report, database=self.root / "missing.db")

    def test_rejects_canonical_database_hash_or_size_mismatch(self):
        report = ready_report()
        tampered = self.root / "tampered.db"
        tampered.write_bytes(DATABASE_BYTES + b"-tampered")
        with self.assertRaisesRegex(validator.StagingReportRejected, "file size"):
            self.verify(report, database=tampered)
        tampered.write_bytes(b"x" * len(DATABASE_BYTES))
        with self.assertRaisesRegex(validator.StagingReportRejected, "SHA-256"):
            self.verify(report, database=tampered)

    def test_command_line_validates_report_and_sqlite_without_mutating_them(self):
        report = ready_report()
        report_path = self.root / "report.json"
        report_path.write_text(json.dumps(report), encoding="utf-8")
        original_report = report_path.read_bytes()
        original_database = self.database.read_bytes()
        self.assertEqual(0, validator.main([
            "--report", str(report_path),
            "--source-commit", SOURCE_COMMIT,
            "--database", str(self.database),
        ]))
        self.assertEqual(original_report, report_path.read_bytes())
        self.assertEqual(original_database, self.database.read_bytes())


if __name__ == "__main__":
    unittest.main(verbosity=2)
