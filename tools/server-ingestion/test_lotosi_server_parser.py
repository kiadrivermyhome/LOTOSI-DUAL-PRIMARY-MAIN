from __future__ import annotations

import csv
import gzip
import hashlib
import importlib.util
import json
import os
import sys
import tempfile
import unittest
import zipfile
from datetime import datetime, timezone
from pathlib import Path

import lotosi_server_parser as parser
import lotosi_raw_lake as raw_lake


TOOLS_DIR = Path(__file__).resolve().parents[1]
DATA_POOL_BUILDER_PATH = TOOLS_DIR / "data-pool" / "build_data_pool.py"
if DATA_POOL_BUILDER_PATH.is_file():
    spec = importlib.util.spec_from_file_location("lotosi_data_pool_builder", DATA_POOL_BUILDER_PATH)
    data_pool_builder = importlib.util.module_from_spec(spec)
    assert spec and spec.loader
    sys.modules[spec.name] = data_pool_builder
    spec.loader.exec_module(data_pool_builder)
else:
    data_pool_builder = None


def capture(source: str, product: str, *, draw_id="01069", draw_date="2026-12-15", slot="DAY_13", result=None):
    if result is None:
        result = {
            "mainNumbers": ["1", "5", "10", "14", "35"],
            "specialNumber": "9",
        }
    body = f"<html><body>{source}-{product}-{draw_id}</body></html>".encode()
    url = {
        "XSKT_COM_VN": "https://xskt.com.vn/xslotto-13h/ngay-15-12-2026",
        "MINH_CHINH": "https://www.minhchinh.com/xo-so-dien-toan/15-12-2026.html",
        "MINH_NGOC_NET_VN": "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-15-12-2026",
    }[source]
    retrieved = datetime(2026, 12, 15, 15, 0, tzinfo=timezone.utc).isoformat().replace("+00:00", "Z")
    item = {
        "captureId": f"TEST:{source}:{product}:{parser.sha256(body)}",
        "source": source,
        "product": product,
        "requestedUrl": url,
        "finalUrl": url,
        "httpStatus": 200,
        "retrievedAtUtc": retrieved,
        "responseHeaders": {"content-type": "text/html; charset=utf-8"},
        "bodyBytes": len(body),
        "sha256": parser.sha256(body),
    }
    candidate = {
        "product_id": product,
        "draw_id": draw_id,
        "draw_date": draw_date,
        "draw_slot": slot,
        "result": result,
    }
    return item, candidate, body


class ServerParserSchemaTests(unittest.TestCase):
    def test_draw_id_normalization_uses_natural_numeric_identity(self):
        self.assertEqual("01069", parser.normalize_draw_id("1069"))
        self.assertEqual("00001", parser.normalize_draw_id("1"))
        for value in ("0", "-1", "1.0", "abc", "１２３"):
            with self.subTest(value=value), self.assertRaises(parser.ParseError):
                parser.normalize_draw_id(value)

    def test_lotto_sessions_remain_distinct_and_time_anchored_in_vietnam(self):
        self.assertEqual("DAY_13", parser.lotto_slot("Kỳ #1069 ngày 15/12/2026 - Lúc 13:00"))
        self.assertEqual("NIGHT_21", parser.lotto_slot("Kỳ #1070 ngày 15/12/2026 - Lúc 21:00"))
        day = parser.slot_anchor_utc("2026-12-15", "DAY_13")
        night = parser.slot_anchor_utc("2026-12-15", "NIGHT_21")
        self.assertEqual("2026-12-15T06:00:00+00:00", day.isoformat())
        self.assertEqual("2026-12-15T14:00:00+00:00", night.isoformat())
        self.assertNotEqual(day, night)

    def test_number_product_schema_matches_kotlin_contract(self):
        mega = parser.number_result("MEGA_6_45", ["01", "05", "10", "14", "35", "45"], None)
        self.assertEqual({"mainNumbers": ["1", "5", "10", "14", "35", "45"], "specialNumber": None}, mega)
        power = parser.number_result("POWER_6_55", ["02", "08", "09", "11", "28", "37"], "55")
        self.assertEqual("55", power["specialNumber"])
        with self.assertRaises(parser.ParseError):
            parser.number_result("POWER_6_55", ["02", "08", "09", "11", "28", "37"], "37")
        lotto = parser.number_result("LOTTO_5_35", ["05", "07", "26", "28", "35"], "05")
        self.assertEqual("5", lotto["specialNumber"])  # Lotto bonus may overlap a main number.
        with self.assertRaises(parser.ParseError):
            parser.number_result("MEGA_6_45", ["01", "01", "10", "14", "35", "45"], None)
        with self.assertRaises(parser.ParseError):
            parser.number_result("LOTTO_5_35", ["05", "07", "26", "28", "36"], "02")

    def test_three_digit_payload_keeps_leading_zeroes_and_allows_repeated_lots(self):
        groups = {
            "SPECIAL": ["001", "001"],
            "FIRST": ["002", "003", "004", "005"],
            "SECOND": ["006", "007", "008", "009", "010", "011"],
            "THIRD": ["012", "013", "014", "015", "016", "017", "018", "019"],
        }
        result = parser.three_digit_result("MAX_3D", groups)
        self.assertEqual(["001", "001"], result["prizeGroups"]["SPECIAL"])
        self.assertEqual("001", result["prizeGroups"]["SPECIAL"][0])
        bad = dict(groups)
        bad["THIRD"] = bad["THIRD"][:-1]
        with self.assertRaises(parser.ParseError):
            parser.three_digit_result("MAX_3D", bad)

    def test_exact_identity_and_payload_are_both_required_for_quorum(self):
        rows = []
        for source in sorted(parser.ACTIVE_SOURCES):
            item, candidate, body = capture(source, "LOTTO_5_35")
            rows.append(parser.build_observation(item, candidate, body))
        audits = parser.verify_reconciliation(rows)
        self.assertEqual(1, len(audits))
        audit = audits[0]
        self.assertEqual("TRUE", audit.status)
        self.assertEqual({"XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN"}, set(audit.agreeing_sources))
        self.assertEqual("01069", audit.draw_id)
        self.assertEqual("DAY_13", audit.draw_slot)

    def test_one_pair_with_one_dissenting_source_is_true_and_dissent_is_retained(self):
        rows = []
        for source, special in (("XSKT_COM_VN", "9"), ("MINH_CHINH", "9"), ("MINH_NGOC_NET_VN", "8")):
            result = {"mainNumbers": ["1", "5", "10", "14", "35"], "specialNumber": special}
            item, candidate, body = capture(source, "LOTTO_5_35", result=result)
            rows.append(parser.build_observation(item, candidate, body))
        audit = parser.verify_reconciliation(rows)[0]
        self.assertEqual("TRUE", audit.status)
        self.assertEqual(("MINH_CHINH", "XSKT_COM_VN"), audit.agreeing_sources)
        self.assertEqual(("MINH_NGOC_NET_VN",), audit.dissenting_sources)

    def test_two_different_results_without_matching_pair_are_conflict(self):
        rows = []
        for source, special in (("XSKT_COM_VN", "9"), ("MINH_CHINH", "8"), ("MINH_NGOC_NET_VN", "7")):
            result = {"mainNumbers": ["1", "5", "10", "14", "35"], "specialNumber": special}
            item, candidate, body = capture(source, "LOTTO_5_35", result=result)
            rows.append(parser.build_observation(item, candidate, body))
        audit = parser.verify_reconciliation(rows)[0]
        self.assertEqual("CONFLICT", audit.status)
        self.assertIsNone(audit.result)

    def test_conflicting_duplicates_from_one_source_make_that_source_unusable(self):
        rows = []
        for special in ("9", "8"):
            item, candidate, body = capture("XSKT_COM_VN", "LOTTO_5_35", result={
                "mainNumbers": ["1", "5", "10", "14", "35"], "specialNumber": special,
            })
            rows.append(parser.build_observation(item, candidate, body))
        item, candidate, body = capture("MINH_CHINH", "LOTTO_5_35")
        rows.append(parser.build_observation(item, candidate, body))
        audit = parser.verify_reconciliation(rows)[0]
        self.assertEqual("PENDING", audit.status)
        self.assertEqual(("XSKT_COM_VN",), audit.unusable_sources)

    def test_wrong_identity_cannot_vote(self):
        rows = []
        item, candidate, body = capture("XSKT_COM_VN", "LOTTO_5_35")
        rows.append(parser.build_observation(item, candidate, body))
        item, candidate, body = capture("MINH_CHINH", "LOTTO_5_35", draw_id="01070", slot="NIGHT_21")
        rows.append(parser.build_observation(item, candidate, body))
        audits = parser.verify_reconciliation(rows)
        self.assertEqual(2, len(audits))
        self.assertTrue(all(a.status == "PENDING" for a in audits))
