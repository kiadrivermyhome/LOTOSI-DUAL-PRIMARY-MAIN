from __future__ import annotations

import copy
import tempfile
import unittest
from pathlib import Path

import verify_canonical_staging_report as validator


SOURCE_COMMIT = "a" * 40


def ready_report():
    streams = {}
    stream_counts = {}
    for name in sorted(validator.EXPECTED_STREAMS):
        streams[name] = {
            "trueDrawCount": 161,
            "latestObservedDrawId": "00161",
            "latestTrueDrawId": "00161",
            "latestContiguousTrueDrawCount": 161,
            "minimumRequired": 161,
            "quorumWindowReady": True,
            "statusCounts": {"TRUE": 161, "PENDING": 0, "CONFLICT": 0},
        }
        stream_counts[name] = 161
    return {
        "schemaVersion": 1,
        "status": "CANONICAL_SQLITE_V3_READY_AWAITING_MANUAL_RELEASE",
        "sourceCommitSha": SOURCE_COMMIT,
        "canonicalDatabaseReady": True,
        "dataPoolReady": True,
        "canonicalAdmission": "161_TRUE_AND_PRODUCTION_DATA_POOL_VALIDATOR_PASS",
        "trainingEligible": False,
        "releasePublished": False,
        "canonicalRowsCreated": 805,
        "canonicalEvidenceReferences": 1610,
        "canonicalDatabaseBytes": 128 * 1024,
        "canonicalDatabaseSha256": "b" * 64,
        "streams": streams,
        "dataPoolValidation": {
            "status": "READY",
            "minimumDrawsPerStream": 161,
            "totalCanonicalRecords": 805,
            "totalEvidenceReferences": 1610,
            "streamCounts": stream_counts,
        },
    }


class CanonicalStagingProvenanceTests(unittest.TestCase):
    def test_accepts_only_a_complete_same_commit_five_stream_ready_report(self):
        result = validator.validate_staging_report(ready_report(), SOURCE_COMMIT)
        self.assertEqual("CANONICAL_STAGING_PROVENANCE_AND_READINESS_PASS", result["status"])
        self.assertEqual(5, result["fiveStreamsValidated"])
        self.assertEqual(805, result["canonicalRows"])
        self.assertFalse(result["trainingEligible"])
        self.assertFalse(result["releasePublished"])

    def test_rejects_report_from_a_different_commit(self):
        with self.assertRaisesRegex(validator.StagingReportRejected, "source commit"):
            validator.validate_staging_report(ready_report(), "c" * 40)

    def test_rejects_missing_or_extra_stream(self):
        report = ready_report()
        report["streams"].pop("LOTTO_5_35::ALL_SESSIONS")
        with self.assertRaisesRegex(validator.StagingReportRejected, "coverage mismatch"):
            validator.validate_staging_report(report, SOURCE_COMMIT)

    def test_rejects_latest_true_id_older_than_latest_observed_id(self):
        report = ready_report()
        row = report["streams"]["LOTTO_5_35::ALL_SESSIONS"]
        row["latestTrueDrawId"] = "00160"
        with self.assertRaisesRegex(validator.StagingReportRejected, "does not equal"):
            validator.validate_staging_report(report, SOURCE_COMMIT)

    def test_rejects_stale_160_true_window(self):
        report = ready_report()
        row = report["streams"]["MEGA_6_45::EVENING"]
        row["latestContiguousTrueDrawCount"] = 160
        row["quorumWindowReady"] = False
        with self.assertRaisesRegex(validator.StagingReportRejected, "fewer than 161"):
            validator.validate_staging_report(report, SOURCE_COMMIT)

    def test_rejects_training_authorization_or_claimed_prior_release(self):
        for field, value in (("trainingEligible", True), ("releasePublished", True)):
            report = ready_report()
            report[field] = value
            with self.subTest(field=field), self.assertRaises(validator.StagingReportRejected):
                validator.validate_staging_report(report, SOURCE_COMMIT)

    def test_rejects_if_production_data_pool_validator_is_not_ready(self):
        report = ready_report()
        report["dataPoolValidation"]["status"] = "BLOCKED"
        with self.assertRaisesRegex(validator.StagingReportRejected, "did not return READY"):
            validator.validate_staging_report(report, SOURCE_COMMIT)

    def test_rejects_mismatched_sqlite_and_validated_archive_counts(self):
        report = ready_report()
        report["dataPoolValidation"]["totalCanonicalRecords"] = 804
        with self.assertRaisesRegex(validator.StagingReportRejected, "record count differs"):
            validator.validate_staging_report(report, SOURCE_COMMIT)

    def test_command_line_validates_report_without_mutating_it(self):
        report = ready_report()
        with tempfile.TemporaryDirectory(prefix="lotosi-staging-report-") as temp:
            path = Path(temp) / "report.json"
            import json
            path.write_text(json.dumps(report), encoding="utf-8")
            original = path.read_bytes()
            self.assertEqual(0, validator.main(["--report", str(path), "--source-commit", SOURCE_COMMIT]))
            self.assertEqual(original, path.read_bytes())


if __name__ == "__main__":
    unittest.main(verbosity=2)
