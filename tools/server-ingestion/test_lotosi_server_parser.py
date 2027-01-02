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
from unittest import mock
import zipfile
from datetime import datetime, timezone, timedelta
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
        "VIETVUDANH_GITHUB": "https://raw.githubusercontent.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/main/data/vietvudanh.jsonl",
    }[source]
    retrieved = (parser.slot_anchor_utc(draw_date, slot) + timedelta(minutes=30)).isoformat().replace("+00:00", "Z")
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


def vietvudanh_dataset_capture(product: str, rows: list[dict]):
    files = {
        "MEGA_6_45": "power645.jsonl",
        "POWER_6_55": "power655.jsonl",
        "LOTTO_5_35": "power535.jsonl",
        "MAX_3D": "3d.jsonl",
        "MAX_3D_PRO": "3d_pro.jsonl",
    }
    url = (
        "https://raw.githubusercontent.com/vietvudanh/vietlott-data/main/data/"
        + files[product]
    )
    body = ("\n".join(json.dumps(row, ensure_ascii=False) for row in rows) + "\n").encode("utf-8")
    sha = parser.sha256(body)
    path = f"raw/VIETVUDANH_GITHUB/{product}/{sha}.body"
    retrieved = datetime(2026, 12, 15, 15, 0, tzinfo=timezone.utc).isoformat().replace("+00:00", "Z")
    item = {
        "captureId": f"VIETVUDANH_GITHUB:{product}:VIETVUDANH_JSONL_DATASET:{sha}",
        "source": "VIETVUDANH_GITHUB",
        "product": product,
        "role": "VIETVUDANH_JSONL_DATASET",
        "classification": "UNPARSED_VIETVUDANH_JSONL_DATASET",
        "parserStatus": "NOT_APPLIED",
        "quorumStatus": "NOT_EVALUATED",
        "canonicalAdmission": False,
        "requestedUrl": url,
        "finalUrl": url,
        "httpStatus": 200,
        "retrievedAtUtc": retrieved,
        "responseHeaders": {"content-type": "text/plain; charset=utf-8"},
        "bodyBytes": len(body),
        "sha256": sha,
        "bodyPath": path,
    }
    return item, body, path


def add_html_result_capture(manifest, bodies, source, product, *, draw_id, draw_date, slot, result):
    item, candidate, body = capture(
        source, product, draw_id=draw_id, draw_date=draw_date,
        slot=slot, result=result,
    )
    item.update({
        "role": "RESULT_SEARCH_PAGE",
        "classification": "UNPARSED_RESULT_SEARCH_PAGE",
        "parserStatus": "NOT_APPLIED",
        "quorumStatus": "NOT_EVALUATED",
        "canonicalAdmission": False,
    })
    body_path = f"raw/{source}/{product}/{parser.sha256(body)}.body"
    item.update({
        "bodyBytes": len(body),
        "sha256": parser.sha256(body),
        "bodyPath": body_path,
    })
    manifest["captures"].append(item)
    bodies[body_path] = body
    return candidate


class ServerParserSchemaTests(unittest.TestCase):
    def test_vietnamese_and_english_http_200_challenge_markers_are_not_result_pages(self):
        for body in (
            "Đang kiểm tra truy cập. Phát hiện nhiều truy cập cùng lúc.".encode("utf-8"),
            b"<html><title>Security verification</title>Checking your browser</html>",
            b"Access denied. Verify you are human.",
        ):
            with self.subTest(body=body):
                self.assertTrue(parser.is_access_challenge(body))
        self.assertFalse(parser.is_access_challenge(
            "<html><title>Kết quả Lotto 5/35</title>Kết quả QSMT kỳ #01069</html>".encode("utf-8")
        ))

    def test_explicit_no_result_pages_are_not_counted_as_invalid_html(self):
        cases = (
            (
                "XSKT_COM_VN",
                "MEGA_6_45",
                "https://xskt.com.vn/xsmega645/ngay-16-12-2026",
                '<html><body><div id="center-content">'
                '<div class="box-kq-toanquoc"><h1>XỔ SỐ MEGA 6/45</h1></div>'
                '<div class="box-ketqua">Không có kết quả nào được tìm thấy!</div>'
                '</div></body></html>',
            ),
            (
                "MINH_NGOC_NET_VN",
                "LOTTO_5_35",
                "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-16-12-2026",
                "<html><body>Không tìm thấy kết quả: Ngày bạn chọn không hợp lệ hoặc chưa mở thưởng!</body></html>",
            ),
        )
        for source, product, url, html in cases:
            body = html.encode("utf-8")
            with self.subTest(source=source, product=product):
                manifest = raw_lake.empty_manifest()
                body_path = "raw/" + source + "/" + product + "/" + parser.sha256(body) + ".body"
                manifest["captures"].append({
                    "captureId": "NO-RESULT-" + parser.sha256(body),
                    "source": source,
                    "product": product,
                    "role": "RESULT_SEARCH_PAGE",
                    "classification": "UNPARSED_RESULT_SEARCH_PAGE",
                    "parserStatus": "NOT_APPLIED",
                    "quorumStatus": "NOT_EVALUATED",
                    "canonicalAdmission": False,
                    "requestedUrl": url,
                    "finalUrl": url,
                    "httpStatus": 200,
                    "retrievedAtUtc": "2026-12-16T03:00:00Z",
                    "responseHeaders": {"content-type": "text/html; charset=utf-8"},
                    "bodyBytes": len(body),
                    "sha256": parser.sha256(body),
                    "bodyPath": body_path,
                })
                with tempfile.TemporaryDirectory(prefix="lotosi-no-result-") as temp:
                    archive, _, _ = raw_lake.write_bundle(
                        manifest,
                        {body_path: body},
                        Path(temp),
                        {"workflow": "explicit-no-result-test", "canonicalRowsCreated": 0},
                    )
                    records, invalid, summary = parser.parse_raw_archive(archive)
                self.assertEqual([], records)
                self.assertEqual([], invalid)
                self.assertEqual(1, summary["htmlPagesParsed"])

    def test_unknown_html_without_result_or_no_result_marker_remains_invalid(self):
        body = b"<html><body><div>Unknown provider shell</div></body></html>"
        manifest = raw_lake.empty_manifest()
        body_path = "raw/MINH_NGOC_NET_VN/LOTTO_5_35/" + parser.sha256(body) + ".body"
        url = "https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-16-12-2026"
        manifest["captures"].append({
            "captureId": "UNKNOWN-" + parser.sha256(body),
            "source": "MINH_NGOC_NET_VN",
            "product": "LOTTO_5_35",
            "role": "RESULT_SEARCH_PAGE",
            "classification": "UNPARSED_RESULT_SEARCH_PAGE",
            "httpStatus": 200,
            "retrievedAtUtc": "2026-12-16T03:00:00Z",
            "responseHeaders": {"content-type": "text/html; charset=utf-8"},
            "bodyBytes": len(body),
            "sha256": parser.sha256(body),
            "bodyPath": body_path,
        })
        with tempfile.TemporaryDirectory(prefix="lotosi-unknown-html-") as temp:
            archive, _, _ = raw_lake.write_bundle(
                manifest, {body_path: body}, Path(temp),
                {"workflow": "unknown-html-test", "canonicalRowsCreated": 0},
            )
            with mock.patch.object(parser, "parse_capture", return_value=[]):
                _, invalid, _ = parser.parse_raw_archive(archive)
        self.assertEqual(1, len(invalid))
        self.assertIn("no explicit no-result marker", invalid[0]["reason"])

    def test_minh_ngoc_visible_history_cards_are_parsed_without_opening_links(self):
        def numeric_card(product, draw_id, day, main, special=None, hour=None):
            title = {
                "MEGA_6_45": "Mega 6/45",
                "POWER_6_55": "Power 6/55",
                "LOTTO_5_35": "Lotto 5/35",
            }[product]
            time_label = f"<small>({hour})</small>" if hour else ""
            numbers = "".join(
                '<span class="kq">' + value + "</span>" for value in main
            )
            if special is not None:
                numbers += '<span class="kq db">' + special + "</span>"
            return (
                '<a class="vlitem" href="https://example.invalid/not-to-be-opened" '
                'title="Kết quả ' + title + ' kỳ #' + draw_id + ' ngày ' + day + '">'
                '<span class="vlky"><b>#' + draw_id + '</b>'
                '<time datetime="' + day + '">T.Ba ' + day + time_label + '</time></span>'
                '<span class="vlso">' + numbers + '</span></a>'
            )

        def three_digit_card(product, draw_id, day):
            title = "Max3D PRO" if product == "MAX_3D_PRO" else "Max3D"
            groups = (
                ("gdb", ("001", "002")),
                ("gnhat", ("003", "004", "005", "006")),
                ("gnhi", ("007", "008", "009", "010", "011", "012")),
                ("gba", ("013", "014", "015", "016", "017", "018", "019", "020")),
            )
            body = ""
            for group, numbers in groups:
                body += '<span class="vlg ' + group + '"><span class="vlbs">'
                body += "".join('<span class="kq">' + value + '</span>' for value in numbers)
                body += '</span></span>'
            return (
                '<a class="vlitem" href="https://example.invalid/not-to-be-opened" '
                'title="Kết quả ' + title + ' kỳ #' + draw_id + ' ngày ' + day + '">'
                '<span class="vlky"><b>#' + draw_id + '</b>'
                '<time datetime="' + day + '">T.Ba ' + day + '</time></span>'
                '<span class="vlso">' + body + '</span></a>'
            )

        cases = (
            (
                "MEGA_6_45",
                numeric_card("MEGA_6_45", "01600", "2026-12-11",
                             ("03", "08", "09", "13", "15", "38")),
            ),
            (
                "POWER_6_55",
                numeric_card("POWER_6_55", "01436", "2026-12-12",
                             ("03", "17", "39", "41", "42", "43"), "49"),
            ),
            (
                "LOTTO_5_35",
                numeric_card("LOTTO_5_35", "01069", "2026-12-15",
                             ("01", "05", "10", "14", "35"), "09", "13h"),
            ),
            ("MAX_3D", three_digit_card("MAX_3D", "01170", "2026-12-11")),
            ("MAX_3D_PRO", three_digit_card("MAX_3D_PRO", "00817", "2026-12-12")),
        )
        for product, card in cases:
            with self.subTest(product=product):
                rejected = []
                records = parser.parse_minh_ngoc_page(
                    ('<html><body><ul class="visible-history">' + card + '</ul></body></html>').encode("utf-8"),
                    product,
                    rejected,
                )
                self.assertEqual(1, len(records))
                self.assertEqual(product, records[0]["product_id"])
                self.assertEqual({
                    "MEGA_6_45": "01600",
                    "POWER_6_55": "01436",
                    "LOTTO_5_35": "01069",
                    "MAX_3D": "01170",
                    "MAX_3D_PRO": "00817",
                }[product], records[0]["draw_id"])
                self.assertEqual(
                    "DAY_13" if product == "LOTTO_5_35" else "EVENING",
                    records[0]["draw_slot"],
                )
                self.assertEqual([], rejected)

    def test_minh_ngoc_current_card_and_visible_history_duplicate_are_deduplicated(self):
        current_article = (
            '<article class="vk-niemyet vkt-lotto">'
            '<header><h2>Xổ số Lotto 5/35</h2>'
            '<p>Mở thưởng 21 giờ, thứ ba ngày 15/12/2026</p>'
            '<span>Kỳ vé #01070</span></header>'
            '<div class="vk-so"><p>Bộ số trúng thưởng, số cuối là số đặc biệt</p>'
            '<ul><li>05</li><li>07</li><li>26</li><li>28</li><li>35</li><li class="db">02</li></ul>'
            '</div></article>'
        )
        history_duplicate = (
            '<a class="vlitem" href="https://example.invalid/ignored" '
            'title="Kết quả Lotto 5/35 kỳ #01070 ngày 15/12/2026">'
            '<span class="vlky"><b>#01070</b><time datetime="2026-12-15">T.Ba 15/12/2026 (21h)</time></span>'
            '<span class="vlso"><span class="kq">05</span><span class="kq">07</span>'
            '<span class="kq">26</span><span class="kq">28</span><span class="kq">35</span>'
            '<span class="kq db">02</span></span></a>'
        )
        rejected = []
        records = parser.parse_minh_ngoc_page(
            ("<html><body>" + current_article + history_duplicate + "</body></html>").encode("utf-8"),
            "LOTTO_5_35",
            rejected,
        )
        self.assertEqual(1, len(records))
        self.assertEqual("01070", records[0]["draw_id"])
        self.assertEqual("NIGHT_21", records[0]["draw_slot"])
        self.assertEqual([], rejected)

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
        power = parser.number_result("POWER_6_55", ["02", "08", "09", "11", "28", "37"], None)
        self.assertEqual(
            {"mainNumbers": ["2", "8", "9", "11", "28", "37"], "specialNumber": None},
            power,
        )
        # Legacy/provider Jackpot 2 metadata is ignored, never stored in Power payload.
        legacy_power = parser.number_result("POWER_6_55", ["02", "08", "09", "11", "28", "37"], "55")
        self.assertEqual(power, legacy_power)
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
        ordered = dict(groups)
        ordered["FIRST"] = ["005", "002", "004", "003"]
        ordered_result = parser.three_digit_result("MAX_3D", ordered)
        self.assertEqual(["005", "002", "004", "003"], ordered_result["prizeGroups"]["FIRST"])
        self.assertEqual(20, sum(len(values) for values in ordered_result["prizeGroups"].values()))
        bad = dict(groups)
        bad["THIRD"] = bad["THIRD"][:-1]
        with self.assertRaises(parser.ParseError):
            parser.three_digit_result("MAX_3D", bad)

    def test_exact_identity_and_payload_are_both_required_for_quorum(self):
        rows = []
        # Two independent providers are sufficient under the fixed 2-of-4 quorum.
        for source in ("XSKT_COM_VN", "MINH_CHINH"):
            item, candidate, body = capture(source, "LOTTO_5_35")
            rows.append(parser.build_observation(item, candidate, body))
        audits = parser.verify_reconciliation(rows)
        self.assertEqual(1, len(audits))
        audit = audits[0]
        self.assertEqual("TRUE", audit.status)
        self.assertEqual({"XSKT_COM_VN", "MINH_CHINH"}, set(audit.agreeing_sources))
        self.assertEqual("01069", audit.draw_id)
        self.assertEqual("DAY_13", audit.draw_slot)

    def test_two_of_four_rule_and_exact_result_shape_apply_to_all_five_products(self):
        fixtures = {
            "MEGA_6_45": {
                "mainNumbers": ["1", "5", "10", "14", "35", "40"],
                "specialNumber": None,
            },
            "POWER_6_55": {
                "mainNumbers": ["1", "5", "10", "14", "35", "54"],
                "specialNumber": None,
            },
            "LOTTO_5_35": {
                "mainNumbers": ["1", "5", "10", "14", "35"],
                "specialNumber": "9",
            },
            "MAX_3D": {"prizeGroups": {
                "SPECIAL": ["001", "002"],
                "FIRST": ["003", "004", "005", "006"],
                "SECOND": ["007", "008", "009", "010", "011", "012"],
                "THIRD": ["013", "014", "015", "016", "017", "018", "019", "020"],
            }},
            "MAX_3D_PRO": {"prizeGroups": {
                "SPECIAL": ["101", "102"],
                "FIRST": ["103", "104", "105", "106"],
                "SECOND": ["107", "108", "109", "110", "111", "112"],
                "THIRD": ["113", "114", "115", "116", "117", "118", "119", "120"],
            }},
        }
        for product, result in fixtures.items():
            with self.subTest(product=product):
                rows = []
                for source in ("XSKT_COM_VN", "MINH_CHINH"):
                    item, candidate, body = capture(
                        source,
                        product,
                        draw_id="01069",
                        slot="DAY_13" if product == "LOTTO_5_35" else "EVENING",
                        result=result,
                    )
                    rows.append(parser.build_observation(item, candidate, body))
                audit = parser.verify_reconciliation(rows)[0]
                self.assertEqual("TRUE", audit.status)
                self.assertEqual("01069", audit.draw_id)
                self.assertEqual({"XSKT_COM_VN", "MINH_CHINH"}, set(audit.agreeing_sources))
                self.assertEqual(result, audit.result)

    def test_two_of_four_result_quorum_does_not_require_metadata_quorum(self):
        rows = []
        for source, day, slot in (
            ("XSKT_COM_VN", "2026-12-15", "DAY_13"),
            ("MINH_CHINH", "2026-12-15", "NIGHT_21"),
        ):
            item, candidate, body = capture(source, "LOTTO_5_35", draw_date=day, slot=slot)
            rows.append(parser.build_observation(item, candidate, body))
        audits = parser.verify_reconciliation(rows)
        self.assertEqual(1, len(audits))
        audit = audits[0]
        self.assertEqual("01069", audit.draw_id)
        self.assertEqual("TRUE", audit.status)
        self.assertEqual({"XSKT_COM_VN", "MINH_CHINH"}, set(audit.agreeing_sources))
        self.assertEqual("TRUE", audit.metadata_status)
        self.assertIn(audit.draw_date, {"2026-12-15"})
        self.assertIn(audit.draw_slot, {"DAY_13", "NIGHT_21"})

    def _assert_vietvudanh_pair_is_true(self, html_source):
        product = "MEGA_6_45"
        draw_id = "01603"
        draw_date = "2026-12-15"
        result = {
            "mainNumbers": ["1", "5", "10", "14", "35", "40"],
            "specialNumber": None,
        }
        manifest = raw_lake.empty_manifest()
        bodies = {}
        candidate = add_html_result_capture(
            manifest, bodies, html_source, product,
            draw_id=draw_id, draw_date=draw_date, slot="EVENING", result=result,
        )
        vvd_item, vvd_body, vvd_path = vietvudanh_dataset_capture(product, [{
            "id": draw_id, "date": draw_date,
            "result": [1, 5, 10, 14, 35, 40],
        }])
        manifest["captures"].append(vvd_item)
        bodies[vvd_path] = vvd_body
        with mock.patch.object(
            parser, "parse_capture",
            side_effect=lambda source, _product, _role, _body, _url, _rejected:
                [candidate] if source == html_source else [],
        ):
            records, invalid, metadata = parser.parse_raw_manifest(manifest, bodies)
        self.assertEqual([], invalid)
        self.assertEqual(1, metadata["vietvudanhDatasetsParsed"])
        self.assertEqual(1, metadata["vietvudanhRowsParsed"])
        self.assertEqual({"VIETVUDANH_GITHUB", html_source}, {row.source for row in records})
        audit = parser.verify_reconciliation(records)[0]
        self.assertEqual("TRUE", audit.status)
        self.assertEqual({"VIETVUDANH_GITHUB", html_source}, set(audit.agreeing_sources))
        self.assertEqual(draw_id, audit.draw_id)

    def test_vietvudanh_plus_xskt_reaches_two_of_four_true(self):
        self._assert_vietvudanh_pair_is_true("XSKT_COM_VN")

    def test_two_of_four_result_match_is_sufficient_when_metadata_disagrees(self):
        rows = []
        for source, day, slot in (
            ("XSKT_COM_VN", "2026-12-15", "DAY_13"),
            ("MINH_CHINH", "2026-12-15", "DAY_13"),
            ("MINH_NGOC_NET_VN", "2026-12-15", "NIGHT_21"),
        ):
            item, candidate, body = capture(source, "LOTTO_5_35", draw_date=day, slot=slot)
            rows.append(parser.build_observation(item, candidate, body))
        audit = parser.verify_reconciliation(rows)[0]
        self.assertEqual("TRUE", audit.status)
        self.assertEqual("TRUE", audit.metadata_status)
        self.assertEqual({"XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN"}, set(audit.agreeing_sources))
        self.assertIn(audit.draw_slot, {"DAY_13", "NIGHT_21"})
        self.assertEqual(set(audit.agreeing_sources), set(audit.metadata_agreeing_sources))
    def test_receipt_is_draw_id_scoped_and_fingerprints_metadata_variants(self):
        rows = []
        for source, day, slot in (
            ("XSKT_COM_VN", "2026-12-15", "DAY_13"),
            ("MINH_CHINH", "2026-12-16", "NIGHT_21"),
        ):
            item, candidate, body = capture(source, "LOTTO_5_35", draw_date=day, slot=slot)
            rows.append(parser.build_observation(item, candidate, body))
        manifest = raw_lake.empty_manifest()
        audits, stats = parser.verify_with_persisted_receipts(rows, manifest)
        self.assertEqual(1, len(audits))
        self.assertEqual("TRUE", audits[0].status)
        self.assertEqual("TRUE", audits[0].metadata_status)
        self.assertEqual(1, len(manifest["verificationReceipts"]))
        receipt_key, receipt = next(iter(manifest["verificationReceipts"].items()))
        self.assertEqual(2, receipt["schemaVersion"])
        self.assertEqual("LOTTO_5_35|01069", receipt_key)
        self.assertEqual({"productId": "LOTTO_5_35", "drawId": "01069"}, receipt["identity"])
        self.assertEqual({"XSKT_COM_VN", "MINH_CHINH"}, set(receipt["evidenceFingerprint"]))
        replayed, replay_stats = parser.verify_with_persisted_receipts(rows, manifest)
        self.assertEqual(1, len(replayed))
        self.assertEqual("TRUE", replayed[0].metadata_status)
        self.assertEqual(1, replay_stats["receiptReusedCount"])

    def test_schema_v1_receipt_is_read_without_rewriting_legacy_bytes(self):
        item, candidate, body = capture("XSKT_COM_VN", "LOTTO_5_35")
        row = parser.build_observation(item, candidate, body)
        manifest = raw_lake.empty_manifest()
        first, _ = parser.verify_with_persisted_receipts([row], manifest)
        self.assertEqual("PENDING", first[0].status)

        current_key, current = next(iter(manifest["verificationReceipts"].items()))
        legacy = dict(current)
        legacy["schemaVersion"] = 1
        legacy["identity"] = {
            "productId": first[0].product_id,
            "drawId": first[0].draw_id,
            "drawDate": first[0].draw_date,
            "drawSlot": first[0].draw_slot,
        }
        legacy_core = {name: value for name, value in legacy.items() if name != "receiptSha256"}
        legacy["receiptSha256"] = parser._json_sha256(legacy_core)
        legacy_key = parser._legacy_audit_identity_key(first[0])
        manifest["verificationReceipts"] = {legacy_key: legacy}
        legacy_snapshot = json.dumps(legacy, sort_keys=True)

        replayed, stats = parser.verify_with_persisted_receipts([row], manifest)
        self.assertEqual("PENDING", replayed[0].status)
        self.assertEqual(1, stats["receiptReusedCount"])
        self.assertEqual({legacy_key}, set(manifest["verificationReceipts"]))
        self.assertEqual(legacy_snapshot, json.dumps(manifest["verificationReceipts"][legacy_key], sort_keys=True))
        self.assertEqual(legacy_key, parser._legacy_audit_identity_key(replayed[0]))

    def test_multiple_schema_v1_aliases_are_preserved_and_not_collapsed(self):
        rows = []
        for source in ("XSKT_COM_VN", "MINH_CHINH"):
            item, candidate, body = capture(source, "LOTTO_5_35")
            rows.append(parser.build_observation(item, candidate, body))
        manifest = raw_lake.empty_manifest()
        audits, _ = parser.verify_with_persisted_receipts(rows, manifest)
        audit = audits[0]
        base = next(iter(manifest["verificationReceipts"].values()))
        aliases = {}
        for day, slot in (("2026-12-15", "DAY_13"), ("2026-12-16", "NIGHT_21")):
            legacy = dict(base)
            legacy["schemaVersion"] = 1
            legacy_audit = dict(base["audit"])
            legacy_audit["draw_date"] = day
            legacy_audit["draw_slot"] = slot
            legacy["audit"] = legacy_audit
            legacy["identity"] = {
                "productId": audit.product_id,
                "drawId": audit.draw_id,
                "drawDate": day,
                "drawSlot": slot,
            }
            legacy_core = {name: value for name, value in legacy.items() if name != "receiptSha256"}
            legacy["receiptSha256"] = parser._json_sha256(legacy_core)
            aliases[parser._legacy_audit_identity_key(parser._audit_from_receipt(legacy))] = legacy
        manifest["verificationReceipts"] = aliases

        replayed, stats = parser.verify_with_persisted_receipts(rows, manifest)
        self.assertEqual(2, len(replayed))
        self.assertEqual(2, stats["receiptReusedCount"])
        self.assertEqual(2, len(manifest["verificationReceipts"]))
        self.assertEqual(2, len({parser._legacy_audit_identity_key(a) for a in replayed}))

    def test_vietvudanh_plus_minh_chinh_reaches_two_of_four_true(self):
        self._assert_vietvudanh_pair_is_true("MINH_CHINH")

    def test_vietvudanh_plus_minh_ngoc_reaches_two_of_four_true(self):
        self._assert_vietvudanh_pair_is_true("MINH_NGOC_NET_VN")

    def test_two_html_sources_reach_true_when_vietvudanh_base_is_missing(self):
        product = "MEGA_6_45"
        draw_id = "01603"
        draw_date = "2026-12-15"
        result = {
            "mainNumbers": ["1", "5", "10", "14", "35", "40"],
            "specialNumber": None,
        }
        manifest = raw_lake.empty_manifest()
        bodies = {}
        candidates = {}
        for source in ("XSKT_COM_VN", "MINH_CHINH"):
            candidates[source] = add_html_result_capture(
                manifest, bodies, source, product,
                draw_id=draw_id, draw_date=draw_date,
                slot="EVENING", result=result,
            )
        with mock.patch.object(
            parser, "parse_capture",
            side_effect=lambda source, _product, _role, _body, _url, _rejected:
                [candidates[source]],
        ):
            records, invalid, metadata = parser.parse_raw_manifest(manifest, bodies)
        self.assertEqual([], invalid)
        self.assertEqual(0, metadata["vietvudanhDatasetsParsed"])
        audit = parser.verify_reconciliation(records)[0]
        self.assertEqual("TRUE", audit.status)
        self.assertEqual({"XSKT_COM_VN", "MINH_CHINH"}, set(audit.agreeing_sources))
        self.assertNotIn("VIETVUDANH_GITHUB", audit.observed_sources)

    def test_vietvudanh_lotto_slot_requires_exact_independent_html_identity(self):
        product = "LOTTO_5_35"
        draw_id = "01069"
        draw_date = "2026-12-15"
        result = {
            "mainNumbers": ["1", "5", "10", "14", "35"],
            "specialNumber": "9",
        }
        vvd_item, vvd_body, vvd_path = vietvudanh_dataset_capture(product, [{
            "id": draw_id, "date": draw_date, "result": [1, 5, 10, 14, 35, 9],
        }])
        manifest = raw_lake.empty_manifest()
        manifest["captures"].append(vvd_item)
        bodies = {vvd_path: vvd_body}
        records, invalid, _ = parser.parse_raw_manifest(manifest, bodies)
        self.assertEqual([], records)
        self.assertTrue(any(
            row.get("drawId") == draw_id and "session" in row.get("reason", "").lower()
            for row in invalid
        ))

        # Once an HTML provider supplies the exact ID/date/session, JSONL can
        # cast its independent result vote without inferring a 13:00/21:00 slot.
        candidate = add_html_result_capture(
            manifest, bodies, "XSKT_COM_VN", product,
            draw_id=draw_id, draw_date=draw_date,
            slot="NIGHT_21", result=result,
        )
        with mock.patch.object(
            parser, "parse_capture",
            side_effect=lambda source, _product, _role, _body, _url, _rejected:
                [candidate] if source == "XSKT_COM_VN" else [],
        ):
            records, invalid, _ = parser.parse_raw_manifest(manifest, bodies)
        self.assertFalse(any(row.source == "VIETVUDANH_GITHUB" for row in invalid))
        audit = parser.verify_reconciliation(records)[0]
        self.assertEqual("TRUE", audit.status)
        self.assertEqual("NIGHT_21", audit.draw_slot)
        self.assertEqual(
            {"VIETVUDANH_GITHUB", "XSKT_COM_VN"},
            set(audit.agreeing_sources),
        )

    def test_parsed_capture_cache_survives_archive_round_trip_without_reparsing_html(self):
        manifest = raw_lake.empty_manifest()
        bodies = {}
        for source in ("XSKT_COM_VN", "MINH_CHINH"):
            item, candidate, body = capture(source, "LOTTO_5_35")
            body_path = f"raw/{source}/LOTTO_5_35/{parser.sha256(body)}.body"
            item.update({
                "role": "RESULT_SEARCH_PAGE",
                "classification": "UNPARSED_RESULT_SEARCH_PAGE",
                "parserStatus": "NOT_APPLIED",
                "quorumStatus": "NOT_EVALUATED",
                "canonicalAdmission": False,
                "bodyBytes": len(body),
                "sha256": parser.sha256(body),
                "bodyPath": body_path,
            })
            manifest["captures"].append(item)
            bodies[body_path] = body

        candidates_by_source = {
            source: capture(source, "LOTTO_5_35")[1]
            for source in ("XSKT_COM_VN", "MINH_CHINH")
        }
        with mock.patch.object(
            parser, "parse_capture",
            side_effect=lambda source, _product, _role, _body, _url, _rejected:
                [candidates_by_source[source]],
        ) as first_parse:
            first_records, first_invalid, first_meta = parser.parse_raw_manifest(manifest, bodies)
        self.assertEqual(2, len(first_records))
        self.assertEqual([], first_invalid)
        self.assertEqual(2, first_meta["htmlPagesParsed"])
        self.assertEqual(0, first_meta["htmlPagesReusedFromParsedCache"])
        self.assertEqual(2, first_parse.call_count)
        self.assertTrue(all(row.get("_parsedCaptureCache") for row in manifest["captures"]))

        with tempfile.TemporaryDirectory(prefix="lotosi-parsed-cache-roundtrip-") as temp:
            archive, _, _ = raw_lake.write_bundle(
                manifest, bodies, Path(temp),
                {"workflow": "parsed-cache-roundtrip-test", "canonicalRowsCreated": 0},
            )
            restored_manifest, restored_bodies = raw_lake.load_archive(archive)
            with mock.patch.object(
                parser, "parse_capture",
                side_effect=AssertionError("cached capture must not run through the HTML parser again"),
            ):
                second_records, second_invalid, second_meta = parser.parse_raw_manifest(
                    restored_manifest, restored_bodies
                )
        self.assertEqual(
            {row.evidence_record_id for row in first_records},
            {row.evidence_record_id for row in second_records},
        )
        self.assertEqual([], second_invalid)
        self.assertEqual(0, second_meta["htmlPagesParsed"])
        self.assertEqual(2, second_meta["htmlPagesReusedFromParsedCache"])

    def test_updated_vietvudanh_snapshot_reuses_original_true_receipt_and_sha_bound_parse_cache(self):
        product = "MEGA_6_45"
        old_row = {
            "id": "01603",
            "date": "2026-12-15",
            "result": [1, 5, 10, 14, 35, 40],
        }
        new_row = {
            "id": "01604",
            "date": "2026-12-16",
            "result": [2, 6, 11, 15, 36, 41],
        }
        result = {
            "mainNumbers": ["1", "5", "10", "14", "35", "40"],
            "specialNumber": None,
        }
        manifest = raw_lake.empty_manifest()
        bodies = {}

        html_candidate = add_html_result_capture(
            manifest, bodies, "XSKT_COM_VN", product,
            draw_id="01603", draw_date="2026-12-15",
            slot="EVENING", result=result,
        )
        old_capture, old_body, old_path = vietvudanh_dataset_capture(product, [old_row])
        manifest["captures"].append(old_capture)
        bodies[old_path] = old_body

        with mock.patch.object(
            parser,
            "parse_capture",
            side_effect=lambda source, _product, _role, _body, _url, _rejected:
                [html_candidate] if source == "XSKT_COM_VN" else [],
        ):
            first_records, first_invalid, first_meta = parser.parse_raw_manifest(manifest, bodies)
        self.assertEqual([], first_invalid)
        self.assertEqual(1, first_meta["vietvudanhSnapshotsActuallyParsed"])
        first_audits, first_stats = parser.verify_with_persisted_receipts(
            first_records, manifest,
            now=datetime(2026, 12, 16, tzinfo=timezone.utc),
        )
        self.assertEqual("TRUE", first_audits[0].status)
        self.assertEqual(1, first_stats["newTrueReceiptsCreated"])
        receipt_key = parser._audit_identity_key(first_audits[0])
        original_receipt = manifest["verificationReceipts"][receipt_key]
        original_receipt_sha = original_receipt["receiptSha256"]
        original_vvd_evidence = original_receipt["evidenceFingerprint"]["VIETVUDANH_GITHUB"]

        # A new complete JSONL snapshot changes the file SHA even though the old
        # line is still present. The original TRUE receipt must keep its old RAW
        # evidence ID; the new snapshot contributes only new identities to voting.
        latest_capture, latest_body, latest_path = vietvudanh_dataset_capture(
            product, [old_row, new_row]
        )
        latest_capture["retrievedAtUtc"] = "2026-12-17T15:00:00Z"
        manifest["captures"].append(latest_capture)
        bodies[latest_path] = latest_body

        with mock.patch.object(
            parser,
            "parse_capture",
            side_effect=AssertionError("cached HTML evidence must not be parsed again"),
        ):
            refreshed_records, refreshed_invalid, refreshed_meta = parser.parse_raw_manifest(
                manifest, bodies
            )
        self.assertEqual([], refreshed_invalid)
        self.assertEqual(1, refreshed_meta["vietvudanhDatasetsReusedFromParsedCache"])
        self.assertEqual(1, refreshed_meta["vietvudanhSnapshotsActuallyParsed"])
        refreshed_old_rows = [
            row for row in refreshed_records
            if row.product_id == product and row.draw_id == "01603"
        ]
        self.assertEqual(
            set(original_vvd_evidence),
            {
                row.evidence_record_id
                for row in refreshed_old_rows
                if row.source == "VIETVUDANH_GITHUB"
            },
        )
        self.assertEqual(
            1,
            len([
                row for row in refreshed_records
                if row.source == "VIETVUDANH_GITHUB" and row.draw_id == "01604"
            ]),
        )

        # The new 01604 identity still needs its first quorum comparison;
        # the prior 01603 TRUE identity is reused from its immutable receipt.
        refreshed_audits, refreshed_stats = parser.verify_with_persisted_receipts(
            refreshed_records, manifest
        )
        self.assertIn(
            ("01603", "TRUE"),
            {(audit.draw_id, audit.status) for audit in refreshed_audits},
        )
        self.assertEqual(1, refreshed_stats["trueReceiptReusedCount"])
        self.assertEqual(1, refreshed_stats["identitiesComparedThisRun"])
        self.assertEqual(original_receipt_sha, manifest["verificationReceipts"][receipt_key]["receiptSha256"])

        # Once the updated snapshot has a cache, a further pass reuses both old
        # and current JSONL parse caches without decoding/parsing either dataset.
        with tempfile.TemporaryDirectory(prefix="lotosi-vietvudanh-cache-roundtrip-") as temp:
            archive, _, _ = raw_lake.write_bundle(
                manifest, bodies, Path(temp),
                {"workflow": "vietvudanh-cache-roundtrip-test", "canonicalRowsCreated": 0},
            )
            restored_manifest, restored_bodies = raw_lake.load_archive(archive)
            with mock.patch.object(
                parser,
                "_parse_vietvudanh_dataset",
                side_effect=AssertionError("SHA-bound JSONL cache must be reused"),
            ):
                cached_records, cached_invalid, cached_meta = parser.parse_raw_manifest(
                    restored_manifest, restored_bodies
                )
        self.assertEqual([], cached_invalid)
        self.assertEqual(2, cached_meta["vietvudanhDatasetsReusedFromParsedCache"])
        self.assertEqual(0, cached_meta["vietvudanhSnapshotsActuallyParsed"])
        self.assertEqual(
            {row.evidence_record_id for row in refreshed_records},
            {row.evidence_record_id for row in cached_records},
        )

    def test_true_two_of_four_receipt_is_immutable_and_reused_after_archive_restore(self):
        manifest = raw_lake.empty_manifest()
        bodies = {}
        rows = []
        for source, special in (("XSKT_COM_VN", "9"), ("MINH_CHINH", "9")):
            result = {"mainNumbers": ["1", "5", "10", "14", "35"], "specialNumber": special}
            item, candidate, body = capture(source, "LOTTO_5_35", result=result)
            rows.append(parser.build_observation(item, candidate, body))
            body_path = f"raw/{source}/LOTTO_5_35/{parser.sha256(body)}.body"
            item.update({
                "role": "RESULT_SEARCH_PAGE",
                "classification": "UNPARSED_RESULT_SEARCH_PAGE",
                "bodyBytes": len(body),
                "sha256": parser.sha256(body),
                "bodyPath": body_path,
            })
            manifest["captures"].append(item)
            bodies[body_path] = body

        first_audits, first_stats = parser.verify_with_persisted_receipts(
            rows, manifest, now=datetime(2026, 12, 16, tzinfo=timezone.utc)
        )
        self.assertEqual("TRUE", first_audits[0].status)
        self.assertEqual(1, first_stats["newTrueReceiptsCreated"])
        self.assertEqual(1, first_stats["receiptCount"])
        receipt_key = parser._audit_identity_key(first_audits[0])
        self.assertEqual("TRUE", manifest["verificationReceipts"][receipt_key]["status"])
        self.assertTrue(manifest["verificationReceipts"][receipt_key]["immutable"])

        # An additional source appears later and disagrees. The earlier exact 2-source
        # TRUE mark remains final; it must not invoke another 2-of-4 comparison.
        dissent_result = {"mainNumbers": ["1", "5", "10", "14", "35"], "specialNumber": "8"}
        item, candidate, body = capture(
            "MINH_NGOC_NET_VN", "LOTTO_5_35", result=dissent_result
        )
        third_row = parser.build_observation(item, candidate, body)
        all_rows = rows + [third_row]

        with tempfile.TemporaryDirectory(prefix="lotosi-true-receipt-roundtrip-") as temp:
            archive, _, _ = raw_lake.write_bundle(
                manifest, bodies, Path(temp),
                {"workflow": "verified-true-receipt-roundtrip-test", "canonicalRowsCreated": 0},
            )
            restored_manifest, _ = raw_lake.load_archive(archive)
            with mock.patch.object(
                parser, "verify_reconciliation",
                side_effect=AssertionError("a persisted TRUE draw must not be re-compared"),
            ):
                reused_audits, reused_stats = parser.verify_with_persisted_receipts(
                    all_rows, restored_manifest
                )

        self.assertEqual(1, len(reused_audits))
        self.assertEqual("TRUE", reused_audits[0].status)
        self.assertEqual(("MINH_CHINH", "XSKT_COM_VN"), reused_audits[0].agreeing_sources)
        self.assertEqual(1, reused_stats["trueReceiptReusedCount"])
        self.assertEqual(0, reused_stats["identitiesComparedThisRun"])

    def test_pending_receipt_is_reused_until_new_source_evidence_arrives(self):
        manifest = raw_lake.empty_manifest()
        first_item, first_candidate, first_body = capture("XSKT_COM_VN", "LOTTO_5_35")
        first_row = parser.build_observation(first_item, first_candidate, first_body)

        pending, first_stats = parser.verify_with_persisted_receipts([first_row], manifest)
        self.assertEqual("PENDING", pending[0].status)
        self.assertEqual(1, first_stats["newPendingReceiptsCreated"])

        with mock.patch.object(
            parser, "verify_reconciliation",
            side_effect=AssertionError("unchanged evidence must reuse the PENDING snapshot"),
        ):
            reused, reused_stats = parser.verify_with_persisted_receipts([first_row], manifest)
        self.assertEqual("PENDING", reused[0].status)
        self.assertEqual(1, reused_stats["receiptReusedCount"])
        self.assertEqual(0, reused_stats["identitiesComparedThisRun"])

        second_item, second_candidate, second_body = capture("MINH_CHINH", "LOTTO_5_35")
        second_row = parser.build_observation(second_item, second_candidate, second_body)
        completed, completed_stats = parser.verify_with_persisted_receipts(
            [first_row, second_row], manifest
        )
        self.assertEqual("TRUE", completed[0].status)
        self.assertEqual(1, completed_stats["newTrueReceiptsCreated"])
        self.assertEqual(1, completed_stats["identitiesComparedThisRun"])

    def test_same_payload_with_different_source_draw_ids_is_diagnostic_only(self):
        result = {
            "mainNumbers": ["13", "23", "30", "32", "33", "40"],
            "specialNumber": None,
        }
        rows = []
        for source, draw_id in (
            ("XSKT_COM_VN", "01598"),
            ("MINH_CHINH", "01597"),
            ("MINH_NGOC_NET_VN", "01597"),
        ):
            item, candidate, body = capture(
                source,
                "MEGA_6_45",
                draw_id=draw_id,
                draw_date="2026-12-04",
                slot="EVENING",
                result=result,
            )
            rows.append(parser.build_observation(item, candidate, body))

        mismatches = parser.cross_source_identity_mismatches(rows)
        self.assertEqual(1, len(mismatches))
        mismatch = mismatches[0]
        self.assertEqual("MEGA_6_45", mismatch["productId"])
        self.assertEqual("2026-12-04", mismatch["drawDate"])
        self.assertEqual({
            "XSKT_COM_VN": ["01598"],
            "MINH_CHINH": ["01597"],
            "MINH_NGOC_NET_VN": ["01597"],
        }, mismatch["sourceDrawIds"])

        # Keep exact source IDs and the exact-identity 2-of-4 vote unchanged.
        audits = parser.verify_reconciliation(rows)
        by_id = {audit.draw_id: audit for audit in audits}
        self.assertEqual({"01597", "01598"}, set(by_id))
        self.assertEqual("TRUE", by_id["01597"].status)
        self.assertEqual(("MINH_CHINH", "MINH_NGOC_NET_VN"), by_id["01597"].agreeing_sources)
        self.assertEqual("PENDING", by_id["01598"].status)
        self.assertEqual(("XSKT_COM_VN",), by_id["01598"].observed_sources)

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


    def test_link_only_history_ids_do_not_contribute_to_observed_result_depth(self):
        manifest = raw_lake.empty_manifest()
        manifest["historyCrawl"] = {
            "XSKT_COM_VN::MEGA_6_45": {
                "source": "XSKT_COM_VN",
                "product": "MEGA_6_45",
                "linkedNaturalDrawIdCandidates": ["99999", "99998"],
                "latestContiguousLinkedDrawIdCandidates": 2,
            }
        }
        with tempfile.TemporaryDirectory(prefix="lotosi-link-only-depth-") as temp:
            root = Path(temp)
            written = raw_lake.write_bundle(
                manifest, {}, root,
                {"workflow": "link-only-depth-regression", "canonicalRowsCreated": 0},
            )
            archive = written[0] if isinstance(written, tuple) else written["archive"]
            records, invalid, metadata = parser.parse_raw_archive(archive)
        self.assertEqual([], records)
        self.assertNotIn("MEGA_6_45", metadata["observedDrawIdsByProduct"])
        self.assertEqual([], invalid)

    def test_v4_metadata_is_accepted_by_production_data_pool_decoder(self):
        if data_pool_builder is None:
            self.skipTest("Production tools/data-pool/build_data_pool.py is not present in this local test checkout.")
        item, candidate, body = capture("MINH_CHINH", "LOTTO_5_35")
        row = parser.build_observation(item, candidate, body)
        encoded = parser.encode_evidence_v4(row)
        decoded = data_pool_builder._parse_evidence_metadata(encoded)
        self.assertEqual((
            row.source, row.product_id, row.draw_id,
            int(parser.slot_anchor_utc(row.draw_date, row.draw_slot).timestamp()) * 1000,
            row.draw_slot, row.raw_sha256, row.raw_bytes, row.normalized_result,
        ), decoded)

    def test_real_fixture_builds_verified_v4_source_evidence_but_no_canonical_database(self):
        fixture = os.environ.get("LOTOSI_LIVE_INDEX_FIXTURE")
        if not fixture:
            self.skipTest("Set LOTOSI_LIVE_INDEX_FIXTURE to the SHA-256-verified Android CI fixture ZIP.")
        if data_pool_builder is None:
            self.skipTest("Production Data Pool validator is not present in this local test checkout.")

        with tempfile.TemporaryDirectory(prefix="lotosi-server-parser-test-") as temp:
            root = Path(temp)
            manifest = (getattr(raw_lake, "empty_manifest", None) or raw_lake.initial_manifest)()
            bodies = {}
            with zipfile.ZipFile(fixture, "r") as source:
                rows = list(csv.DictReader(source.read("manifest.tsv").decode("utf-8").splitlines(), delimiter="\t"))
                for item in rows:
                    body = source.read(item["fixture"])
                    body_sha = hashlib.sha256(body).hexdigest()
                    body_path = f"raw/{item['source']}/{item['productIds']}/{body_sha}.body"
                    bodies[body_path] = body
                    manifest["captures"].append({
                        "captureId": f"LIVE_FIXTURE:{item['source']}:{item['productIds']}:{body_sha}",
                        "source": item["source"], "product": item["productIds"],
                        "role": "DISCOVERY_INDEX", "classification": "UNPARSED_DISCOVERY_INDEX",
                        "parserStatus": "NOT_APPLIED", "quorumStatus": "NOT_EVALUATED",
                        "canonicalAdmission": False, "requestedUrl": item["requestedUrl"],
                        "finalUrl": item["finalUrl"], "httpStatus": 200,
                        "retrievedAtUtc": datetime.fromtimestamp(int(item["retrievedAtEpoch"]), timezone.utc).isoformat().replace("+00:00", "Z"),
                        "responseHeaders": {"content-type": item["contentType"]},
                        "bodyBytes": len(body), "sha256": body_sha, "bodyPath": body_path,
                    })
            base_dir = root / "raw-base"
            base_dir.mkdir()
            written = raw_lake.write_bundle(
                manifest, bodies, base_dir,
                {"workflow": "parser-contract-test", "canonicalRowsCreated": 0},
            )
            base_archive = written[0] if isinstance(written, tuple) else written["archive"]

            records, invalid, summary = parser.parse_raw_archive(base_archive)
            audits = parser.verify_reconciliation(records)
            staging_dir = root / "staging"
            report = parser.write_staging(records, invalid, audits, summary, staging_dir)
            raw_manifest, verified_bodies = parser.load_raw_archive(base_archive)
            parser.add_raw_blobs(records, raw_manifest, verified_bodies, staging_dir)
            staging_archive, archive_manifest = parser.archive_staging(staging_dir)

            # Discovery Index pages are rolling live windows. Observation and TRUE counts
            # can move as providers publish draws; assert the stable parser contract instead
            # of pinning the test to one capture date.
            self.assertGreater(report["sourceObservations"], 1000)
            self.assertGreaterEqual(report["trueIdentities"], 47)
            self.assertTrue(report["sourceQuorumWindowReady"])
            self.assertFalse(report["canonicalDatabaseReady"])
            self.assertFalse(report["dataPoolReady"])
            self.assertEqual(0, report["canonicalRowsCreated"])
            self.assertFalse(archive_manifest["dataPoolReady"])

            with zipfile.ZipFile(staging_archive, "r") as staged:
                names = staged.namelist()
                self.assertNotIn("database/lotosi-canonical-history.db", names)
                metadata_names = [name for name in names if name.endswith(".evidence.gz")]
                raw_names = [name for name in names if name.endswith(".raw.gz")]
                self.assertEqual(report["sourceObservations"], len(metadata_names))
                self.assertGreaterEqual(len(raw_names), 1)
                for name in metadata_names:
                    record_id = Path(name).name.removesuffix(".evidence.gz")
                    encoded = gzip.decompress(staged.read(name))
                    self.assertEqual(record_id, hashlib.sha256(encoded).hexdigest())
                    parsed_metadata = data_pool_builder._parse_evidence_metadata(encoded)
                    self.assertEqual(8, len(parsed_metadata))
                for name in raw_names:
                    digest = Path(name).name.removesuffix(".raw.gz")
                    self.assertEqual(digest, hashlib.sha256(gzip.decompress(staged.read(name))).hexdigest())

    def test_latest_contiguous_count_stops_at_first_natural_id_gap(self):
        self.assertEqual(3, parser.latest_contiguous(["01069", "01068", "01067", "01065", "01064"]))
        self.assertEqual(0, parser.latest_contiguous([]))
        self.assertEqual(161, parser.latest_contiguous([str(x).zfill(5) for x in range(1000, 839, -1)]))


    def test_future_evening_draw_id_does_not_block_until_1830_vietnam_time(self):
        audits = []
        for draw_id in range(1000, 839, -1):
            audits.append(parser.DrawAudit(
                product_id="MAX_3D",
                draw_id=str(draw_id).zfill(5),
                draw_date="2026-12-20",
                draw_slot="EVENING",
                status="TRUE",
                agreeing_sources=("MINH_CHINH", "XSKT_COM_VN"),
                dissenting_sources=(),
                unusable_sources=(),
                observed_sources=("MINH_CHINH", "XSKT_COM_VN"),
                result=None,
                evidence_record_ids_by_source={
                    "MINH_CHINH": ("a" * 64,),
                    "XSKT_COM_VN": ("b" * 64,),
                },
                detail="historical verified draw",
            ))
        audits.append(parser.DrawAudit(
            product_id="MAX_3D",
            draw_id="01001",
            draw_date="2026-12-21",
            draw_slot="EVENING",
            status="PENDING",
            agreeing_sources=(),
            dissenting_sources=(),
            unusable_sources=("XSKT_COM_VN",),
            observed_sources=("XSKT_COM_VN",),
            result=None,
            evidence_record_ids_by_source={},
            detail="today's draw is not publishable before 18:30 Vietnam time",
        ))
        metadata = {"observedDrawIdsByProduct": {"MAX_3D": ["00840", "01001"]}}
        before_publication = datetime(2026, 12, 21, 11, 26, tzinfo=timezone.utc)

        with tempfile.TemporaryDirectory(prefix="lotosi-max3d-future-draw-") as temp:
            report = parser.write_staging(
                records=[], invalid=[], audits=audits, metadata=metadata,
                output_dir=Path(temp), now_utc=before_publication,
            )
        stream = report["streams"]["MAX_3D"]
        self.assertEqual("01001", stream["latestObservedDrawId"])
        self.assertEqual("01000", stream["latestDueDrawId"])
        self.assertEqual("01000", stream["latestTrueDrawId"])
        self.assertEqual(161, stream["latestContiguousTrueDrawCount"])
        self.assertEqual(["01001"], stream["futureObservedDrawIds"])
        self.assertTrue(stream["quorumWindowReady"])

        after_publication = datetime(2026, 12, 21, 11, 31, tzinfo=timezone.utc)
        with tempfile.TemporaryDirectory(prefix="lotosi-max3d-due-draw-") as temp:
            due_report = parser.write_staging(
                records=[], invalid=[], audits=audits, metadata=metadata,
                output_dir=Path(temp), now_utc=after_publication,
            )
        due_stream = due_report["streams"]["MAX_3D"]
        self.assertEqual("01001", due_stream["latestDueDrawId"])
        self.assertEqual("PENDING", due_stream["latestDueStatus"])
        self.assertEqual(0, due_stream["latestContiguousTrueDrawCount"])
        self.assertFalse(due_stream["quorumWindowReady"])
        self.assertFalse(due_report["sourceQuorumWindowReady"])

    def test_lotto_night_session_is_future_until_2110_vietnam_time(self):
        audits = []
        for draw_id in range(1000, 839, -1):
            audits.append(parser.DrawAudit(
                product_id="LOTTO_5_35",
                draw_id=str(draw_id).zfill(5),
                draw_date="2026-12-20",
                draw_slot="DAY_13",
                status="TRUE",
                agreeing_sources=("MINH_CHINH", "XSKT_COM_VN"),
                dissenting_sources=(),
                unusable_sources=(),
                observed_sources=("MINH_CHINH", "XSKT_COM_VN"),
                result={"mainNumbers": ["1", "5", "10", "14", "35"], "specialNumber": "9"},
                evidence_record_ids_by_source={
                    "MINH_CHINH": ("c" * 64,),
                    "XSKT_COM_VN": ("d" * 64,),
                },
                detail="historical verified Lotto session",
            ))
        audits.append(parser.DrawAudit(
            product_id="LOTTO_5_35",
            draw_id="01001",
            draw_date="2026-12-21",
            draw_slot="NIGHT_21",
            status="PENDING",
            agreeing_sources=(),
            dissenting_sources=(),
            unusable_sources=("XSKT_COM_VN",),
            observed_sources=("XSKT_COM_VN",),
            result=None,
            evidence_record_ids_by_source={},
            detail="night session has not reached its result publication time",
        ))
        metadata = {"observedDrawIdsByProduct": {"LOTTO_5_35": ["00840", "01001"]}}
        before_publication = datetime(2026, 12, 21, 11, 26, tzinfo=timezone.utc)

        with tempfile.TemporaryDirectory(prefix="lotosi-lotto-future-draw-") as temp:
            report = parser.write_staging(
                records=[], invalid=[], audits=audits, metadata=metadata,
                output_dir=Path(temp), now_utc=before_publication,
            )
        stream = report["streams"]["LOTTO_5_35"]
        self.assertEqual("01001", stream["latestObservedDrawId"])
        self.assertEqual("01000", stream["latestDueDrawId"])
        self.assertEqual(161, stream["latestContiguousTrueDrawCount"])
        self.assertEqual(["01001"], stream["futureObservedDrawIds"])
        self.assertTrue(stream["quorumWindowReady"])

        after_publication = datetime(2026, 12, 21, 14, 11, tzinfo=timezone.utc)
        with tempfile.TemporaryDirectory(prefix="lotosi-lotto-due-draw-") as temp:
            due_report = parser.write_staging(
                records=[], invalid=[], audits=audits, metadata=metadata,
                output_dir=Path(temp), now_utc=after_publication,
            )
        due_stream = due_report["streams"]["LOTTO_5_35"]
        self.assertEqual("01001", due_stream["latestDueDrawId"])
        self.assertEqual("PENDING", due_stream["latestDueStatus"])
        self.assertEqual(0, due_stream["latestContiguousTrueDrawCount"])
        self.assertFalse(due_stream["quorumWindowReady"])

    def test_real_15_page_fixture_reconciles_without_synthesizing_rejected_lotto_card(self):
        fixture = os.environ.get("LOTOSI_LIVE_INDEX_FIXTURE")
        if not fixture:
            self.skipTest("Set LOTOSI_LIVE_INDEX_FIXTURE to the SHA-256-verified Android CI fixture ZIP.")
        records, audits, summary = parser.parse_live_index_fixture_zip(Path(fixture))
        self.assertEqual(15, summary["verifiedIndexPages"])
        # The same natural draw can appear on multiple provider pages. Reconcile once
        # per distinct product/Draw ID/date/session identity; the number of such
        # identities and their TRUE/PENDING split changes as live pages roll forward.
        self.assertGreater(len(records), 1000)
        self.assertGreater(len(audits), 0)
        self.assertEqual(
            len({(row.product_id, row.draw_id, row.draw_date, row.draw_slot) for row in records}),
            len(audits),
        )
        true_count = sum(a.status == "TRUE" for a in audits)
        pending_count = sum(a.status == "PENDING" for a in audits)
        conflict_count = sum(a.status == "CONFLICT" for a in audits)
        self.assertGreaterEqual(true_count, 47)
        self.assertGreater(pending_count, 0)
        self.assertEqual(len(audits), true_count + pending_count + conflict_count)
        self.assertEqual(1, len(summary["rejectedCards"]))
        rejected = summary["rejectedCards"][0]
        self.assertEqual("00964", rejected["drawId"])
        self.assertEqual("XSKT_COM_VN", rejected["source"])
        self.assertIn("five main numbers and one bonus", rejected["reason"])
        self.assertFalse(rejected["canonicalAdmission"])
        self.assertEqual(
            {"LOTTO_5_35", "MAX_3D", "MAX_3D_PRO", "MEGA_6_45", "POWER_6_55"},
            {a.product_id for a in audits if a.status == "TRUE"},
        )


    def test_rolling_raw_window_keeps_latest_200_draw_ids_and_excludes_older_records(self):
        rows = []
        for value in range(1300, 1095, -1):
            item, candidate, body = capture(
                "XSKT_COM_VN", "LOTTO_5_35", draw_id=str(value).zfill(5),
                draw_date="2026-12-15", slot="DAY_13",
            )
            rows.append(parser.build_observation(item, candidate, body))
        invalid = [
            {"source": "XSKT_COM_VN", "product": "LOTTO_5_35", "drawId": "01301", "reason": "Malformed duplicate observation"},
            {"source": "XSKT_COM_VN", "product": "LOTTO_5_35", "drawId": "01090", "reason": "Outside rolling window"},
        ]
        selected, selected_invalid, metadata = parser.select_latest_raw_window(
            rows, invalid, {"observedDrawIdsByProduct": {"LOTTO_5_35": [row.draw_id for row in rows]}}
        )
        active_ids = {row.draw_id for row in selected}
        self.assertEqual(199, len(active_ids))
        self.assertEqual("01300", max(active_ids, key=int))
        self.assertEqual("01102", min(active_ids, key=int))
        self.assertNotIn("01101", active_ids)
        self.assertEqual("01301", metadata["rawDrawWindow"]["LOTTO_5_35"]["latestDrawId"])
        self.assertEqual(200, metadata["rawDrawWindow"]["LOTTO_5_35"]["drawCount"])
        self.assertEqual(7, metadata["oldDrawsExcludedFromActiveWindow"])
        self.assertEqual(["01301"], [row["drawId"] for row in selected_invalid])

    def test_raw_window_preserves_all_provider_and_lotto_session_observations_for_retained_draw_id(self):
        rows = []
        sources = (
            "XSKT_COM_VN",
            "MINH_CHINH",
            "MINH_NGOC_NET_VN",
            "VIETVUDANH_GITHUB",
        )
        for source in sources:
            for slot in ("DAY_13", "NIGHT_21"):
                item, candidate, body = capture(
                    source, "LOTTO_5_35", draw_id="01069",
                    draw_date="2026-12-15", slot=slot,
                )
                rows.append(parser.build_observation(item, candidate, body))

        selected, selected_invalid, metadata = parser.select_latest_raw_window(
            rows, [], {"observedDrawIdsByProduct": {}}
        )

        self.assertEqual([], selected_invalid)
        self.assertEqual(8, len(selected))
        self.assertEqual({"01069"}, {row.draw_id for row in selected})
        self.assertEqual(set(sources), {row.source for row in selected})
        self.assertEqual({"DAY_13", "NIGHT_21"}, {row.draw_slot for row in selected})
        self.assertEqual("LOTTO_5_35", {row.product_id for row in selected}.pop())
        self.assertEqual(1, metadata["rawDrawWindow"]["LOTTO_5_35"]["drawCount"])
        self.assertEqual("01069", metadata["rawDrawWindow"]["LOTTO_5_35"]["latestDrawId"])

    def test_161_true_window_must_start_at_latest_provider_observed_draw_id(self):
        true_ids = [str(value).zfill(5) for value in range(1000, 839, -1)]
        self.assertEqual(161, parser.contiguous_true_from_latest_observed("01000", true_ids))
        # A newer provider-observed ID that is not TRUE must block a stale run.
        self.assertEqual(0, parser.contiguous_true_from_latest_observed("01001", true_ids))
        self.assertEqual(1, parser.contiguous_true_from_latest_observed("01000", true_ids[::160]))
        self.assertEqual(0, parser.contiguous_true_from_latest_observed(None, true_ids))

    def test_staging_report_does_not_mark_stale_161_true_ids_ready(self):
        true_ids = [str(value).zfill(5) for value in range(1000, 839, -1)]
        audits = [
            parser.DrawAudit(
                product_id="LOTTO_5_35",
                draw_id=draw_id,
                draw_date="2026-12-15",
                draw_slot="DAY_13",
                status="TRUE",
                agreeing_sources=("MINH_CHINH", "XSKT_COM_VN"),
                dissenting_sources=(),
                unusable_sources=(),
                observed_sources=("MINH_CHINH", "XSKT_COM_VN"),
                result={"mainNumbers": ["1", "5", "10", "14", "35"], "specialNumber": "9"},
                evidence_record_ids_by_source={"MINH_CHINH": ("a" * 64,), "XSKT_COM_VN": ("b" * 64,)},
                detail="test TRUE",
            )
            for draw_id in true_ids
        ]
        with tempfile.TemporaryDirectory(prefix="lotosi-stale-window-") as temp:
            report = parser.write_staging(
                records=[],
                invalid=[],
                audits=audits,
                metadata={"observedDrawIdsByProduct": {"LOTTO_5_35": ["01001"]}},
                output_dir=Path(temp),
            )
        stream = report["streams"]["LOTTO_5_35"]
        self.assertEqual(161, stream["trueDrawCount"])
        self.assertEqual("01001", stream["latestObservedDrawId"])
        self.assertEqual("01000", stream["latestDueDrawId"])
        self.assertEqual("01000", stream["latestTrueDrawId"])
        self.assertEqual(161, stream["latestContiguousTrueDrawCount"])
        self.assertEqual(["01001"], stream["unclassifiedLatestObservedDrawIds"])
        self.assertFalse(stream["quorumWindowReady"])
        self.assertFalse(report["sourceQuorumWindowReady"])
        self.assertEqual(0, report["canonicalRowsCreated"])
        self.assertFalse(report["canonicalDatabaseReady"])
        self.assertFalse(report["dataPoolReady"])


    def test_rejected_newest_draw_id_also_blocks_stale_true_window(self):
        true_ids = [str(value).zfill(5) for value in range(1000, 839, -1)]
        audits = [
            parser.DrawAudit(
                product_id="LOTTO_5_35", draw_id=draw_id, draw_date="2026-12-15",
                draw_slot="DAY_13", status="TRUE",
                agreeing_sources=("MINH_CHINH", "XSKT_COM_VN"),
                dissenting_sources=(), unusable_sources=(),
                observed_sources=("MINH_CHINH", "XSKT_COM_VN"),
                result={"mainNumbers": ["1", "5", "10", "14", "35"], "specialNumber": "9"},
                evidence_record_ids_by_source={"MINH_CHINH": ("a" * 64,), "XSKT_COM_VN": ("b" * 64,)},
                detail="test TRUE",
            )
            for draw_id in true_ids
        ]
        rejected = [{
            "source": "XSKT_COM_VN", "product": "LOTTO_5_35",
            "drawId": "01001", "reason": "Malformed latest source card",
            "canonicalAdmission": False,
        }]
        with tempfile.TemporaryDirectory(prefix="lotosi-rejected-anchor-") as temp:
            report = parser.write_staging(
                records=[], invalid=rejected, audits=audits,
                metadata={"observedDrawIdsByProduct": {}}, output_dir=Path(temp),
            )
        stream = report["streams"]["LOTTO_5_35"]
        self.assertEqual("01001", stream["latestObservedDrawId"])
        self.assertEqual("01000", stream["latestDueDrawId"])
        self.assertEqual(161, stream["latestContiguousTrueDrawCount"])
        self.assertEqual(["01001"], stream["unclassifiedLatestObservedDrawIds"])
        self.assertFalse(stream["quorumWindowReady"])


    def test_raw_window_continuity_reports_complete_200_without_synthesizing_records(self):
        rows = []
        for value in range(1300, 1100, -1):
            item, candidate, body = capture(
                "XSKT_COM_VN", "MEGA_6_45", draw_id=str(value).zfill(5),
                draw_date="2026-12-15", slot="EVENING",
            )
            rows.append(parser.build_observation(item, candidate, body))

        selected, invalid, metadata = parser.select_latest_raw_window(rows, [], {})
        audit = metadata["rawDrawWindow"]["MEGA_6_45"]
        self.assertEqual(200, audit["drawCount"])
        self.assertEqual(200, audit["contiguousFromLatestDrawCount"])
        self.assertEqual([], audit["missingDrawIds"])
        self.assertTrue(audit["continuityReady"])
        self.assertEqual(200, len(selected))
        self.assertEqual([], invalid)

    def test_raw_window_continuity_reports_gap_without_fabricating_draw(self):
        rows = []
        for value in range(1300, 1099, -1):
            if value == 1200:
                continue
            item, candidate, body = capture(
                "XSKT_COM_VN", "MEGA_6_45", draw_id=str(value).zfill(5),
                draw_date="2026-12-15", slot="EVENING",
            )
            rows.append(parser.build_observation(item, candidate, body))

        selected, invalid, metadata = parser.select_latest_raw_window(rows, [], {})
        audit = metadata["rawDrawWindow"]["MEGA_6_45"]
        self.assertEqual(200, audit["drawCount"])
        self.assertEqual(100, audit["contiguousFromLatestDrawCount"])
        self.assertEqual(["01200"], audit["missingDrawIds"])
        self.assertFalse(audit["continuityReady"])
        self.assertEqual(200, len(selected))
        self.assertNotIn("01200", {row.draw_id for row in selected})
        self.assertEqual([], invalid)

    def test_raw_window_with_fewer_than_200_contiguous_ids_is_not_ready(self):
        rows = []
        for value in range(1300, 1101, -1):
            item, candidate, body = capture(
                "XSKT_COM_VN", "MEGA_6_45", draw_id=str(value).zfill(5),
                draw_date="2026-12-15", slot="EVENING",
            )
            rows.append(parser.build_observation(item, candidate, body))

        selected, invalid, metadata = parser.select_latest_raw_window(rows, [], {})
        audit = metadata["rawDrawWindow"]["MEGA_6_45"]
        self.assertEqual(199, audit["drawCount"])
        self.assertEqual(199, audit["contiguousFromLatestDrawCount"])
        self.assertEqual([], audit["missingDrawIds"])
        self.assertFalse(audit["continuityReady"])
        self.assertEqual(199, len(selected))
        self.assertEqual([], invalid)


if __name__ == "__main__":
    unittest.main(verbosity=2)
