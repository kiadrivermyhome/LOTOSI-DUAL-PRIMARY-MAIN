from __future__ import annotations

import gzip
import json
import sqlite3
import struct
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools" / "data-pool"))
import build_data_pool as pool


class DataPoolBuilderTest(unittest.TestCase):
    @staticmethod
    def write_java_utf(output, value):
        encoded = value.encode("utf-8")
        output.extend(struct.pack(">H", len(encoded)))
        output.extend(encoded)

    @classmethod
    def encode_evidence_metadata(cls, source, product, draw_id, draw_at_ms, slot, raw_sha, raw_length, normalized_result):
        output = bytearray(struct.pack(">ii", 0x4C4F5445, 4))
        cls.write_java_utf(output, source)
        cls.write_java_utf(output, product)
        cls.write_java_utf(output, draw_id)
        seconds, millis = divmod(draw_at_ms, 1000)
        output.extend(struct.pack(">qi", seconds, millis * 1_000_000))
        cls.write_java_utf(output, slot)
        cls.write_java_utf(output, normalized_result)
        retrieved_seconds, retrieved_millis = divmod(draw_at_ms + 60_000, 1000)
        output.extend(struct.pack(">qi", retrieved_seconds, retrieved_millis * 1_000_000))
        cls.write_java_utf(output, "approved-html-dom-v2")
        cls.write_java_utf(output, raw_sha)
        cls.write_java_utf(output, "https://fixture.invalid/requested")
        cls.write_java_utf(output, "https://fixture.invalid/final")
        output.extend(struct.pack(">ii", 200, 0))
        output.extend(struct.pack(">i", raw_length))
        return bytes(output)

    @classmethod
    def encode_raw_capture_metadata(
        cls, requested_url, final_url, retrieved_at_ms, status, content_type,
        body_sha, body_length, headers, source="XSKT_COM_VN",
        product="MEGA_6_45", role="DISCOVERY_INDEX", identity=None,
    ):
        output = bytearray(struct.pack(">ii", 0x4C4F5257, 2))
        cls.write_java_utf(output, source)
        cls.write_java_utf(output, product)
        cls.write_java_utf(output, role)
        output.append(0 if identity is None else 1)
        identity_key = ""
        if identity is not None:
            draw_id, draw_at_seconds, draw_at_nanos, draw_slot = identity
            cls.write_java_utf(output, draw_id)
            output.extend(struct.pack(">qi", draw_at_seconds, draw_at_nanos))
            cls.write_java_utf(output, draw_slot)
            identity_key = f"{draw_id}|{draw_at_seconds}|{draw_at_nanos}|{draw_slot}"
        cls.write_java_utf(output, requested_url)
        cls.write_java_utf(output, final_url)
        seconds, millis = divmod(retrieved_at_ms, 1000)
        output.extend(struct.pack(">qi", seconds, millis * 1_000_000))
        output.extend(struct.pack(">i", status))
        cls.write_java_utf(output, content_type)
        cls.write_java_utf(output, body_sha)
        output.extend(struct.pack(">i", body_length))
        output.extend(struct.pack(">i", len(headers)))
        for name, value in headers.items():
            cls.write_java_utf(output, name)
            cls.write_java_utf(output, value)
        metadata_checksum = pool.sha256_bytes(bytes(output))
        cls.write_java_utf(output, metadata_checksum)
        return bytes(output), source, product, role, identity_key

    def write_sample_unparsed_capture(self, body=b"<html>unparsed fixture</html>"):
        body_sha = pool.sha256_bytes(body)
        metadata, source, product, role, identity_key = self.encode_raw_capture_metadata(
            "https://xskt.com.vn/xsmega645/200-ngay",
            "https://xskt.com.vn/xsmega645/200-ngay",
            1_797_000_000_123,
            200,
            "text/html",
            body_sha,
            len(body),
            {"content-type": "text/html"},
        )
        stable_key = chr(0).join([
            "LOTOSI_RAW_CAPTURE_V2", source, product, role, identity_key, body_sha
        ]).encode("utf-8")
        capture_id = pool.sha256_bytes(stable_key)
        (self.raw_captures / f"{body_sha}.body.gz").write_bytes(gzip.compress(body))
        (self.raw_captures / f"{capture_id}.capture").write_bytes(metadata)
        return capture_id, body_sha
    def test_raw_validator_rejects_more_than_200_distinct_draw_ids_per_product(self):
        members = {}
        for index in range(1, 202):
            body = f"raw-result-{index}".encode()
            body_sha = pool.sha256_bytes(body)
            metadata, source, product, role, identity_key = self.encode_raw_capture_metadata(
                "https://xskt.com.vn/xsmega645/result",
                "https://xskt.com.vn/xsmega645/result",
                1_797_000_000_123 + index,
                200,
                "text/html",
                body_sha,
                len(body),
                {"content-type": "text/html"},
                role="DATED_RESULT",
                identity=(f"{index:05d}", 1_797_000_000 + index, 0, "EVENING"),
            )
            stable_key = chr(0).join([
                "LOTOSI_RAW_CAPTURE_V2", source, product, role, identity_key, body_sha
            ]).encode("utf-8")
            record_id = pool.sha256_bytes(stable_key)
            members[f"{pool.RAW_CAPTURE_PREFIX}{record_id}.capture"] = metadata
            members[f"{pool.RAW_CAPTURE_PREFIX}{body_sha}.body.gz"] = gzip.compress(body)

        archive_path = self.root / "raw-overflow.zip"
        with zipfile.ZipFile(archive_path, "w") as archive:
            for name, body in members.items():
                archive.writestr(name, body)

        with zipfile.ZipFile(archive_path, "r") as archive:
            with self.assertRaisesRegex(
                pool.PoolValidationError,
                "RAW capture window exceeds 200 distinct Draw IDs for MEGA_6_45: 201",
            ):
                pool.verify_raw_capture_files(
                    archive,
                    [name for name in archive.namelist() if name.startswith(pool.RAW_CAPTURE_PREFIX)],
                )

    def test_raw_validator_rejects_more_than_200_discovery_indexes_per_product(self):
        members = {}
        for index in range(1, 202):
            body = f"discovery-index-{index}".encode()
            body_sha = pool.sha256_bytes(body)
            metadata, source, product, role, identity_key = self.encode_raw_capture_metadata(
                "https://xskt.com.vn/xsmega645/index",
                "https://xskt.com.vn/xsmega645/index",
                1_797_000_000_123 + index,
                200,
                "text/html",
                body_sha,
                len(body),
                {"content-type": "text/html"},
                role="DISCOVERY_INDEX",
            )
            stable_key = chr(0).join([
                "LOTOSI_RAW_CAPTURE_V2", source, product, role, identity_key, body_sha
            ]).encode("utf-8")
            record_id = pool.sha256_bytes(stable_key)
            members[f"{pool.RAW_CAPTURE_PREFIX}{record_id}.capture"] = metadata
            members[f"{pool.RAW_CAPTURE_PREFIX}{body_sha}.body.gz"] = gzip.compress(body)

        archive_path = self.root / "discovery-overflow.zip"
        with zipfile.ZipFile(archive_path, "w") as archive:
            for name, body in members.items():
                archive.writestr(name, body)

        with zipfile.ZipFile(archive_path, "r") as archive:
            with self.assertRaisesRegex(
                pool.PoolValidationError,
                "discovery-index window exceeds 200 captures for MEGA_6_45: 201",
            ):
                pool.verify_raw_capture_files(
                    archive,
                    [name for name in archive.namelist() if name.startswith(pool.RAW_CAPTURE_PREFIX)],
                )

    def test_rejects_tampered_v2_metadata_checksum_before_pool_publication(self):
        self.make_database()
        capture_id, _ = self.write_sample_unparsed_capture()
        metadata_file = self.raw_captures / f"{capture_id}.capture"
        encoded = bytearray(metadata_file.read_bytes())
        encoded[-1] = ord("1") if encoded[-1] != ord("1") else ord("0")
        metadata_file.write_bytes(encoded)

        with self.assertRaisesRegex(pool.PoolValidationError, "metadata checksum mismatch"):
            pool.build_archive(
                self.database,
                self.evidence,
                self.archive,
                self.raw_captures,
            )
        self.assertFalse(self.archive.exists())

    def test_parses_legacy_v1_raw_capture_with_original_metadata_hash_id(self):
        body = b"legacy raw body"
        body_sha = pool.sha256_bytes(body)
        output = bytearray(struct.pack(">ii", 0x4C4F5257, 1))
        self.write_java_utf(output, "https://legacy.example.org/request")
        self.write_java_utf(output, "https://legacy.example.org/final")
        output.extend(struct.pack(">qi", 1_797_000_000, 123_000_000))
        output.extend(struct.pack(">i", 200))
        self.write_java_utf(output, "text/html")
        self.write_java_utf(output, body_sha)
        output.extend(struct.pack(">i", len(body)))
        output.extend(struct.pack(">i", 1))
        self.write_java_utf(output, "content-type")
        self.write_java_utf(output, "text/html")
        encoded = bytes(output)

        parsed = pool._parse_raw_capture_metadata(encoded)

        self.assertEqual((body_sha, len(body), pool.sha256_bytes(encoded), None, None, None), parsed)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="lotosi-data-pool-test-")
        self.root = Path(self.temp.name)
        self.database = self.root / "lotosi-canonical-history.db"
        self.evidence = self.root / "immutable-source-evidence"
        self.evidence.mkdir()
        self.raw_captures = self.root / "master-raw-lake" / "unparsed-captures"
        self.raw_captures.mkdir(parents=True)
        self.archive = self.root / "LOTOSI_DATA_POOL.zip"

    def tearDown(self):
        self.temp.cleanup()

    def make_database(self, per_stream=161):
        source_bodies = {
            "XSKT_COM_VN": b"raw-provider-body-xskt-test",
            "MINH_CHINH": b"raw-provider-body-minhchinh-test",
        }
        source_hashes = {source: pool.sha256_bytes(body) for source, body in source_bodies.items()}
        for source, body in source_bodies.items():
            (self.evidence / f"{source_hashes[source]}.raw.gz").write_bytes(gzip.compress(body))

        db = sqlite3.connect(self.database)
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
                FOREIGN KEY (attempt_id) REFERENCES source_reconciliation_audits(attempt_id)
                    ON DELETE RESTRICT
            );
        """)
        db.execute("PRAGMA user_version=5")

        all_index = 0
        metadata_counter = 0
        for scope, (product, configured_slots) in pool.STREAMS.items():
            for index in range(per_stream):
                all_index += 1
                if product == "LOTTO_5_35":
                    # One provider-issued ID sequence alternates DAY_13 / NIGHT_21.
                    draw_number = index + 1
                    slot = "DAY_13" if index % 2 == 0 else "NIGHT_21"
                    day_offset = index // 2
                    session_hour = 13 if index % 2 == 0 else 21
                    draw_at = 1_790_000_000_000 + day_offset * 86_400_000 + session_hour * 3_600_000
                else:
                    draw_number = index + 1
                    slot = sorted(configured_slots)[0]
                    draw_at = 1_790_000_000_000 + all_index * 86_400_000
                draw_id = f"{draw_number:05d}"
                if product in {"MEGA_6_45", "POWER_6_55"}:
                    maximum = 45 if product == "MEGA_6_45" else 55
                    main = [str(value) for value in range(1, 7)]
                    payload = {"mainNumbers": main, "specialNumber": None}
                    kind = "NUMBER_DRAW"
                elif product == "LOTTO_5_35":
                    payload = {"mainNumbers": ["1", "2", "3", "4", "5"], "specialNumber": "12"}
                    kind = "NUMBER_DRAW"
                else:
                    payload = {"prizeGroups": {
                        "SPECIAL": ["000", "001"],
                        "FIRST": ["002", "003", "004", "005"],
                        "SECOND": ["006", "007", "008", "009", "010", "011"],
                        "THIRD": ["012", "013", "014", "015", "016", "017", "018", "019"],
                    }}
                    kind = "THREE_DIGIT_DRAW"

                db.execute("""
                    INSERT INTO canonical_draws (
                        product_id, draw_id, draw_at_epoch_ms, draw_slot, pool_id,
                        payload_kind, payload_data, verification_status, saved_at_epoch_ms
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, 'TRUE', ?)
                """, (product, draw_id, draw_at, slot, product, kind, json.dumps(payload), draw_at))
                for source, raw_sha in source_hashes.items():
                    metadata_counter += 1
                    normalized_result = pool._normalized_payload(product, kind, json.dumps(payload))
                    metadata = self.encode_evidence_metadata(
                        source, product, draw_id, draw_at, slot, raw_sha,
                        len(source_bodies[source]), normalized_result
                    )
                    metadata_id = pool.sha256_bytes(metadata)
                    (self.evidence / f"{metadata_id}.evidence.gz").write_bytes(gzip.compress(metadata))
                    db.execute("""
                        INSERT INTO canonical_draw_evidence (
                            product_id, draw_id, draw_at_epoch_ms, draw_slot, source_id, evidence_sha256
                        ) VALUES (?, ?, ?, ?, ?, ?)
                    """, (product, draw_id, draw_at, slot, source, metadata_id))
        db.commit()
        db.close()

    def test_rejects_evidence_normalized_payload_that_differs_from_canonical_history(self):
        self.make_database()
        metadata = next(
            path for path in self.evidence.glob("*.evidence.gz")
            if b"MEGA_6_45" in gzip.decompress(path.read_bytes())
        )
        encoded = gzip.decompress(metadata.read_bytes())
        marker = b"1,2,3,4,5,6"
        self.assertIn(marker, encoded)
        tampered = encoded.replace(marker, b"1,2,3,4,5,7", 1)
        metadata_id = pool.sha256_bytes(tampered)
        metadata.unlink()
        (self.evidence / f"{metadata_id}.evidence.gz").write_bytes(gzip.compress(tampered))
        db = sqlite3.connect(self.database)
        old_id = metadata.stem.removesuffix(".evidence")
        db.execute(
            "UPDATE canonical_draw_evidence SET evidence_sha256=? WHERE evidence_sha256=?",
            (metadata_id, old_id),
        )
        db.commit()
        db.close()
        with self.assertRaisesRegex(pool.PoolValidationError, "normalized payload does not match Canonical History"):
            pool.build_archive(self.database, self.evidence, self.archive)
        self.assertFalse(self.archive.exists())

    def test_builds_pool_when_all_five_product_streams_have_161_verified_draws(self):
        self.make_database()
        pool.build_archive(self.database, self.evidence, self.archive)
        manifest = pool.validate_archive(self.archive)
        self.assertEqual("READY", manifest["status"])
        self.assertEqual(805, manifest["totalCanonicalRecords"])
        self.assertEqual(5, len(manifest["streamCounts"]))
        self.assertTrue(all(count == 161 for count in manifest["streamCounts"].values()))
        self.assertEqual(
            161,
            manifest["streamCounts"]["LOTTO_5_35"],
        )

    def test_uses_maximum_gzip_compression_without_changing_evidence_payload_bytes(self):
        self.make_database()
        original_payloads = {
            path.name: gzip.decompress(path.read_bytes())
            for path in self.evidence.glob("*.gz")
        }

        pool.build_archive(self.database, self.evidence, self.archive)

        with zipfile.ZipFile(self.archive, "r") as archive:
            gzip_members = [
                info for info in archive.infolist()
                if info.filename.endswith(".gz")
            ]
            self.assertTrue(gzip_members)
            for info in gzip_members:
                self.assertEqual(zipfile.ZIP_STORED, info.compress_type)
                normalized_gzip = archive.read(info.filename)
                self.assertEqual(0, int.from_bytes(normalized_gzip[4:8], "little"))
                self.assertEqual(
                    original_payloads[Path(info.filename).name],
                    gzip.decompress(normalized_gzip),
                )

    def test_distribution_snapshot_caps_each_product_at_latest_200_without_mutating_server_canonical(self):
        self.make_database(per_stream=201)
        before = sqlite3.connect(self.database)
        try:
            server_count = before.execute("SELECT COUNT(*) FROM canonical_draws").fetchone()[0]
        finally:
            before.close()

        pool.build_archive(self.database, self.evidence, self.archive)
        manifest = pool.validate_archive(self.archive)

        self.assertEqual(1_000, manifest["totalCanonicalRecords"])
        self.assertTrue(all(count == 200 for count in manifest["streamCounts"].values()))
        self.assertEqual(200, manifest["maximumRawDrawsPerStream"])
        self.assertEqual(
            "FULL_VERIFIED_APPEND_ONLY",
            manifest["canonicalHistoryPolicy"],
        )
        self.assertEqual(161, manifest["minimumCanonicalDrawsPerStream"])
        self.assertEqual(161, manifest["trainingWindowDraws"])

        after = sqlite3.connect(self.database)
        try:
            self.assertEqual(
                server_count,
                after.execute("SELECT COUNT(*) FROM canonical_draws").fetchone()[0],
            )
        finally:
            after.close()

    def test_allows_older_canonical_gap_outside_latest161_training_window(self):
        self.make_database(per_stream=190)
        database = sqlite3.connect(self.database)
        try:
            metadata_ids = [
                row[0] for row in database.execute(
                    "SELECT evidence_sha256 FROM canonical_draw_evidence WHERE draw_id='00001'"
                )
            ]
            database.execute("DELETE FROM canonical_draw_evidence WHERE draw_id='00001'")
            database.execute("DELETE FROM canonical_draws WHERE draw_id='00001'")
            database.commit()
        finally:
            database.close()
        for metadata_id in metadata_ids:
            (self.evidence / f"{metadata_id}.evidence.gz").unlink(missing_ok=True)

        pool.build_archive(self.database, self.evidence, self.archive)
        manifest = pool.validate_archive(self.archive)
        self.assertEqual(945, manifest["totalCanonicalRecords"])
        self.assertTrue(all(count == 189 for count in manifest["streamCounts"].values()))

    def test_rejects_a_gap_inside_latest161_training_window(self):
        self.make_database(per_stream=190)
        database = sqlite3.connect(self.database)
        try:
            metadata_ids = [
                row[0] for row in database.execute(
                    "SELECT evidence_sha256 FROM canonical_draw_evidence WHERE draw_id='00100'"
                )
            ]
            database.execute("DELETE FROM canonical_draw_evidence WHERE draw_id='00100'")
            database.execute("DELETE FROM canonical_draws WHERE draw_id='00100'")
            database.commit()
        finally:
            database.close()
        for metadata_id in metadata_ids:
            (self.evidence / f"{metadata_id}.evidence.gz").unlink(missing_ok=True)

        with self.assertRaisesRegex(pool.PoolValidationError, "latest 161 Canonical TRUE Draw IDs are not consecutive"):
            pool.build_archive(self.database, self.evidence, self.archive)
        self.assertFalse(self.archive.exists())

    def test_rejects_pool_when_any_stream_has_fewer_than_161_verified_draws(self):
        self.make_database(per_stream=160)
        with self.assertRaisesRegex(pool.PoolValidationError, "requires at least 161 verified TRUE draws"):
            pool.build_archive(self.database, self.evidence, self.archive)
        self.assertFalse(self.archive.exists())

    def test_refuses_pool_if_evidence_metadata_record_is_missing(self):
        self.make_database()
        metadata = next(self.evidence.glob("*.evidence.gz"))
        metadata.unlink()
        with self.assertRaisesRegex(pool.PoolValidationError, "Canonical evidence reference has no server file"):
            pool.build_archive(self.database, self.evidence, self.archive)
        self.assertFalse(self.archive.exists())

    def test_refuses_pool_if_evidence_blob_hash_does_not_match_canonical_reference(self):
        self.make_database()
        blob = next(self.evidence.glob("*.raw.gz"))
        blob.write_bytes(gzip.compress(b"tampered raw body"))
        with self.assertRaisesRegex(pool.PoolValidationError, "SHA-256 mismatch"):
            pool.build_archive(self.database, self.evidence, self.archive)
        self.assertFalse(self.archive.exists())


    def test_lotto_special_number_may_overlap_a_main_number(self):
        payload = {"mainNumbers": ["1", "2", "3", "4", "5"], "specialNumber": "5"}
        self.assertTrue(pool._payload_is_valid("LOTTO_5_35", "NUMBER_DRAW", json.dumps(payload)))

    def test_lotto_main_numbers_must_remain_unique(self):
        payload = {"mainNumbers": ["1", "2", "2", "4", "5"], "specialNumber": "5"}
        self.assertFalse(pool._payload_is_valid("LOTTO_5_35", "NUMBER_DRAW", json.dumps(payload)))

    def test_six_number_games_reject_duplicate_main_numbers(self):
        for product, maximum in (("MEGA_6_45", 45), ("POWER_6_55", 55)):
            payload = {"mainNumbers": ["1", "2", "2", "4", "5", "6"],
                       "specialNumber": None if product == "MEGA_6_45" else "30"}
            self.assertFalse(pool._payload_is_valid(product, "NUMBER_DRAW", json.dumps(payload)))

    def test_three_digit_draw_allows_repeated_lots_but_requires_exactly_twenty(self):
        payload = {"prizeGroups": {
            "SPECIAL": ["001", "001"],
            "FIRST": ["002", "002", "003", "004"],
            "SECOND": ["005", "005", "006", "007", "008", "009"],
            "THIRD": ["010", "011", "012", "013", "014", "015", "016", "017"],
        }}
        self.assertEqual(20, sum(len(values) for values in payload["prizeGroups"].values()))
        self.assertTrue(pool._payload_is_valid("MAX_3D", "THREE_DIGIT_DRAW", json.dumps(payload)))
        ordered_payload = {"prizeGroups": {key: list(values) for key, values in payload["prizeGroups"].items()}}
        ordered_payload["prizeGroups"]["SPECIAL"] = ["002", "001"]
        self.assertTrue(pool._payload_is_valid("MAX_3D", "THREE_DIGIT_DRAW", json.dumps(ordered_payload)))

    def test_three_digit_draw_rejects_any_count_other_than_twenty_lots(self):
        payload = {
            "SPECIAL": ["001", "001"],
            "FIRST": ["002", "002", "003", "004"],
            "SECOND": ["005", "005", "006", "007", "008", "009"],
            "THIRD": ["010", "011", "012", "013", "014", "015", "016"],
        }
        self.assertFalse(pool._payload_is_valid("MAX_3D_PRO", "THREE_DIGIT_DRAW", json.dumps(payload)))


    def test_distribution_keeps_only_two_quorum_sources_without_mutating_server_history(self):
        self.make_database()
        db = sqlite3.connect(self.database)
        try:
            row = db.execute(
                "SELECT draw_at_epoch_ms, draw_slot, payload_kind, payload_data "
                "FROM canonical_draws WHERE product_id='MEGA_6_45' AND draw_id='00161'"
            ).fetchone()
            draw_at_ms, slot, kind, payload_data = row
            raw_body = b"raw-provider-body-minhchinh-test"
            raw_sha = pool.sha256_bytes(raw_body)
            metadata = self.encode_evidence_metadata(
                "MINH_NGOC_NET_VN", "MEGA_6_45", "00161", draw_at_ms,
                slot, raw_sha, len(raw_body),
                pool._normalized_payload("MEGA_6_45", kind, payload_data),
            )
            record_id = pool.sha256_bytes(metadata)
            (self.evidence / f"{record_id}.evidence.gz").write_bytes(gzip.compress(metadata))
            db.execute(
                "INSERT INTO canonical_draw_evidence VALUES (?, ?, ?, ?, ?, ?)",
                ("MEGA_6_45", "00161", draw_at_ms, slot, "MINH_NGOC_NET_VN", record_id),
            )
            db.commit()
            server_count = db.execute(
                "SELECT COUNT(*) FROM canonical_draw_evidence"
            ).fetchone()[0]
        finally:
            db.close()

        pool.build_archive(self.database, self.evidence, self.archive)
        manifest = pool.validate_archive(self.archive)

        self.assertEqual(1_610, manifest["totalEvidenceReferences"])
        self.assertEqual(server_count, 1_611)
        db = sqlite3.connect(self.database)
        try:
            self.assertEqual(
                1_611,
                db.execute("SELECT COUNT(*) FROM canonical_draw_evidence").fetchone()[0],
            )
        finally:
            db.close()

    def test_keeps_unparsed_captures_in_separate_raw_lake_namespace(self):
        self.make_database()
        capture_id, body_sha = self.write_sample_unparsed_capture()
        db = sqlite3.connect(self.database)
        try:
            canonical_before = db.execute("SELECT COUNT(*) FROM canonical_draws").fetchone()[0]
        finally:
            db.close()

        pool.build_archive(self.database, self.evidence, self.archive, self.raw_captures)
        manifest = pool.validate_archive(self.archive)

        self.assertEqual(805, manifest["totalCanonicalRecords"])
        self.assertEqual(1, manifest["unparsedCaptureRecordCount"])
        self.assertEqual(1, manifest["unparsedRawBodyCount"])
        with zipfile.ZipFile(self.archive, "r") as archive:
            self.assertIn(
                f"{pool.RAW_CAPTURE_PREFIX}{capture_id}.capture",
                archive.namelist(),
            )
            self.assertIn(
                f"{pool.RAW_CAPTURE_PREFIX}{body_sha}.body.gz",
                archive.namelist(),
            )
            self.assertFalse(any(
                name.startswith(pool.DATABASE_PATH) and "unparsed" in name.lower()
                for name in archive.namelist()
            ))

        db = sqlite3.connect(self.database)
        try:
            canonical_after = db.execute("SELECT COUNT(*) FROM canonical_draws").fetchone()[0]
            self.assertEqual(canonical_before, canonical_after)
        finally:
            db.close()

    def test_rejects_tampered_unparsed_body_without_treating_it_as_canonical_evidence(self):
        self.make_database()
        self.write_sample_unparsed_capture()
        body = next(self.raw_captures.glob("*.body.gz"))
        body.write_bytes(gzip.compress(b"tampered UNPARSED bytes"))

        with self.assertRaisesRegex(pool.PoolValidationError, "UNPARSED capture body SHA-256 mismatch"):
            pool.build_archive(self.database, self.evidence, self.archive, self.raw_captures)
        self.assertFalse(self.archive.exists())


    def test_rejects_canonical_draw_with_only_one_independent_source_after_evidence_references_are_loaded(self):
        self.make_database()
        database = sqlite3.connect(self.database)
        try:
            database.execute("""
                DELETE FROM canonical_draw_evidence
                WHERE product_id='MEGA_6_45' AND draw_id='00161'
                  AND source_id='MINH_CHINH'
            """)
            database.commit()
        finally:
            database.close()

        with self.assertRaisesRegex(
            pool.PoolValidationError,
            "Canonical record does not have 2-of-4 evidence: MEGA_6_45::EVENING/00161"
        ):
            pool.build_archive(self.database, self.evidence, self.archive)
        self.assertFalse(self.archive.exists())



if __name__ == "__main__":
    unittest.main()
