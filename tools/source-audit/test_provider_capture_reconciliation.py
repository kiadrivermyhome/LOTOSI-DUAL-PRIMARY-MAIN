"""Mutation tests for the offline approved-provider raw-capture audit."""
import hashlib
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

from provider_capture_reconciliation import CaptureAuditError, analyze_archive

CAPTURE = Path(sys.argv.pop(1)) if len(sys.argv) > 1 else None


class ProviderCaptureReconciliationTests(unittest.TestCase):
    def setUp(self):
        if CAPTURE is None:
            self.skipTest("Pass the approved-provider raw capture ZIP as the first argument.")

    def mutate_archive(self, mutations, update_hashes=True):
        with zipfile.ZipFile(CAPTURE, "r") as source:
            files = {name: source.read(name) for name in source.namelist()}
        for filename, mutate in mutations.items():
            files[filename] = mutate(files[filename])
        if update_hashes:
            manifest = json.loads(files["manifest.json"])
            for item in manifest["items"]:
                filename = item.get("bodyFile")
                if filename in mutations:
                    body = files[filename]
                    item["bodyBytes"] = len(body)
                    item["sha256"] = hashlib.sha256(body).hexdigest()
            files["manifest.json"] = (
                json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
            ).encode()
        temp = tempfile.NamedTemporaryFile(suffix=".zip", delete=False)
        temp.close()
        with zipfile.ZipFile(temp.name, "w", zipfile.ZIP_DEFLATED) as target:
            for filename, body in files.items():
                target.writestr(filename, body)
        self.addCleanup(Path(temp.name).unlink, missing_ok=True)
        return Path(temp.name)

    @staticmethod
    def find_draw(audits, product, draw_id, slot):
        return next(
            a for a in audits
            if a.product_id == product and a.draw_id == draw_id and a.draw_slot == slot
        )

    def test_reference_capture_reaches_five_true_and_one_candidate(self):
        records, audits = analyze_archive(CAPTURE)
        self.assertEqual(15, len(records))
        self.assertEqual(6, len(audits))
        self.assertEqual(5, sum(a.status == "TRUE" for a in audits))
        self.assertEqual(1, sum(a.status == "CANDIDATE" for a in audits))
        max3d = self.find_draw(audits, "MAX_3D", "01166", "EVENING")
        self.assertEqual("CANDIDATE", max3d.status)
        self.assertEqual(
            {"MINH_CHINH", "MINH_NGOC_NET_VN", "XSKT_COM_VN"},
            {record.source for record in records},
        )

    def test_max3d_leading_zero_is_preserved_as_string(self):
        records, _ = analyze_archive(CAPTURE)
        max3d = next(
            r for r in records
            if r.source == "MINH_NGOC_NET_VN" and r.product_id == "MAX_3D"
        )
        self.assertIn("082", max3d.result["groups"]["THIRD"])
        self.assertTrue(
            all(isinstance(value, str) for group in max3d.result["groups"].values() for value in group)
        )

    def test_derived_max3d_plus_rows_are_not_mixed_into_max3d_draw_result(self):
        records, audits = analyze_archive(CAPTURE)
        xskt = next(
            r for r in records
            if r.source == "XSKT_COM_VN" and r.product_id == "MAX_3D"
        )
        self.assertEqual(["871", "254"], xskt.result["groups"]["SPECIAL"])
        self.assertEqual(8, len(xskt.result["groups"]["THIRD"]))
        self.assertEqual(
            "CANDIDATE", self.find_draw(audits, "MAX_3D", "01166", "EVENING").status
        )

    def test_single_dissenting_source_keeps_true_two_of_three_quorum(self):
        archive = self.mutate_archive({
            "xskt_aggregate.response": lambda body: body.replace(
                b"02 08 09 11 28 37", b"02 08 09 11 28 38", 1
            ),
        })
        _, audits = analyze_archive(archive)
        power = self.find_draw(audits, "POWER_6_55", "01432", "EVENING")
        self.assertEqual("TRUE", power.status)
        self.assertEqual(("MINH_CHINH", "MINH_NGOC_NET_VN"), power.agreeing_sources)
        self.assertEqual(("XSKT_COM_VN",), power.dissenting_sources)

    def test_no_matching_pair_is_conflict_not_true(self):
        archive = self.mutate_archive({
            "xskt_aggregate.response": lambda body: body.replace(
                b"02 08 09 11 28 37", b"02 08 09 11 28 38", 1
            ),
            "minhngoc_power.response": lambda body: body.replace(
                b'data="37">37</span>', b'data="39">39</span>', 1
            ),
        })
        _, audits = analyze_archive(archive)
        power = self.find_draw(audits, "POWER_6_55", "01432", "EVENING")
        self.assertEqual("CONFLICT", power.status)
        self.assertEqual((), power.agreeing_sources)

    def test_wrong_lotto_slot_cannot_join_the_correct_draw_quorum(self):
        archive = self.mutate_archive({
            "minhngoc_lotto535.response": lambda body: body.replace(
                "kỳ 21:00".encode(), "kỳ 13:00".encode(), 1
            ),
        })
        _, audits = analyze_archive(archive)
        correct_slot = self.find_draw(audits, "LOTTO_5_35", "01046", "NIGHT_21")
        wrong_slot = self.find_draw(audits, "LOTTO_5_35", "01046", "DAY_13")
        self.assertEqual("TRUE", correct_slot.status)
        self.assertEqual(("MINH_CHINH", "XSKT_COM_VN"), correct_slot.agreeing_sources)
        self.assertEqual("PENDING", wrong_slot.status)
        self.assertEqual(("MINH_NGOC_NET_VN",), wrong_slot.observed_sources)

    def test_tampered_raw_body_without_manifest_update_is_rejected(self):
        archive = self.mutate_archive({
            "xskt_aggregate.response": lambda body: body.replace(
                b"02 08 09 11 28 37", b"02 08 09 11 28 38", 1
            ),
        }, update_hashes=False)
        with self.assertRaises(CaptureAuditError):
            analyze_archive(archive)


if __name__ == "__main__":
    unittest.main(verbosity=2)
