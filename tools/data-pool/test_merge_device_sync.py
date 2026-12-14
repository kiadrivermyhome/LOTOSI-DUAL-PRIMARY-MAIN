from __future__ import annotations

import shutil
import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "data-pool"))
sys.path.insert(0, str(ROOT / "tools" / "data-pool"))
import build_data_pool as pool
import merge_device_sync as merge


class DeviceSyncMergeTest(unittest.TestCase):
    def setUp(self):
        from test_build_data_pool import DataPoolBuilderTest
        self.fixture = DataPoolBuilderTest()
        self.fixture.setUp()
        self.root = self.fixture.root
        self.base_archive = self.root / "base-pool.zip"
        self.incoming_archive = self.root / "phone-snapshot.zip"
        self.output = self.root / "output"
        self.fixture.make_database()
        self.fixture.write_sample_unparsed_capture(b"initial unparsed capture from phone one")
        pool.build_archive(
            self.fixture.database,
            self.fixture.evidence,
            self.base_archive,
            self.fixture.raw_captures,
        )
        shutil.copyfile(self.base_archive, self.incoming_archive)

    def tearDown(self):
        self.fixture.tearDown()

    def test_merging_identical_phone_snapshot_is_idempotent(self):
        result = merge.build_latest_pool(
            self.base_archive,
            [self.incoming_archive],
            self.output,
            "0123456789abcdef0123456789abcdef01234567",
        )
        self.assertEqual("READY", result["status"])
        self.assertTrue(Path(result["archive"]).is_file())
        self.assertTrue(Path(result["manifest"]).is_file())
        verified = pool.validate_archive(Path(result["archive"]))
        self.assertEqual(805, verified["totalCanonicalRecords"])
        self.assertTrue(all(value == 161 for value in verified["streamCounts"].values()))

    def test_conflicting_immutable_canonical_payload_is_rejected(self):
        base_extract = merge.extract_backup_archive(
            self.base_archive,
            self.root / "base-extract",
        )
        incoming_extract = merge.extract_backup_archive(
            self.incoming_archive,
            self.root / "incoming-extract",
        )
        connection = sqlite3.connect(incoming_extract["database"])
        try:
            connection.execute(
                "UPDATE canonical_draws SET payload_data = ? WHERE product_id = ? AND draw_id = ?",
                ('{"mainNumbers":["44","43","42","41","40","39"],"specialNumber":null}', "MEGA_6_45", "00001"),
            )
            connection.commit()
        finally:
            connection.close()

        with self.assertRaisesRegex(pool.PoolValidationError, "Immutable data conflict"):
            merge.merge_sqlite(base_extract["database"], incoming_extract["database"])

    def test_phone_snapshot_missing_database_is_rejected(self):
        bad = self.root / "bad.zip"
        import zipfile
        import json
        with zipfile.ZipFile(bad, "w") as archive:
            archive.writestr("backup-manifest.json", json.dumps({
                "format": "LOTOSI_BACKUP",
                "formatVersion": 1,
                "contentFiles": []
            }))
        with self.assertRaises(pool.PoolValidationError):
            merge.extract_backup_archive(bad, self.root / "bad-extract")


    def test_merge_append_merges_unparsed_captures_without_changing_canonical_counts(self):
        self.fixture.write_sample_unparsed_capture(b"second device's unparsed response")
        newer_snapshot = self.root / "phone-snapshot-with-more-raw.zip"
        pool.build_archive(
            self.fixture.database,
            self.fixture.evidence,
            newer_snapshot,
            self.fixture.raw_captures,
        )

        result = merge.build_latest_pool(
            self.base_archive,
            [newer_snapshot],
            self.output,
            "0123456789abcdef0123456789abcdef01234567",
        )

        self.assertEqual("READY", result["status"])
        verified = pool.validate_archive(Path(result["archive"]))
        self.assertEqual(805, verified["totalCanonicalRecords"])
        self.assertEqual(1_610, verified["totalEvidenceReferences"])
        self.assertEqual(2, verified["unparsedCaptureRecordCount"])
        self.assertEqual(2, verified["unparsedRawBodyCount"])

    def test_rejects_tampered_unparsed_capture_snapshot_before_publishing_pool(self):
        bad = self.root / "bad-unparsed-snapshot.zip"
        self.fixture.write_sample_unparsed_capture(b"good body")
        pool.build_archive(
            self.fixture.database,
            self.fixture.evidence,
            bad,
            self.fixture.raw_captures,
        )
        raw_body = next(self.fixture.raw_captures.glob("*.body.gz"))
        raw_body.write_bytes(__import__("gzip").compress(b"tampered body"))
        bad.unlink()
        pool.build_archive(
            self.fixture.database,
            self.fixture.evidence,
            bad,
            self.fixture.raw_captures,
        )

        with self.assertRaisesRegex(pool.PoolValidationError, "UNPARSED capture body SHA-256 mismatch"):
            merge.build_latest_pool(
                self.base_archive,
                [bad],
                self.output,
                "0123456789abcdef0123456789abcdef01234567",
            )
        self.assertFalse((self.output / "LOTOSI_DATA_POOL.zip").exists())



if __name__ == "__main__":
    unittest.main()
