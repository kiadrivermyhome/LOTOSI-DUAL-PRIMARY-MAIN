"""Negative mutation tests for the offline DOM contract harness.

Usage:
  python tools/source-audit/test_dom_contract.py <capture-zip>
These tests mutate temporary copies only; the original capture is read-only.
"""
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

from run_dom_contract import run

class DomContractMutationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if len(sys.argv) < 2:
            raise RuntimeError("Pass the approved-provider capture ZIP path")
        cls.capture = Path(sys.argv[1])
        sys.argv = [sys.argv[0]]

    def assert_mutation_rejected(self, member, mutate):
        with zipfile.ZipFile(self.capture, "r") as source:
            files = {name: source.read(name) for name in source.namelist()}
        files[member] = mutate(files[member])
        with tempfile.NamedTemporaryFile(suffix=".zip") as temp:
            with zipfile.ZipFile(temp.name, "w", zipfile.ZIP_DEFLATED) as target:
                for name, body in files.items():
                    target.writestr(name, body)
            with self.assertRaises(AssertionError):
                run(temp.name)

    def test_rejects_missing_minhn_ngoc_draw_id(self):
        self.assert_mutation_rejected(
            "minhngoc_mega.response",
            lambda b: b.replace(b"#01596", b"#XXXXX", 1),
        )

    def test_rejects_wrong_product_root(self):
        self.assert_mutation_rejected(
            "minhngoc_power.response",
            lambda b: b.replace(b"vkt-power", b"vkt-mega", 1),
        )

    def test_rejects_missing_leading_zero_3d_token(self):
        self.assert_mutation_rejected(
            "minhngoc_max3d.response",
            lambda b: b.replace(b"082", b"XXX", 1),
        )

    def test_rejects_tampered_raw_body_hash(self):
        def mutate(body):
            data = json.loads(body)
            for item in data["items"]:
                if item.get("bodyFile") == "minhngoc_mega.response":
                    item["sha256"] = "0" * 64
            return json.dumps(data).encode("utf-8")
        self.assert_mutation_rejected("manifest.json", mutate)

    def test_rejects_missing_xskt_lotto_slot(self):
        self.assert_mutation_rejected(
            "xskt_aggregate.response",
            lambda b: b.replace(b"(13h)", b"(xxh)", 1),
        )

    def test_rejects_missing_minhn_chinh_lotto_table(self):
        self.assert_mutation_rejected(
            "minhchinh_daily.response",
            lambda b: b.replace(b"table-lotto", b"table-removed", 1),
        )

if __name__ == "__main__":
    unittest.main(verbosity=2)
