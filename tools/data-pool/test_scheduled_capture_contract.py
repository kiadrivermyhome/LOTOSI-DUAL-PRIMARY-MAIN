from __future__ import annotations

import re
import textwrap
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ROOT / ".github" / "workflows" / "lotto-session-raw-capture.yml"


class ScheduledLottoCaptureContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = WORKFLOW.read_text(encoding="utf-8")

    def test_exact_six_vietnam_time_windows_are_configured_in_utc(self):
        cron_entries = re.findall(r"^\s*- cron: '([^']+)'$", self.source, re.MULTILINE)
        self.assertEqual(
            [
                "10 6 * * *",
                "20 6 * * *",
                "30 6 * * *",
                "10 14 * * *",
                "20 14 * * *",
                "30 14 * * *",
            ],
            cron_entries,
        )
        self.assertIn('"Asia/Ho_Chi_Minh"', self.source)

    def test_embedded_capture_python_compiles(self):
        lines = self.source.splitlines()
        start = next(
            index for index, line in enumerate(lines)
            if line.strip() == "python3 <<'PY'"
        ) + 1
        end = next(
            index for index in range(start, len(lines))
            if lines[index].strip() == "PY"
        )
        script = textwrap.dedent("\n".join(lines[start:end]))
        compile(script, str(WORKFLOW), "exec")

    def test_capture_is_raw_only_and_uses_only_approved_provider_hosts(self):
        for host in (
            "xskt.com.vn",
            "minhchinh.com",
            "xosominhngoc.net.vn",
        ):
            self.assertIn(host, self.source)
        self.assertIn('"NOT_APPLIED_RAW_CAPTURE_ONLY"', self.source)
        self.assertIn("No parsing, 2-of-3 result", self.source)
        self.assertIn("Canonical History write", self.source)
        self.assertIn("LOTTO_5_35", self.source)
        self.assertEqual(2, self.source.count('"requestedSlot": slot'))
        self.assertIn('"slotEvidencePolicy": "REQUESTED_SLOT_IS_NOT_RESULT_EVIDENCE"', self.source)
        self.assertNotIn('"drawSlot": slot', self.source)
        self.assertIn("requestedSlot is request context only", self.source)

    def test_raw_archive_uses_maximum_deflate_without_double_artifact_compression(self):
        self.assertIn("compresslevel=9", self.source)
        self.assertIn("compression-level: 0", self.source)


if __name__ == "__main__":
    unittest.main()
