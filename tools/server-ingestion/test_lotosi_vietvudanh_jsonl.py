import json
import unittest

from lotosi_vietvudanh_jsonl import parse_jsonl, VietVuDanhParseError


class VietVuDanhJsonlTest(unittest.TestCase):
    def line(self, draw_id, result):
        return (json.dumps({
            "id": draw_id,
            "date": "2026-12-15",
            "result": result,
            "process_time": "2026-12-15T21:00:00Z",
        }) + "\n").encode()

    def test_power_655_requires_six_main_and_one_special(self):
        parsed = parse_jsonl(self.line(123, [1, 2, 3, 4, 5, 6, 55]), "POWER_6_55")
        self.assertEqual(parsed[0].payload["mainNumbers"], ["01", "02", "03", "04", "05", "06"])
        self.assertEqual(parsed[0].payload["specialNumber"], "55")
        self.assertEqual(parsed[0].normalized_result, "01,02,03,04,05,06|S:55")

    def test_power_655_accepts_six_main_numbers_without_special(self):
        parsed = parse_jsonl(self.line(123, [1, 2, 3, 4, 5, 6]), "POWER_6_55")
        self.assertEqual(parsed[0].payload["mainNumbers"], ["01", "02", "03", "04", "05", "06"])
        self.assertIsNone(parsed[0].payload["specialNumber"])
        self.assertEqual(parsed[0].normalized_result, "01,02,03,04,05,06")

    def test_power_655_rejects_out_of_range_special(self):
        with self.assertRaises(VietVuDanhParseError):
            parse_jsonl(self.line(123, [1, 2, 3, 4, 5, 6, 56]), "POWER_6_55")

    def test_mega_645_has_six_main_and_no_special(self):
        parsed = parse_jsonl(self.line(456, [1, 2, 3, 4, 5, 45]), "MEGA_6_45")
        self.assertEqual(len(parsed[0].payload["mainNumbers"]), 6)
        self.assertIsNone(parsed[0].payload["specialNumber"])

    def test_lotto_535_requires_five_main_and_special_and_no_slot_guess(self):
        parsed = parse_jsonl(self.line(789, [1, 2, 3, 4, 5, 12]), "LOTTO_5_35")
        self.assertEqual(len(parsed[0].payload["mainNumbers"]), 5)
        self.assertEqual(parsed[0].payload["specialNumber"], "12")
        self.assertIsNone(parsed[0].draw_slot)


if __name__ == "__main__":
    unittest.main()
