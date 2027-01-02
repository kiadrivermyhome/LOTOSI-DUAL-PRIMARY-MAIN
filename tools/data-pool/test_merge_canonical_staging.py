from __future__ import annotations

import shutil
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "data-pool"))

import build_data_pool as pool
import merge_canonical_staging as staging_merge


class CanonicalStagingMergeTests(unittest.TestCase):
    def setUp(self):
        from test_build_data_pool import DataPoolBuilderTest

        self.fixture = DataPoolBuilderTest()
        self.fixture.setUp()
        self.root = self.fixture.root
        self.staging = self.root / "staging"
        self.base_archive = self.root / "published-base.zip"
        self.output = self.root / "output"
        self.source_commit = "0123456789abcdef0123456789abcdef01234567"

    def tearDown(self):
        self.fixture.tearDown()

    def prepare_staging(self, per_stream: int):
        self.fixture.make_database(per_stream=per_stream)
        self.fixture.write_sample_unparsed_capture(b"canonical staging raw capture")
        database_dir = self.staging / "database"
        evidence_dir = self.staging / "app_files" / "master-raw-lake" / "verified-source-evidence"
        raw_dir = self.staging / "app_files" / "master-raw-lake" / "unparsed-captures"
        database_dir.mkdir(parents=True, exist_ok=True)
        evidence_dir.mkdir(parents=True, exist_ok=True)
        raw_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(self.fixture.database, database_dir / "lotosi-canonical-history.db")
        for source in self.fixture.evidence.iterdir():
            if source.is_file():
                shutil.copyfile(source, evidence_dir / source.name)
        for source in self.fixture.raw_captures.iterdir():
            if source.is_file():
                shutil.copyfile(source, raw_dir / source.name)

    def test_publishes_initial_staging_without_losing_full_verified_history(self):
        self.prepare_staging(161)
        result = staging_merge.build_full_history_pool(
            self.staging,
            self.output,
            self.source_commit,
        )
        verified = pool.validate_archive(Path(result["archive"]))
        self.assertEqual("READY", result["status"])
        self.assertEqual(805, verified["totalCanonicalRecords"])
        self.assertEqual(1_610, verified["totalEvidenceReferences"])
        self.assertEqual("FULL_VERIFIED_APPEND_ONLY", verified["canonicalHistoryPolicy"])
        self.assertEqual("DISTRIBUTION_SLIDING_WINDOW_LATEST_200_PER_PRODUCT", verified["distributionPolicy"])
        self.assertEqual(161, verified["trainingWindowDraws"])

    def test_merging_server_staging_into_published_pool_is_append_only_and_idempotent(self):
        self.prepare_staging(201)
        pool.build_archive(
            self.fixture.database,
            self.fixture.evidence,
            self.base_archive,
            self.fixture.raw_captures,
        )
        result = staging_merge.build_full_history_pool(
            self.staging,
            self.output,
            self.source_commit,
            self.base_archive,
        )
        verified = pool.validate_archive(Path(result["archive"]))
        self.assertEqual(1_000, verified["totalCanonicalRecords"])
        self.assertEqual(2_000, verified["totalEvidenceReferences"])
        self.assertTrue(all(count == 200 for count in verified["streamCounts"].values()))
        # The incoming server Canonical database remains complete; only the ZIP is capped.
        import sqlite3
        source = sqlite3.connect(self.staging / "database" / "lotosi-canonical-history.db")
        try:
            self.assertEqual(1_005, source.execute("SELECT COUNT(*) FROM canonical_draws").fetchone()[0])
        finally:
            source.close()
        self.assertEqual("FULL_VERIFIED_APPEND_ONLY", verified["canonicalHistoryPolicy"])
        self.assertEqual("DISTRIBUTION_SLIDING_WINDOW_LATEST_200_PER_PRODUCT", verified["distributionPolicy"])
        self.assertTrue(result["mergedCanonicalStaging"]["usedPublishedBasePool"])
        self.assertEqual(
            {
                "canonical_draws": 5,
                "canonical_draw_evidence": 10,
                "source_reconciliation_audits": 0,
                "source_reconciliation_source_audits": 0,
            },
            result["mergedCanonicalStaging"]["databaseRowsInserted"],
        )
        # The published base is a bounded 200-draw distribution snapshot.
        # Reintroducing the one older draw from each staging stream requires
        # its two immutable metadata files; build_archive trims it again.
        self.assertEqual(10, result["mergedCanonicalStaging"]["evidenceFilesAdded"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
