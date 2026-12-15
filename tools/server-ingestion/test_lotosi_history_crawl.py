from __future__ import annotations

import hashlib
import unittest
from datetime import datetime, timedelta, timezone

import lotosi_raw_lake as raw
from lotosi_history_crawl import (
    crawl_observed_history,
    extract_observed_draw_ids,
    extract_observed_draw_references,
    extract_observed_history_links,
    latest_contiguous_draw_count,
    validate_observed_history_url,
)


class FakeResponse:
    def __init__(self, url: str, body: bytes, status: int = 200):
        self.url = url
        self.body = body
        self.status = status
        self.headers = {"Content-Type": "text/html; charset=utf-8", "ETag": '"history-v1"'}

    def getcode(self):
        return self.status

    def geturl(self):
        return self.url

    def read(self, size=-1):
        return self.body if size < 0 else self.body[:size]

    def close(self):
        pass


class FakeOpener:
    def __init__(self, pages):
        self.pages = pages
        self.requested = []

    def open(self, request, timeout=None):
        url = request.full_url
        self.requested.append(url)
        if url not in self.pages:
            raise AssertionError(f"Unexpected URL fetch: {url}")
        return FakeResponse(url, self.pages[url])


def empty_manifest():
    return raw.empty_manifest() if hasattr(raw, "empty_manifest") else raw.initial_manifest()


def anchor(url: str, label: str) -> str:
    return f'<a href="{url}">{label}</a>'


class HistoryFrontierTests(unittest.TestCase):
    def test_xskt_extracts_200_observed_links_and_contiguous_natural_ids(self):
        anchors = []
        start = datetime(2025, 1, 1)
        for index, draw_id in enumerate(range(1601, 1401, -1)):
            day = start + timedelta(days=index * 2)
            anchors.append(anchor(
                f"/xsmega645/ngay-{day.day}-{day.month}-{day.year}",
                f"#{draw_id:05d}"
            ))
        html = "<html><body>" + "".join(anchors) + "</body></html>"
        url = "https://xskt.com.vn/xsmega645/200-ngay"
        links = extract_observed_history_links("XSKT_COM_VN", "MEGA_6_45", url, html)
        ids = extract_observed_draw_ids("XSKT_COM_VN", "MEGA_6_45", url, html)
        self.assertEqual(200, len(links))
        self.assertEqual(200, len(ids))
        self.assertEqual(200, latest_contiguous_draw_count(ids))
        self.assertEqual("01402", ids[0])
        self.assertEqual("01601", ids[-1])

    def test_minh_ngoc_extracts_draw_id_without_absorbing_adjacent_date_digits(self):
        html = """<html><body>
        <article class="vk vk-niemyet vkt-mega">
          <header><a href="/kqxs-mega-645-ngay-13-12-2026">Kỳ vé #01601</a></header>
          <section><ol>
            <li><a href="/kqxs-mega-645-ngay-11-12-2026"><span>Kỳ #01600<small>11/12/2026</small></span></a></li>
            <li><a href="/kqxs-mega-645-ngay-09-12-2026"><span>Kỳ #01599<small>09/12/2026</small></span></a></li>
          </ol></section>
          <nav class="vk-ky"><a rel="prev" href="/kqxs-mega-645-ngay-11-12-2026">Kỳ trước ‹ Kỳ #01600</a></nav>
        </article></body></html>"""
        url = "https://xosominhngoc.net.vn/kqxs-mega-645"
        links = extract_observed_history_links("MINH_NGOC_NET_VN", "MEGA_6_45", url, html)
        ids = extract_observed_draw_ids("MINH_NGOC_NET_VN", "MEGA_6_45", url, html)
        self.assertEqual(3, len(links))
        self.assertEqual(["01599", "01600", "01601"], ids)
        self.assertEqual(3, latest_contiguous_draw_count(ids))

    def test_minh_chinh_groups_two_lotto_sessions_under_one_observed_day_url(self):
        day_url = "/xs-lotto-535-ket-qua-lotto-535-ngay-14-12-2026.html"
        html = f"""<html><body>
          <table class="table-mini-result"><tbody>
            <tr><td>{anchor(day_url, '14/12/26 21h')}</td></tr>
            <tr><td>{anchor(day_url, '14/12/26 13h')}</td></tr>
          </tbody></table>
        </body></html>"""
        url = "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html"
        links = extract_observed_history_links("MINH_CHINH", "LOTTO_5_35", url, html)
        self.assertEqual(1, len(links))
        self.assertEqual(["DAY_13", "NIGHT_21"], sorted(links[0]["slots"]))
        self.assertEqual(["2026-12-14"], links[0]["dates"])
        self.assertEqual([], links[0]["drawIds"])

    def test_minh_chinh_result_anchor_title_preserves_draw_date_and_session(self):
        day_url = "/xs-lotto-535-ket-qua-lotto-535-ngay-15-12-2026.html"
        linked = anchor(day_url, "#1069").replace(
            "<a ",
            '<a title="Kết quả xổ số Lotto 5/35 ngày 15/12/2026 - Lúc 13:00" ',
        )
        html = f"""<html><body>
          <div class="content_vl"><div class="ngay">
            Kết quả QSMT kỳ {linked} ngày 15/12/2026 - Lúc 13:00
          </div></div>
        </body></html>"""
        url = "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html"
        links = extract_observed_history_links("MINH_CHINH", "LOTTO_5_35", url, html)
        self.assertEqual(1, len(links))
        self.assertEqual(["01069"], links[0]["drawIds"])
        self.assertEqual(
            [{"drawId": "01069", "date": "2026-12-15", "slot": "DAY_13"}],
            links[0]["drawReferences"],
        )
        refs = extract_observed_draw_references("MINH_CHINH", "LOTTO_5_35", url, html)
        self.assertEqual("UNVERIFIED_PROVIDER_LINK_LABELS", refs[0]["identityStatus"])

    def test_minh_chinh_result_card_extracts_draw_id_not_from_date_table(self):
        html = """<html><body>
          <div class="content_vl"><div class="ngay">
            Kết quả QSMT kỳ <a href="/xs-lotto-535-ket-qua-lotto-535-ngay-15-12-2026.html">#1070</a>
            ngày 15/12/2026 - Lúc 21:00
          </div></div>
          <table class="table-mini-result"><tr><td><a href="/xs-lotto-535-ket-qua-lotto-535-ngay-14-12-2026.html">14/12/26 21h</a></td></tr></table>
        </body></html>"""
        url = "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html"
        ids = extract_observed_draw_ids("MINH_CHINH", "LOTTO_5_35", url, html)
        self.assertEqual(["01070"], ids)

    def test_rejects_cross_source_wrong_product_and_synthesized_query_urls(self):
        with self.assertRaises(ValueError):
            validate_observed_history_url(
                "XSKT_COM_VN", "MEGA_6_45", "https://xskt.com.vn/xsmega645/200-ngay",
                "https://minhchinh.com/kqxs-mega-645-ngay-11-12-2026"
            )
        with self.assertRaises(ValueError):
            validate_observed_history_url(
                "XSKT_COM_VN", "MEGA_6_45", "https://xskt.com.vn/xsmega645/200-ngay",
                "/xspower/ngay-11-12-2026"
            )
        with self.assertRaises(ValueError):
            validate_observed_history_url(
                "MINH_NGOC_NET_VN", "MEGA_6_45", "https://xosominhngoc.net.vn/kqxs-mega-645",
                "/kqxs-mega-645-ngay-11-12-2026?draw=guessed"
            )

    def test_http_200_challenge_page_produces_no_draw_ids_or_history_links(self):
        html = """<html><head><title>Đang kiểm tra truy cập...</title></head>
        <body><p>Hệ thống đang xử lý truy cập. Phát hiện nhiều truy cập cùng lúc.</p></body></html>"""
        url = "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html"
        self.assertEqual([], extract_observed_draw_ids("MINH_CHINH", "LOTTO_5_35", url, html))
        self.assertEqual([], extract_observed_history_links("MINH_CHINH", "LOTTO_5_35", url, html))

    def test_crawler_appends_observed_html_as_unparsed_and_persists_pending_frontier(self):
        manifest = empty_manifest()
        bodies = {}
        index_url = "https://xosominhngoc.net.vn/kqxs-mega-645"
        index_html = ("<html><body><article class='vk vk-niemyet vkt-mega'>"
            + anchor("/kqxs-mega-645-ngay-13-12-2026", "Kỳ vé #01601")
            + anchor("/kqxs-mega-645-ngay-11-12-2026", "Kỳ #01600 11/12/2026 03 08 09 13 15 38")
            + "</article></body></html>").encode()
        index_sha = hashlib.sha256(index_html).hexdigest()
        index_body_path = f"raw/MINH_NGOC_NET_VN/MEGA_6_45/{index_sha}.body"
        bodies[index_body_path] = index_html
        manifest["captures"].append({
            "captureId": "index-test",
            "source": "MINH_NGOC_NET_VN",
            "product": "MEGA_6_45",
            "role": "DISCOVERY_INDEX",
            "classification": "UNPARSED_DISCOVERY_INDEX",
            "parserStatus": "NOT_APPLIED",
            "quorumStatus": "NOT_EVALUATED",
            "canonicalAdmission": False,
            "requestedUrl": index_url,
            "finalUrl": index_url,
            "httpStatus": 200,
            "bodyPath": index_body_path,
            "sha256": index_sha,
        })
        page_13 = "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-13-12-2026"
        page_11 = "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-11-12-2026"
        detail_13 = ("<html><body><article class='vk vk-niemyet vkt-mega'>"
            + anchor("/kqxs-mega-645-ngay-13-12-2026", "Kỳ vé #01601")
            + "<nav class='vk-ky'>" + anchor("/kqxs-mega-645-ngay-11-12-2026", "Kỳ trước ‹ Kỳ #01600") + "</nav>"
            + "</article></body></html>").encode()
        detail_11 = ("<html><body><article class='vk vk-niemyet vkt-mega'>"
            + anchor("/kqxs-mega-645-ngay-11-12-2026", "Kỳ vé #01600")
            + "</article></body></html>").encode()
        opener = FakeOpener({page_13: detail_13, page_11: detail_11})
        totals = crawl_observed_history(
            manifest, bodies,
            opener_factory=lambda _source: opener,
            now=datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc),
            per_stream_budget=1,
        )
        history = [x for x in manifest["captures"] if x.get("role") == "OBSERVED_HISTORY_PAGE"]
        self.assertEqual(1, len(history))
        self.assertEqual("UNPARSED_OBSERVED_HISTORY_PAGE", history[0]["classification"])
        self.assertFalse(history[0]["canonicalAdmission"])
        self.assertEqual("NOT_APPLIED", history[0]["parserStatus"])
        self.assertEqual(1, totals["pagesFetched"])
        checkpoint = manifest["historyCrawl"]["MINH_NGOC_NET_VN::MEGA_6_45"]
        self.assertEqual(2, checkpoint["latestContiguousLinkedDrawIdCandidates"])
        self.assertEqual(1, len(checkpoint["pendingUrls"]))
        self.assertEqual("CONTINUING_OBSERVED_LINKS", checkpoint["status"])
        self.assertEqual(0, manifest["historyCrawlRun"]["canonicalRowsCreated"])

    def test_http_200_access_challenge_is_retained_raw_and_pending_for_retry(self):
        manifest = empty_manifest()
        bodies = {}
        index_url = "https://xosominhngoc.net.vn/kqxs-mega-645"
        index_html = ("<html><body><article class='vk vk-niemyet vkt-mega'>"
            + anchor("/kqxs-mega-645-ngay-13-12-2026", "Kỳ vé #01601")
            + "</article></body></html>").encode()
        index_sha = hashlib.sha256(index_html).hexdigest()
        index_path = f"raw/MINH_NGOC_NET_VN/MEGA_6_45/{index_sha}.body"
        bodies[index_path] = index_html
        manifest["captures"].append({
            "captureId": "index-challenge-test", "source": "MINH_NGOC_NET_VN",
            "product": "MEGA_6_45", "role": "DISCOVERY_INDEX",
            "classification": "UNPARSED_DISCOVERY_INDEX", "parserStatus": "NOT_APPLIED",
            "quorumStatus": "NOT_EVALUATED", "canonicalAdmission": False,
            "requestedUrl": index_url, "finalUrl": index_url, "httpStatus": 200,
            "bodyPath": index_path, "sha256": index_sha,
        })
        target = "https://xosominhngoc.net.vn/kqxs-mega-645-ngay-13-12-2026"
        challenge = ("<html><head><title>Đang kiểm tra truy cập...</title></head><body>"
            "<article class='vk vk-niemyet vkt-mega'>"
            "<a href='/kqxs-mega-645-ngay-15-12-2026'>Kỳ vé #09999</a>"
            "</article><p>Phát hiện nhiều truy cập cùng lúc.</p></body></html>").encode()
        opener = FakeOpener({target: challenge})
        totals = crawl_observed_history(
            manifest, bodies, opener_factory=lambda _source: opener,
            now=datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc), per_stream_budget=1,
        )
        history = [row for row in manifest["captures"] if row.get("role") == "OBSERVED_HISTORY_PAGE"]
        self.assertEqual(1, len(history))
        self.assertEqual("UNPARSED_HTTP_RESPONSE", history[0]["classification"])
        self.assertFalse(history[0]["canonicalAdmission"])
        self.assertEqual(1, totals["pagesFetched"])
        checkpoint = manifest["historyPageCheckpoints"][hashlib.sha256(target.encode()).hexdigest()]
        self.assertEqual("HTTP_200_ACCESS_CHALLENGE_RAW_ONLY", checkpoint["lastState"])
        self.assertIn(target, manifest["historyCrawl"]["MINH_NGOC_NET_VN::MEGA_6_45"]["pendingUrls"])

        # A later run must not parse the retained challenge HTML, even when it
        # contains markup that imitates a provider result card.
        retry = crawl_observed_history(
            manifest, bodies, opener_factory=lambda _source: opener,
            now=datetime(2026, 12, 15, 11, 0, tzinfo=timezone.utc), per_stream_budget=1,
        )
        retry_checkpoint = manifest["historyCrawl"]["MINH_NGOC_NET_VN::MEGA_6_45"]
        self.assertEqual(1, retry["skippedCooldown"])
        self.assertNotIn("09999", retry_checkpoint["linkedNaturalDrawIdCandidates"])
        self.assertIn(target, retry_checkpoint["pendingUrls"])

    def test_contiguous_count_stops_at_first_gap(self):
        self.assertEqual(2, latest_contiguous_draw_count({"01070", "01069", "01067", "01066"}))
        self.assertEqual(0, latest_contiguous_draw_count(set()))


if __name__ == "__main__":
    unittest.main(verbosity=2)
