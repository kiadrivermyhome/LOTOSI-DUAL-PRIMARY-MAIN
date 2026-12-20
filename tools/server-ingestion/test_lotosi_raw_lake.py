from __future__ import annotations
import json
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from datetime import datetime, timezone
from pathlib import Path
import lotosi_raw_lake as lake


class FakeResponse:
    def __init__(self, status=200, body=b"<html>raw</html>", headers=None, url=None):
        self.status = status
        self.body = body
        self.headers = headers or {"Content-Type": "text/html", "ETag": '"v1"'}
        self.url = url or lake.TARGETS[0]["url"]
    def getcode(self): return self.status
    def geturl(self): return self.url
    def read(self, size=-1): return self.body if size < 0 else self.body[:size]
    def close(self): pass


class FakeOpener:
    def __init__(self, response=None, error=None):
        self.response, self.error, self.request = response, error, None
    def open(self, request, timeout=None):
        self.request = request
        if self.error:
            raise self.error
        return self.response


class RawLakeTests(unittest.TestCase):
    def test_source_commit_prefers_exact_custom_pr_head_over_github_merge_sha(self):
        with patch.dict(
            "os.environ",
            {"GITHUB_SHA": "merge-ref-sha", "LOTOSI_SOURCE_COMMIT_SHA": "pr-head-sha"},
            clear=True,
        ):
            self.assertEqual("pr-head-sha", lake.source_commit_sha())
        with patch.dict(
            "os.environ",
            {"GITHUB_SHA": "merge-ref-sha"},
            clear=True,
        ):
            self.assertEqual("merge-ref-sha", lake.source_commit_sha())

    def test_min_chinh_lotto_target_uses_the_live_verified_url_path(self):
        target = next(x for x in lake.TARGETS
                      if x["source"] == "MINH_CHINH" and x["product"] == "LOTTO_5_35")
        self.assertEqual(
            target["url"],
            "https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-535.html",
        )
        self.assertNotIn("lotto-5-35.html", target["url"])

    def test_fifteen_html_targets_and_five_vietvudanh_datasets_cover_four_sources(self):
        self.assertEqual(len(lake.TARGETS), 15)
        self.assertEqual({x["source"] for x in lake.TARGETS},
                         {"XSKT_COM_VN", "MINH_NGOC_NET_VN", "MINH_CHINH"})
        self.assertEqual(len(lake.VIETVUDANH_TARGETS), 5)
        self.assertEqual(
            {x["source"] for x in lake.VIETVUDANH_TARGETS},
            {"VIETVUDANH_GITHUB"},
        )
        expected_products = {
            "MEGA_6_45", "POWER_6_55", "MAX_3D", "MAX_3D_PRO", "LOTTO_5_35"
        }
        self.assertEqual({x["product"] for x in lake.TARGETS}, expected_products)
        self.assertEqual({x["product"] for x in lake.VIETVUDANH_TARGETS}, expected_products)
        for target in lake.TARGETS:
            lake.validate_target(target)
        for target in lake.VIETVUDANH_TARGETS:
            lake.validate_vietvudanh_target(target)
        manifest = lake.empty_manifest()
        self.assertEqual(
            manifest["verificationPolicy"]["quorum"],
            "2_OF_4_APPROVED_SOURCES",
        )

    def test_vietvudanh_jsonl_raw_dataset_is_appended_and_reused_on_304(self):
        target = next(
            item for item in lake.VIETVUDANH_TARGETS
            if item["product"] == "MEGA_6_45"
        )
        manifest, bodies = lake.empty_manifest(), {}
        now = datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc)
        body = b'{"id":"01603","date":"2026-12-15","result":[1,5,10,14,35,40]}\\n'
        first = FakeOpener(FakeResponse(
            body=body,
            headers={"Content-Type": "text/plain; charset=utf-8", "ETag": '"vvd-1"'},
            url=target["url"],
        ))
        self.assertEqual(
            "RAW_CAPTURE_APPENDED",
            lake.collect_vietvudanh_target(
                target, manifest, bodies, now=now, opener=first
            ),
        )
        self.assertIsNotNone(first.request)
        capture = manifest["captures"][0]
        self.assertEqual("VIETVUDANH_GITHUB", capture["source"])
        self.assertEqual("VIETVUDANH_JSONL_DATASET", capture["role"])
        self.assertEqual(body, bodies[capture["bodyPath"]])

        second = FakeOpener(FakeResponse(
            status=304, body=b"",
            headers={"ETag": '"vvd-1"'},
            url=target["url"],
        ))
        self.assertEqual(
            "NOT_MODIFIED_REUSED_RAW",
            lake.collect_vietvudanh_target(
                target, manifest, bodies,
                now=now + lake.timedelta(days=1), opener=second,
            ),
        )
        self.assertEqual('"vvd-1"', second.request.get_header("If-none-match"))
        self.assertEqual(1, len(manifest["captures"]))
        self.assertEqual(1, len(bodies))

    def test_vietvudanh_target_rejects_unapproved_repo_and_host(self):
        target = lake.VIETVUDANH_TARGETS[0]
        altered = dict(target, url="https://raw.githubusercontent.com/other/repo/main/data/power645.jsonl")
        with self.assertRaises(ValueError):
            lake.validate_vietvudanh_target(altered)
        with self.assertRaises(ValueError):
            lake.validate_url(
                "https://raw.githubusercontent.com.evil.example/vietvudanh/vietlott-data/main/data/power645.jsonl",
                "VIETVUDANH_GITHUB",
            )

    def test_rejects_http_unapproved_and_spoofed_hosts(self):
        urls = [
            "http://xskt.com.vn/xsmega645/200-ngay",
            "https://xskt.com.vn.evil.example/xsmega645/200-ngay",
            "https://evil-xskt.com.vn/xsmega645/200-ngay",
            "https://example.com/",
        ]
        for url in urls:
            with self.subTest(url=url), self.assertRaises(ValueError):
                lake.validate_url(url)

    def test_provider_redirect_cannot_cross_source_boundary(self):
        with self.assertRaises(ValueError):
            lake.validate_url("https://minhchinh.com/some-page", expected_source="XSKT_COM_VN")
        with self.assertRaises(ValueError):
            lake.validate_url("https://xskt.com.vn/some-page", expected_source="MINH_NGOC_NET_VN")

    def test_rejects_direct_vietlott_official_host_as_ingestion_source(self):
        for url in ("https://vietlott.vn/", "https://www.vietlott.vn/"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                lake.validate_url(url)

    def test_rejects_modified_target(self):
        altered = dict(lake.TARGETS[0], url="https://example.com/fake")
        with self.assertRaises(ValueError):
            lake.validate_target(altered)

    def test_dedupe_is_scoped_to_source_and_product(self):
        manifest, bodies = lake.empty_manifest(), {}
        now = datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc)
        first = lake.TARGETS[0]
        second_provider_target = next(x for x in lake.TARGETS
                                      if x["source"] == "MINH_NGOC_NET_VN" and x["product"] == first["product"])
        body = b"<html>same bytes</html>"
        self.assertEqual(lake.collect_target(first, manifest, bodies, now=now,
                         opener=FakeOpener(FakeResponse(body=body, url=first["url"]))),
                         "RAW_CAPTURE_APPENDED")
        same_source_retry = FakeOpener(FakeResponse(body=body, url=first["url"]))
        self.assertEqual(lake.collect_target(first, manifest, bodies, now=now, opener=same_source_retry),
                         "INITIAL_INDEX_ALREADY_CAPTURED_NO_REQUEST")
        self.assertIsNone(same_source_retry.request)
        self.assertEqual(lake.collect_target(second_provider_target, manifest, bodies, now=now,
                         opener=FakeOpener(FakeResponse(body=body, url=second_provider_target["url"]))),
                         "RAW_CAPTURE_APPENDED")
        self.assertEqual(len(manifest["captures"]), 2)
        self.assertEqual(len(bodies), 2)
        self.assertNotEqual(manifest["captures"][0]["source"], manifest["captures"][1]["source"])

    def test_existing_discovery_index_is_reused_without_another_provider_request(self):
        manifest, bodies = lake.empty_manifest(), {}
        target = lake.TARGETS[0]
        now = datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc)
        first = FakeOpener(FakeResponse(body=b"<html>seed index</html>", url=target["url"]))
        self.assertEqual(
            "RAW_CAPTURE_APPENDED",
            lake.collect_target(target, manifest, bodies, now=now, opener=first),
        )
        self.assertIsNotNone(first.request)
        second = FakeOpener(FakeResponse(body=b"<html>should not be requested</html>", url=target["url"]))
        self.assertEqual(
            "INITIAL_INDEX_ALREADY_CAPTURED_NO_REQUEST",
            lake.collect_target(target, manifest, bodies, now=now, opener=second),
        )
        self.assertIsNone(second.request)
        self.assertEqual(1, len(manifest["captures"]))
        self.assertEqual(1, len(bodies))

    def test_http_200_access_challenge_is_not_treated_as_seed_index_success(self):
        manifest, bodies = lake.empty_manifest(), {}
        target = lake.TARGETS[0]
        now = datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc)
        challenge = FakeOpener(FakeResponse(
            status=200,
            body="Đang kiểm tra truy cập. Phát hiện nhiều truy cập cùng lúc.".encode("utf-8"),
            url=target["url"],
        ))
        self.assertEqual(
            "ACCESS_CHALLENGE_UNPARSED",
            lake.collect_target(target, manifest, bodies, now=now, opener=challenge),
        )
        self.assertEqual(1, len(manifest["captures"]))
        self.assertIn("cooldownUntilUtc", manifest["sourceCheckpoints"][lake.key(target)])
        during_cooldown = FakeOpener(FakeResponse(
            status=200, body=b"<html>not requested yet</html>", url=target["url"]
        ))
        self.assertEqual(
            "SKIPPED_COOLDOWN",
            lake.collect_target(target, manifest, bodies, now=now, opener=during_cooldown),
        )
        self.assertIsNone(during_cooldown.request)
        actual = FakeOpener(FakeResponse(
            status=200, body=b"<html>valid provider result index</html>", url=target["url"]
        ))
        retry_at = now + lake.timedelta(hours=lake.BLOCK_COOLDOWN_HOURS)
        self.assertEqual(
            "RAW_CAPTURE_APPENDED",
            lake.collect_target(target, manifest, bodies, now=retry_at, opener=actual),
        )
        self.assertIsNotNone(actual.request)
        self.assertEqual(2, len(manifest["captures"]))
        self.assertEqual(2, len(bodies))
        self.assertTrue(lake.is_access_challenge_body(bodies[manifest["captures"][0]["bodyPath"]]))
        self.assertFalse(lake.is_access_challenge_body(bodies[manifest["captures"][1]["bodyPath"]]))

    def test_304_checkpoint_sends_etag_when_seed_body_is_not_in_manifest(self):
        manifest, bodies = lake.empty_manifest(), {}
        target = lake.TARGETS[0]
        now = datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc)
        manifest["sourceCheckpoints"][lake.key(target)] = {"etag": '"v1"'}
        fake = FakeOpener(FakeResponse(status=304, body=b"", headers={"ETag": '"v1"'}, url=target["url"]))
        self.assertEqual(lake.collect_target(target, manifest, bodies, now=now, opener=fake),
                         "NOT_MODIFIED_REUSED_RAW")
        self.assertEqual(fake.request.get_header("If-none-match"), '"v1"')
        self.assertEqual(len(manifest["captures"]), 0)

    def test_blocked_http_body_remains_unparsed_and_enters_cooldown(self):
        manifest, bodies = lake.empty_manifest(), {}
        target = lake.TARGETS[0]
        fake = FakeOpener(FakeResponse(status=403, body=b"<html>blocked</html>",
                                       headers={"Content-Type": "text/html"}, url=target["url"]))
        state = lake.collect_target(target, manifest, bodies,
                    now=datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc), opener=fake)
        self.assertEqual(state, "RAW_CAPTURE_APPENDED")
        record = manifest["captures"][0]
        self.assertEqual(record["classification"], "UNPARSED_HTTP_RESPONSE")
        self.assertFalse(record["canonicalAdmission"])
        self.assertIn("cooldownUntilUtc", manifest["sourceCheckpoints"][lake.key(target)])

    def test_cooldown_skips_request(self):
        manifest, bodies = lake.empty_manifest(), {}
        target = lake.TARGETS[0]
        manifest["sourceCheckpoints"][lake.key(target)] = {"cooldownUntilUtc": "2026-12-15T11:00:00Z"}
        fake = FakeOpener(FakeResponse(url=target["url"]))
        self.assertEqual(lake.collect_target(target, manifest, bodies,
                         now=datetime(2026, 12, 15, 10, 0, tzinfo=timezone.utc), opener=fake),
                         "SKIPPED_COOLDOWN")
        self.assertIsNone(fake.request)

    def test_archive_readback_verifies_sha256(self):
        manifest, bodies = lake.empty_manifest(), {}
        target = lake.TARGETS[0]
        lake.collect_target(target, manifest, bodies,
                            opener=FakeOpener(FakeResponse(url=target["url"])))
        with tempfile.TemporaryDirectory() as temp:
            archive, _, external = lake.write_bundle(manifest, bodies, Path(temp), {"canonicalRowsCreated": 0})
            reloaded, reread = lake.load_archive(archive)
            self.assertEqual(len(reloaded["captures"]), 1)
            self.assertEqual(len(reread), 1)
            self.assertFalse(external["canonicalAdmissionEnabled"])

    def test_tampered_raw_body_is_rejected(self):
        manifest = lake.empty_manifest()
        body = b"<html>intact</html>"
        sha = lake.digest(body)
        body_path = f"raw/XSKT_COM_VN/MEGA_6_45/{sha}.body"
        manifest["captures"].append({"bodyPath": body_path, "bodyBytes": len(body), "sha256": sha})
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "tampered.zip"
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("manifest.json", json.dumps(manifest))
                archive.writestr(body_path, b"tampered")
            with self.assertRaises(ValueError):
                lake.load_archive(path)

    def test_discovery_index_cannot_admit_canonical(self):
        manifest, bodies = lake.empty_manifest(), {}
        target = lake.TARGETS[0]
        lake.collect_target(target, manifest, bodies,
                            opener=FakeOpener(FakeResponse(url=target["url"])))
        capture = manifest["captures"][0]
        self.assertEqual(capture["parserStatus"], "NOT_APPLIED")
        self.assertEqual(capture["quorumStatus"], "NOT_EVALUATED")
        self.assertFalse(capture["canonicalAdmission"])
        self.assertNotIn("canonicalRows", manifest)


if __name__ == "__main__":
    unittest.main(verbosity=2)
