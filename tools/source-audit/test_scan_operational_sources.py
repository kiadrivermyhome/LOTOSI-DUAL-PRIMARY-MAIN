#!/usr/bin/env python3
"""Regression tests for binary and nested-archive source scanning."""
import base64
import gzip
import io
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

SCRIPT = Path(__file__).with_name("scan_operational_sources.py")
MARKER = base64.b64decode("bGVnYWN5LXZpZXRsb3R0LXNvdXJjZQ==", validate=True)
ADMISSION_PATHS = (
    "app/src/main/java/com/lotosi/app/data/ManualRefreshCoordinator.kt",
    "app/src/main/java/com/lotosi/app/data/ImmutableEvidenceRepository.kt",
    "app/src/main/java/com/lotosi/app/domain/DrawVerification.kt",
    "app/src/main/java/com/lotosi/app/domain/TrainingAdmissionPolicy.kt",
)


def make_zip(entries):
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, data in entries.items():
            archive.writestr(name, data)
    return output.getvalue()


class ScanOperationalSourcesTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        for relative in ADMISSION_PATHS:
            path = self.root / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text("package test\n", encoding="utf-8")
        (self.root / "app/src/test/resources").mkdir(parents=True, exist_ok=True)

    def tearDown(self):
        self.temp.cleanup()

    def scan(self, extra=None):
        command = [sys.executable, str(SCRIPT), "--repo-root", str(self.root)]
        if extra:
            command.extend(["--extra-path", str(extra)])
        return subprocess.run(command, capture_output=True, text=True, check=False)

    def test_detects_marker_in_plain_text(self):
        path = self.root / "app/src/test/resources/prohibited.fixture"
        path.write_bytes(b"prefix" + MARKER + b"suffix")
        result = self.scan()
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("prohibited.fixture", result.stdout)

    def test_detects_marker_inside_compressed_fixture_archive(self):
        path = self.root / "app/src/test/resources/fixtures.bin"
        path.write_bytes(make_zip({"dom/index.html": b"html" + MARKER + b"content"}))
        result = self.scan(path)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("fixtures.bin!dom/index.html", result.stdout)

    def test_detects_marker_inside_nested_archive(self):
        inner = make_zip({"payload.json": b"{}" + MARKER})
        outer = make_zip({"nested/inner.zip": inner})
        path = self.root / "app/src/test/resources/nested.bin"
        path.write_bytes(outer)
        result = self.scan()
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("nested.bin!nested/inner.zip!payload.json", result.stdout)

    def test_detects_marker_inside_gzip_fixture(self):
        path = self.root / "app/src/test/resources/fixture.gz"
        path.write_bytes(gzip.compress(b"fixture" + MARKER))
        result = self.scan()
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("fixture.gz!<gzip>", result.stdout)

    def test_clean_archive_passes_and_reports_member_count(self):
        path = self.root / "app/src/test/resources/clean.bin"
        path.write_bytes(make_zip({"index.html": b"approved provider DOM", "manifest.tsv": b"sha256\turl\n"}))
        result = self.scan(path)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("2 archive members inspected", result.stdout)

    def test_allows_vietlott_product_label_with_approved_provider_provenance(self):
        path = self.root / "data/vietlott-product-metadata.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(
            '{"operator":"Vietlott","product":"MEGA_6_45",'
            '"provider":"XSKT_COM_VN","providerHost":"xskt.com.vn"}\\n',
            encoding="utf-8",
        )
        result = self.scan()
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_corrupt_zip_signature_fails_closed(self):
        path = self.root / "app/src/test/resources/corrupt.bin"
        path.write_bytes(b"PK\x03\x04not-a-real-zip")
        result = self.scan()
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("Unreadable ZIP archive", result.stderr)


class LottoSessionCaptureWorkflowContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        repository_root = SCRIPT.parents[2]
        cls.workflow = (
            repository_root / ".github/workflows/lotto-session-raw-capture.yml"
        ).read_text(encoding="utf-8")

    def test_requested_slot_is_not_misrepresented_as_observed_draw_slot(self):
        self.assertEqual(2, self.workflow.count('"requestedSlot": slot'))
        self.assertIn(
            '"slotEvidencePolicy": "REQUESTED_SLOT_IS_NOT_RESULT_EVIDENCE"',
            self.workflow,
        )
        self.assertNotIn('"drawSlot": slot', self.workflow)
        self.assertNotIn('"sessionHourVietnam": session_hour', self.workflow)
        self.assertIn("requestedSlot is request context only", self.workflow)
        self.assertIn(
            "natural Draw ID, date, slot and result must be parsed from each provider",
            self.workflow,
        )

    def test_capture_workflow_keeps_the_three_approved_provider_domains(self):
        for host in (
            "xskt.com.vn",
            "minhchinh.com",
            "xosominhngoc.net.vn",
        ):
            with self.subTest(host=host):
                self.assertIn(host, self.workflow)
        self.assertNotIn("vietlott.vn", self.workflow.lower())


if __name__ == "__main__":
    unittest.main(verbosity=2)
