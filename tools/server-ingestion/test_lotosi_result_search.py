from __future__ import annotations

import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from datetime import date, datetime, timezone

import lotosi_raw_lake as raw
import lotosi_server_parser as result_parser
from lotosi_result_search import (
    _capture_result_page,
    _load_parsed_ids,
    result_search_urls,
    search_result_pages,
)


class FakeResponse:
    def __init__(self, url: str, body: bytes, status: int = 200):
        self.url = url
        self.body = body
        self.status = status
        self.headers = {"Content-Type": "text/html; charset=utf-8"}

    def getcode(self):
        return self.status

    def geturl(self):
        return self.url

    def read(self, size=-1):
        return self.body if size < 0 else self.body[:size]

    def close(self):
        pass


class FakeOpener:
    def __init__(self, url: str, body: bytes, status: int = 200):
        self.url = url
        self.body = body
        self.status = status
        self.requested = []

    def open(self, request, timeout=None):
        self.requested.append(request.full_url)
        if request.full_url != self.url:
            raise AssertionError("Unexpected URL request: " + request.full_url)
        return FakeResponse(self.url, self.body, self.status)


def lotto_card(draw_id: str, time_label: str, numbers: tuple[str, ...]) -> str:
    balls = "".join('<span class="ball_lotto">' + value + "</span>" for value in numbers[:5])
    special = '<span class="ball_lotto_2">' + numbers[5] + "</span>"
    return (
        '<div class="result_wrap"><div class="title">Lotto 5/35</div>'
        '<div class="content_vl"><div class="ngay">'
        'Kết quả QSMT kỳ <a href="/xs-lotto-535-ket-qua-lotto-535-ngay-15-12-2026.html">'
        "#" + draw_id + "</a> ngày 15/12/2026 - Lúc " + time_label
        + '</div><div class="box_ketqua">' + balls + special
        + "</div></div></div>"
    )


class DirectResultSearchTests(unittest.TestCase):
    def test_direct_result_routes_are_product_and_source_scoped(self):
        day = date(2026, 12, 15)
        self.assertEqual(
            [
                "https://xskt.com.vn/xslotto-13h/ngay-15-12-2026",
                "https://xskt.com.vn/xslotto-21h/ngay-15-12-2026",
            ],
            result_search_urls("XSKT_COM_VN", "LOTTO_5_35", day),
        )
        self.assertEqual(
            ["https://xosominhngoc.net.vn/kqxs-lotto-535-ngay-15-12-2026"],
            result_search_urls("MINH_NGOC_NET_VN", "LOTTO_5_35", day),
        )
        self.assertEqual(
            ["https://www.minhchinh.com/xs-lotto-535-ket-qua-lotto-535-ngay-15-12-2026.html"],
            result_search_urls("MINH_CHINH", "LOTTO_5_35", day),
        )
        self.assertEqual(
            ["https://www.minhchinh.com/xs-mega-645-ket-qua-mega-645-ngay-15-12-2026.html"],
            result_search_urls("MINH_CHINH", "MEGA_6_45", day),
        )
        self.assertEqual(
            ["https://www.minhchinh.com/xs-power-655-ket-qua-power-655-ngay-15-12-2026.html"],
            result_search_urls("MINH_CHINH", "POWER_6_55", day),
        )
        self.assertEqual(
            ["https://www.minhchinh.com/xs-max-3d-ket-qua-max-3d-ngay-15-12-2026.html"],
            result_search_urls("MINH_CHINH", "MAX_3D", day),
        )
        self.assertEqual(
            ["https://www.minhchinh.com/xs-max3d-pro-ket-qua-max3d-pro-ngay-15-12-2026.html"],
            result_search_urls("MINH_CHINH", "MAX_3D_PRO", day),
        )
        with self.assertRaises(ValueError):
            result_search_urls("UNAPPROVED_SOURCE", "LOTTO_5_35", day)

    def test_xskt_lotto_uses_result_endpoint_slot_and_rejects_card_mismatch(self):
        url = "https://xskt.com.vn/xslotto-21h/ngay-15-12-2026"
        base = (
            '<html><body><div id="center-content"><div class="box-kq-toanquoc">'
            '<h1>XỔ SỐ LOTTO 5/35</h1></div>'
            '<div class="box-ketqua"><table class="result"><tbody>'
            '<tr><td class="kmt"><a href="/xslotto-21h/ngay-15-12-2026">Kỳ #01070</a></td></tr>'
            '<tr><td class="megaresult">05 07 26 28 35 02</td></tr>'
            '</tbody></table></div></div></body></html>'
        ).encode("utf-8")
        accepted_rejections = []
        accepted = result_parser.parse_xskt_page(
            base, url, "LOTTO_5_35", accepted_rejections
        )
        self.assertEqual(1, len(accepted))
        self.assertEqual("01070", accepted[0]["draw_id"])
        self.assertEqual("NIGHT_21", accepted[0]["draw_slot"])
        self.assertEqual([], accepted_rejections)

        mismatch = base.replace(b"</a></td>", b" 13h</a></td>")
        rejected = []
        self.assertEqual(
            [],
            result_parser.parse_xskt_page(mismatch, url, "LOTTO_5_35", rejected),
        )
        self.assertIn("session disagrees", rejected[0]["reason"])

    def test_min_chinh_shared_parent_keeps_each_product_title_bound_to_its_card(self):
        def lotto_block(draw_id, time_label, main, special):
            return (
                '<div class="title">Kết quả Lotto 5/35</div>'
                '<div class="content_vl"><div class="ngay">Kết quả QSMT kỳ #'
                + draw_id + ' ngày 15/12/2026 - Lúc ' + time_label
                + '</div><div class="box_ketqua">'
                + "".join('<span class="ball_lotto">' + value + '</span>' for value in main)
                + '<span class="ball_lotto_2">' + special + '</span>'
                + '</div></div>'
            )

        def power_block():
            return (
                '<div class="title">Kết quả Power 6/55</div>'
                '<div class="content_vl"><div class="ngay">Kết quả QSMT kỳ #1437 '
                'ngày 15/12/2026</div><div class="box_ketqua">'
                + "".join('<span class="ball_power">' + value + '</span>'
                          for value in ("04", "07", "12", "20", "34", "40"))
                + '<span class="ball_power2">39</span>'
                + '</div></div>'
            )

        html = (
            '<html><body><center>'
            + lotto_block("01070", "21:00", ("05", "07", "26", "28", "35"), "02")
            + lotto_block("01069", "13:00", ("01", "05", "10", "14", "35"), "09")
            + power_block()
            + '</center></body></html>'
        ).encode("utf-8")

        rejected = []
        lotto_rows = result_parser.parse_minh_chinh_page(html, "LOTTO_5_35", rejected)
        self.assertEqual(["01070", "01069"], [row["draw_id"] for row in lotto_rows])
        self.assertEqual(["NIGHT_21", "DAY_13"], [row["draw_slot"] for row in lotto_rows])
        self.assertEqual([], rejected)

        power_rows = result_parser.parse_minh_chinh_page(html, "POWER_6_55", rejected)
        self.assertEqual(["01437"], [row["draw_id"] for row in power_rows])
        self.assertEqual(
            ["4", "7", "12", "20", "34", "40"],
            power_rows[0]["result"]["mainNumbers"],
        )
        self.assertEqual("39", power_rows[0]["result"]["specialNumber"])
        self.assertEqual([], rejected)

    def test_min_chinh_single_dated_page_yields_both_real_lotto_sessions(self):
        url = result_search_urls("MINH_CHINH", "LOTTO_5_35", date(2026, 12, 15))[0]
        html = (
            "<html><body>"
            + lotto_card("01069", "13:00", ("01", "05", "10", "14", "35", "09"))
            + lotto_card("01070", "21:00", ("05", "07", "26", "28", "35", "02"))
            + "</body></html>"
        ).encode("utf-8")
        opener = FakeOpener(url, html)
        manifest = raw.empty_manifest()
        bodies = {}
        state, identities, rejected, error = _capture_result_page(
            "MINH_CHINH", "LOTTO_5_35", url, manifest, bodies,
            datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
            opener_factory=lambda _source: opener,
        )
        self.assertEqual("RESULTS_FOUND", state)
        self.assertEqual(
            [("LOTTO_5_35", "01069"), ("LOTTO_5_35", "01070")],
            identities,
        )
        self.assertEqual([], rejected)
        self.assertIsNone(error)
        self.assertEqual([url], opener.requested)
        self.assertEqual(1, len(manifest["captures"]))
        self.assertEqual("RESULT_SEARCH_PAGE", manifest["captures"][0]["role"])
        self.assertEqual("LOTTO_5_35", manifest["captures"][0]["product"])
        self.assertEqual(1, len(bodies))

    def test_explicit_no_result_404_is_not_misclassified_as_a_draw(self):
        url = result_search_urls("XSKT_COM_VN", "LOTTO_5_35", date(2026, 12, 14))[0]
        body = "<html><body>Không có kết quả nào được tìm thấy!</body></html>".encode("utf-8")
        opener = FakeOpener(url, body, status=404)
        manifest = raw.empty_manifest()
        bodies = {}
        state, identities, rejected, error = _capture_result_page(
            "XSKT_COM_VN", "LOTTO_5_35", url, manifest, bodies,
            datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
            opener_factory=lambda _source: opener,
        )
        self.assertEqual("NO_RESULT_ON_SEARCHED_DATE", state)
        self.assertEqual([], identities)
        self.assertEqual([], rejected)
        self.assertIsNone(error)
        self.assertEqual(1, len(manifest["captures"]))
        self.assertEqual("UNPARSED_HTTP_RESPONSE", manifest["captures"][0]["classification"])

    def test_persisted_true_receipt_skips_all_three_provider_requests_for_that_draw_date(self):
        manifest = raw.empty_manifest()
        bodies = {}
        receipt_audit = result_parser.DrawAudit(
            product_id="MEGA_6_45",
            draw_id="01600",
            draw_date="2026-12-15",
            draw_slot="EVENING",
            status="TRUE",
            agreeing_sources=("MINH_CHINH", "XSKT_COM_VN"),
            dissenting_sources=(),
            unusable_sources=(),
            observed_sources=("MINH_CHINH", "XSKT_COM_VN"),
            result={
                "mainNumbers": ["1", "5", "10", "14", "35", "45"],
                "specialNumber": None,
            },
            evidence_record_ids_by_source={
                "MINH_CHINH": ("a" * 64,),
                "XSKT_COM_VN": ("b" * 64,),
            },
            detail="persisted TRUE receipt test",
        )
        fingerprint = {
            "MINH_CHINH": ["a" * 64],
            "XSKT_COM_VN": ["b" * 64],
        }
        receipt_core = result_parser._receipt_core(
            receipt_audit, fingerprint, "2026-12-16T02:00:00Z"
        )
        manifest["verificationReceipts"] = {
            result_parser._audit_identity_key(receipt_audit): {
                **receipt_core,
                "receiptSha256": result_parser._json_sha256(receipt_core),
            }
        }
        requested = []

        def no_result(source, product, url, *_args, **_kwargs):
            requested.append((source, product, url))
            return "NO_RESULT_ON_SEARCHED_DATE", [], [], None

        with patch("lotosi_result_search._capture_result_page", side_effect=no_result):
            report = search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )

        yesterday_urls = {
            url for source in ("XSKT_COM_VN", "MINH_NGOC_NET_VN", "MINH_CHINH")
            for url in result_search_urls(source, "MEGA_6_45", date(2026, 12, 15))
        }
        requested_mega_yesterday = [
            item for item in requested
            if item[1] == "MEGA_6_45" and item[2] in yesterday_urls
        ]
        self.assertEqual([], requested_mega_yesterday)
        self.assertGreaterEqual(report["verifiedTruePagesSkipped"], 3)

    def test_explicit_no_result_200_pages_are_completed_search_not_draws(self):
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
            with self.subTest(source=source, product=product):
                opener = FakeOpener(url, html.encode("utf-8"))
                manifest = raw.empty_manifest()
                bodies = {}
                state, identities, rejected, error = _capture_result_page(
                    source, product, url, manifest, bodies,
                    datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                    opener_factory=lambda _source, opener=opener: opener,
                )
                self.assertEqual("NO_RESULT_ON_SEARCHED_DATE", state)
                self.assertEqual([], identities)
                self.assertEqual([], rejected)
                self.assertIsNone(error)
                self.assertEqual(1, len(manifest["captures"]))
                self.assertEqual("UNPARSED_RESULT_SEARCH_PAGE", manifest["captures"][0]["classification"])

    def test_unknown_http_200_html_without_results_does_not_advance_as_no_result(self):
        source = "MINH_NGOC_NET_VN"
        url = result_search_urls(source, "LOTTO_5_35", date(2026, 12, 16))[0]
        opener = FakeOpener(url, b"<html><body><div>Unexpected generic shell</div></body></html>")
        manifest = raw.empty_manifest()
        bodies = {}
        state, identities, rejected, error = _capture_result_page(
            source, "LOTTO_5_35", url, manifest, bodies,
            datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
            opener_factory=lambda _source: opener,
        )
        self.assertEqual("PAGE_REJECTED", state)
        self.assertEqual([], identities)
        self.assertEqual([], rejected)
        self.assertIn("did not contain a recognized no-result marker", error)

    def test_lotto_no_result_is_cached_same_day_then_retried_for_yesterday_next_day(self):
        manifest = raw.empty_manifest()
        bodies = {}
        requests = []
        no_result_body = (
            "<html><body>Không có kết quả nào được tìm thấy!</body></html>"
        ).encode("utf-8")

        def dated_lotto_url(source, product, day):
            if source != "XSKT_COM_VN" or product != "LOTTO_5_35":
                return []
            return [
                "https://xskt.com.vn/xslotto-13h/ngay-"
                + f"{day.day}-{day.month}-{day.year}"
            ]

        def capture_no_result(source, product, url, current_manifest, current_bodies, now, *_args, **_kwargs):
            requests.append((source, product, url))
            body_sha = raw.digest(no_result_body)
            body_path = "raw/" + source + "/" + product + "/" + body_sha + ".body"
            current_bodies[body_path] = no_result_body
            current_manifest.setdefault("captures", []).append({
                "captureId": "delayed-no-result:" + body_sha + ":" + str(len(requests)),
                "source": source,
                "product": product,
                "role": "RESULT_SEARCH_PAGE",
                "classification": "UNPARSED_HTTP_RESPONSE",
                "requestedUrl": url,
                "httpStatus": 404,
                "retrievedAtUtc": raw.iso(now),
                "bodyBytes": len(no_result_body),
                "sha256": body_sha,
                "bodyPath": body_path,
            })
            return "NO_RESULT_ON_SEARCHED_DATE", [], [], None

        with patch(
            "lotosi_result_search.result_search_urls",
            side_effect=dated_lotto_url,
        ), patch(
            "lotosi_result_search._capture_result_page",
            side_effect=capture_no_result,
        ):
            first_run = search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 21, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )
            self.assertEqual(3, first_run["pagesRequested"])
            self.assertEqual(3, len(requests))

            # A second execution on the same Vietnam calendar day must reuse
            # the current/yesterday explicit no-result captures. The independent
            # backfill cursor may still request exactly one older date.
            same_day_run = search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 21, 10, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )
            self.assertEqual(1, same_day_run["pagesRequested"])
            self.assertEqual(4, len(requests))
            same_day_urls = [item[2] for item in requests]
            self.assertEqual(
                1,
                same_day_urls.count("https://xskt.com.vn/xslotto-13h/ngay-21-12-2026"),
            )
            self.assertEqual(
                1,
                same_day_urls.count("https://xskt.com.vn/xslotto-13h/ngay-20-12-2026"),
            )

            # On the next Vietnam day, the former "yesterday" URL is queried
            # again so a result published late on 21/12 is not stuck as PENDING.
            next_day_run = search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 22, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )

        self.assertEqual(3, next_day_run["pagesRequested"])
        self.assertEqual(7, len(requests))
        requested_urls = [item[2] for item in requests]
        self.assertEqual(
            2,
            requested_urls.count("https://xskt.com.vn/xslotto-13h/ngay-21-12-2026"),
        )
        self.assertIn(
            "https://xskt.com.vn/xslotto-13h/ngay-22-12-2026",
            requested_urls,
        )

    def test_current_date_is_refreshed_on_every_run_separately_from_backfill(self):
        manifest = raw.empty_manifest()
        bodies = {}
        current_url = "https://xskt.com.vn/xsmega645/ngay-16-12-2026"
        with patch(
            "lotosi_result_search._capture_result_page",
            return_value=("NO_RESULT_ON_SEARCHED_DATE", [], [], None),
        ) as fetch:
            for _ in range(2):
                search_result_pages(
                    manifest,
                    bodies,
                    now=datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                    max_dates_per_stream=1,
                    sleep_seconds=0,
                )
        requested_urls = [call.args[2] for call in fetch.call_args_list]
        self.assertEqual(2, requested_urls.count(current_url))
        checkpoint = manifest["resultSearch"]["cursors"]["XSKT_COM_VN::MEGA_6_45"]
        self.assertEqual("2026-12-16", checkpoint["lastCurrentDateChecked"])
        self.assertEqual("2026-12-12", checkpoint["nextDate"])

    def test_blocked_current_date_is_retried_without_moving_backfill_cursor(self):
        manifest = raw.empty_manifest()
        bodies = {}
        with patch(
            "lotosi_result_search._capture_result_page",
            return_value=("FETCH_FAILED", [], [], "TimeoutError"),
        ):
            search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )
        for checkpoint in manifest["resultSearch"]["cursors"].values():
            self.assertEqual("2026-12-16", checkpoint["lastCurrentDateChecked"])
            self.assertEqual("2026-12-14", checkpoint["nextDate"])
            self.assertEqual("PAUSED_PROVIDER_RESPONSE", checkpoint["state"])

    def test_rejected_backfill_result_card_keeps_that_date_pending(self):
        manifest = raw.empty_manifest()
        bodies = {}
        with patch(
            "lotosi_result_search._capture_result_page",
            return_value=("PAGE_REJECTED", [], [], None),
        ):
            search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )
        for checkpoint in manifest["resultSearch"]["cursors"].values():
            self.assertEqual("2026-12-16", checkpoint["lastCurrentDateChecked"])
            self.assertEqual("2026-12-14", checkpoint["nextDate"])
            self.assertEqual("PAUSED_PROVIDER_RESPONSE", checkpoint["state"])

    def test_search_maintains_15_independent_source_product_cursors(self):
        manifest = raw.empty_manifest()
        bodies = {}
        with patch(
            "lotosi_result_search._capture_result_page",
            return_value=("NO_RESULT_ON_SEARCHED_DATE", [], [], None),
        ):
            search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )
        cursors = manifest["resultSearch"]["cursors"]
        self.assertEqual(15, len(cursors))
        self.assertNotIn("MINH_CHINH::ALL_PRODUCTS", cursors)
        for source in ("XSKT_COM_VN", "MINH_NGOC_NET_VN", "MINH_CHINH"):
            for product in (
                "MEGA_6_45", "POWER_6_55", "MAX_3D", "MAX_3D_PRO", "LOTTO_5_35"
            ):
                with self.subTest(source=source, product=product):
                    self.assertIn(source + "::" + product, cursors)

    def test_parsed_result_cards_from_index_and_result_pages_contribute_to_collection(self):
        manifest = raw.empty_manifest()
        index_capture = {
            "captureId": "index-capture",
            "source": "XSKT_COM_VN",
            "product": "MEGA_6_45",
            "role": "DISCOVERY_INDEX",
            "httpStatus": 200,
            "bodyPath": "raw/index.body",
            "finalUrl": "https://xskt.com.vn/xsmega645",
        }
        result_capture = {
            "captureId": "result-capture",
            "source": "XSKT_COM_VN",
            "product": "MEGA_6_45",
            "role": "RESULT_SEARCH_PAGE",
            "httpStatus": 200,
            "bodyPath": "raw/result.body",
            "finalUrl": "https://xskt.com.vn/xsmega645/ngay-15-12-2026",
        }
        manifest["captures"] = [index_capture, result_capture]
        bodies = {
            "raw/index.body": b"<html>index result cards</html>",
            "raw/result.body": b"<html>dated result card</html>",
        }

        def candidates_for_role(source, product, role, body, url, rejected):
            self.assertEqual("XSKT_COM_VN", source)
            self.assertEqual("MEGA_6_45", product)
            draw_id = "01600" if role == "DISCOVERY_INDEX" else "01601"
            return [{
                "product_id": product,
                "draw_id": draw_id,
                "draw_date": "2026-12-13" if role == "DISCOVERY_INDEX" else "2026-12-15",
                "draw_slot": "EVENING",
                "result": {"mainNumbers": ["1", "2", "3", "4", "5", "6"], "specialNumber": None},
            }]

        with patch("lotosi_result_search.result_parser.parse_capture", side_effect=candidates_for_role), patch(
            "lotosi_result_search.result_parser.build_observation", return_value=object()
        ):
            parsed, rejected = _load_parsed_ids(manifest, bodies)

        self.assertEqual({"01600", "01601"}, parsed["XSKT_COM_VN"]["MEGA_6_45"])
        self.assertEqual(set(), rejected["XSKT_COM_VN"]["MEGA_6_45"])

    def test_link_only_draw_labels_do_not_contribute_to_raw_draw_collection(self):
        manifest = raw.empty_manifest()
        manifest["historyCrawl"] = {
            "XSKT_COM_VN::MEGA_6_45": {
                "source": "XSKT_COM_VN",
                "product": "MEGA_6_45",
                "linkedNaturalDrawIdCandidates": ["99999", "99998"],
            }
        }
        parsed, rejected = _load_parsed_ids(manifest, {})
        self.assertEqual(set(), parsed["XSKT_COM_VN"]["MEGA_6_45"])
        self.assertEqual(set(), rejected["XSKT_COM_VN"]["MEGA_6_45"])

    def test_200_raw_draw_collection_window_has_no_continuity_readiness_gate(self):
        products = ("MEGA_6_45", "POWER_6_55", "MAX_3D", "MAX_3D_PRO", "LOTTO_5_35")
        sources = ("XSKT_COM_VN", "MINH_NGOC_NET_VN", "MINH_CHINH")
        parsed = {source: {product: set() for product in products} for source in sources}
        rejected = {source: {product: set() for product in products} for source in sources}
        ids = {str(value).zfill(5) for value in range(1000, 800, -1)}
        ids.remove("00920")
        ids.add("00799")  # 200 distinct observed draw IDs, with a gap in the sequence.
        parsed["XSKT_COM_VN"]["MEGA_6_45"] = ids

        with patch("lotosi_result_search._load_parsed_ids", return_value=(parsed, rejected)), patch(
            "lotosi_result_search._capture_result_page",
            return_value=("NO_RESULT_ON_SEARCHED_DATE", [], [], None),
        ):
            report = search_result_pages(
                raw.empty_manifest(),
                {},
                now=datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )

        key = "XSKT_COM_VN::MEGA_6_45"
        stream = report["streams"][key]
        collection = report["sourceProductCollection"][key]
        self.assertEqual(200, stream["uniqueDrawIdsCollected"])
        self.assertEqual(200, collection["uniqueDrawIdsCollected"])
        self.assertEqual(200, collection["rawDrawWindowLimit"])
        self.assertEqual(0, stream["remainingDrawIdsInWindow"])
        self.assertEqual(0, stream["datesSearchedThisRun"])
        self.assertEqual("RAW_COLLECTION_WINDOW_FILLED", stream["state"])
        self.assertNotIn("targetReached", stream)
        self.assertNotIn("latestContiguousParsedDrawIds", stream)

    def test_unparseable_recent_result_page_blocks_historical_cursor_advance(self):
        manifest = raw.empty_manifest()
        bodies = {}
        with patch(
            "lotosi_result_search._capture_result_page",
            return_value=("PAGE_REJECTED", [], [], "Unexpected HTML structure"),
        ):
            report = search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )
        for key, checkpoint in manifest["resultSearch"]["cursors"].items():
            self.assertEqual("2026-12-16", checkpoint["lastCurrentDateChecked"])
            self.assertEqual("2026-12-14", checkpoint["nextDate"])
            self.assertEqual("PAUSED_PROVIDER_RESPONSE", checkpoint["state"])
            self.assertEqual(0, checkpoint["datesSearched"])
            self.assertEqual(0, report["streams"][key]["datesSearchedThisRun"])

    def test_blocked_current_provider_response_keeps_backfill_cursor(self):
        manifest = raw.empty_manifest()
        bodies = {}
        with patch(
            "lotosi_result_search._capture_result_page",
            return_value=("FETCH_FAILED", [], [], "TimeoutError"),
        ):
            search_result_pages(
                manifest,
                bodies,
                now=datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
                max_dates_per_stream=1,
                sleep_seconds=0,
            )
        cursors = manifest["resultSearch"]["cursors"]
        self.assertTrue(cursors)
        for checkpoint in cursors.values():
            self.assertEqual("2026-12-16", checkpoint["lastCurrentDateChecked"])
            self.assertEqual("2026-12-14", checkpoint["nextDate"])
            self.assertEqual("PAUSED_PROVIDER_RESPONSE", checkpoint["state"])
            self.assertNotIn("lastSearchedDate", checkpoint)

    def test_anchor_urls_inside_result_html_are_not_requested(self):
        url = result_search_urls("MINH_CHINH", "LOTTO_5_35", date(2026, 12, 15))[0]
        html = (
            "<html><body>"
            + lotto_card("01070", "21:00", ("05", "07", "26", "28", "35", "02"))
            + '<a href="https://www.minhchinh.com/xs-lotto-535-ket-qua-lotto-535-ngay-14-12-2026.html">Kỳ trước</a>'
            + "</body></html>"
        ).encode("utf-8")
        opener = FakeOpener(url, html)
        manifest = raw.empty_manifest()
        bodies = {}
        state, identities, _, _ = _capture_result_page(
            "MINH_CHINH", "LOTTO_5_35", url, manifest, bodies,
            datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc),
            opener_factory=lambda _source: opener,
        )
        self.assertEqual("RESULTS_FOUND", state)
        self.assertEqual([("LOTTO_5_35", "01070")], identities)
        self.assertEqual(1, len(opener.requested))
        self.assertEqual(url, opener.requested[0])


    def test_date_backfill_cursor_survives_raw_archive_round_trip(self):
        now = datetime(2026, 12, 16, 2, 0, tzinfo=timezone.utc)
        manifest, bodies = raw.empty_manifest(), {}
        first_requests = []

        def no_result(source, product, url, *_args, **_kwargs):
            first_requests.append((source, product, url))
            return "NO_RESULT_ON_SEARCHED_DATE", [], [], None

        with patch(
            "lotosi_result_search._capture_result_page",
            side_effect=no_result,
        ):
            search_result_pages(
                manifest,
                bodies,
                now=now,
                max_dates_per_stream=1,
                sleep_seconds=0,
            )

        key = "XSKT_COM_VN::MEGA_6_45"
        checkpoint = manifest["resultSearch"]["cursors"][key]
        self.assertEqual("2026-12-13", checkpoint["nextDate"])
        self.assertEqual(
            [
                "https://xskt.com.vn/xsmega645/ngay-15-12-2026",
                "https://xskt.com.vn/xsmega645/ngay-16-12-2026",
                "https://xskt.com.vn/xsmega645/ngay-14-12-2026",
            ],
            [url for source, product, url in first_requests
             if source == "XSKT_COM_VN" and product == "MEGA_6_45"],
        )

        with tempfile.TemporaryDirectory(prefix="lotosi-cursor-resume-") as temp:
            archive, _, _ = raw.write_bundle(
                manifest,
                bodies,
                Path(temp),
                {"workflow": "cursor-resume-regression", "canonicalRowsCreated": 0},
            )
            restored_manifest, restored_bodies = raw.load_archive(archive)

        restored_checkpoint = restored_manifest["resultSearch"]["cursors"][key]
        self.assertEqual("2026-12-13", restored_checkpoint["nextDate"])

        second_requests = []

        def no_result_after_restore(source, product, url, *_args, **_kwargs):
            second_requests.append((source, product, url))
            return "NO_RESULT_ON_SEARCHED_DATE", [], [], None

        with patch(
            "lotosi_result_search._capture_result_page",
            side_effect=no_result_after_restore,
        ):
            search_result_pages(
                restored_manifest,
                restored_bodies,
                now=now,
                max_dates_per_stream=1,
                sleep_seconds=0,
            )

        self.assertEqual(
            [
                "https://xskt.com.vn/xsmega645/ngay-15-12-2026",
                "https://xskt.com.vn/xsmega645/ngay-16-12-2026",
                "https://xskt.com.vn/xsmega645/ngay-13-12-2026",
            ],
            [url for source, product, url in second_requests
             if source == "XSKT_COM_VN" and product == "MEGA_6_45"],
        )
        self.assertEqual(
            "2026-12-12",
            restored_manifest["resultSearch"]["cursors"][key]["nextDate"],
        )



if __name__ == "__main__":
    unittest.main(verbosity=2)
