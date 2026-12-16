from __future__ import annotations

import hashlib
import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import lotosi_raw_lake as raw
from lotosi_historical_artifact_recovery import RecoveryError, recover_artifacts


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def write_zip(path: Path, members: dict[str, bytes]) -> tuple[str, int]:
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, value in members.items():
            archive.writestr(name, value)
    data = path.read_bytes()
    return digest(data), len(data)


def metadata(path: Path, artifact_id: int, name: str, kind: str) -> dict:
    data = path.read_bytes()
    return {
        "artifactId": artifact_id,
        "name": name,
        "kind": kind,
        "workflowRunId": artifact_id + 1000,
        "headBranch": "recovery-fixture",
        "headSha": "a" * 40,
        "sha256": digest(data),
        "sizeBytes": len(data),
    }


def provider_item(name: str, source: str, target: str, url: str, body_file: str, body: bytes,
                  product_ids=None, role="DATED_EVIDENCE") -> dict:
    return {
        "name": name,
        "source": source,
        "baseTarget": target,
        "productIds": product_ids or [],
        "endpointRole": role,
        "requestedUrl": url,
        "finalUrl": url,
        "httpStatus": 200,
        "contentType": "text/html; charset=utf-8",
        "responseHeaders": {"content-type": "text/html; charset=utf-8"},
        "retrievedAtUtc": "2026-12-12T12:00:00Z",
        "bodyBytes": len(body),
        "sha256": digest(body),
        "bodyFile": body_file,
        "userAgentProfile": "research_android",
    }


class RecoveryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.artifacts = self.root / "artifacts"
        self.artifacts.mkdir()
        self.base_dir = self.root / "base"
        self.base_dir.mkdir()
        self.output = self.root / "output"
        self.base, _, _ = raw.write_bundle(
            raw.empty_manifest(), {}, self.base_dir, {"fixture": True}
        )

    def tearDown(self):
        self.temp.cleanup()

    def run_recovery(self, rows):
        inventory = self.root / "inventory.json"
        inventory.write_text(json.dumps({
            "schemaVersion": 2,
            "repository": "kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN",
            "artifacts": rows,
        }), encoding="utf-8")
        return recover_artifacts(self.base, self.artifacts, inventory, self.output)

    def make_provider_artifact(self, artifact_id, name, items, bodies, capture_kind="raw-http-response"):
        path = self.artifacts / f"{artifact_id}.zip"
        manifest = {
            "captureKind": capture_kind,
            "notice": "RAW evidence only; no parser or Canonical admission.",
            "items": items,
        }
        members = {"manifest.json": json.dumps(manifest).encode("utf-8"), **bodies}
        write_zip(path, members)
        return path

    def test_dated_evidence_is_observed_history_and_aggregate_scope_is_explicit(self):
        body = b"<html>date scoped all product source page</html>"
        item = provider_item(
            "xskt_aggregate_today_production_app",
            "XSKT_COM_VN",
            "xskt_aggregate_today",
            "https://xskt.com.vn/ngay/12-12-2026",
            "xskt.response",
            body,
        )
        path = self.make_provider_artifact(
            1, "LOTOSI-Approved-Provider-Raw-Capture", [item],
            {"xskt.response": body},
        )
        row = metadata(path, 1, "LOTOSI-Approved-Provider-Raw-Capture", "provider-capture")
        archive, _, external, results = self.run_recovery([row])
        manifest, bodies = raw.load_archive(archive)
        self.assertEqual("IMPORTED", results[0]["status"])
        self.assertEqual(5, len(manifest["captures"]))
        self.assertEqual(5, len(bodies))
        self.assertTrue(all(c["role"] == "OBSERVED_HISTORY_PAGE" for c in manifest["captures"]))
        self.assertTrue(all(c["canonicalAdmission"] is False for c in manifest["captures"]))
        self.assertEqual(0, external["lastRun"]["networkRequests"])
        self.assertEqual("NOT_RUN", external["lastRun"]["canonicalAdmission"])

    def test_probe_candidate_ids_remain_audit_only_and_html_is_imported(self):
        body = b"<html><title>Access denied</title></html>"
        body_sha = digest(body)
        path = self.artifacts / "2.zip"
        probe = {
            "scope": "LATEST_VISIBLE_INDEX_ONLY",
            "targetDrawsPerProductSource": 200,
            "deepHistoryPaginationRequired": False,
            "capturedAt": "2026-12-15T08:00:00Z",
            "results": [{
                "source": "XSKT_COM_VN",
                "productId": "MEGA_6_45",
                "httpStatus": 200,
                "candidateCount": 3,
                "targetReached": False,
                "drawIds": ["00101", "00100", "00099"],
                "rawHtml": {"file": "xskt_mega.html", "bytes": len(body), "sha256": body_sha},
            }],
        }
        detail = {
            "source": "XSKT_COM_VN",
            "productId": "MEGA_6_45",
            "indexUrl": "https://xskt.com.vn/xsmega645/200-ngay",
            "requestedAt": "2026-12-15T07:59:55Z",
            "httpStatus": 200,
            "rawHtml": {"file": "xskt_mega.html", "bytes": len(body), "sha256": body_sha},
            "candidateDrawIds": ["00101", "00100", "00099"],
        }
        write_zip(path, {
            "manifest.json": json.dumps(probe).encode(),
            "xskt_mega.json": json.dumps(detail).encode(),
            "xskt_mega.html": body,
        })
        row = metadata(path, 2, "LOTOSI-History-Pagination-Probe", "history-pagination-probe")
        archive, _, _, _ = self.run_recovery([row])
        manifest, bodies = raw.load_archive(archive)
        capture = manifest["captures"][0]
        provenance = manifest["githubSourceArtifactImports"][0]["sourceItems"][0]
        self.assertEqual("DISCOVERY_INDEX", capture["role"])
        self.assertNotIn("drawIds", capture)
        self.assertEqual("UNVERIFIED_CANDIDATE_LIST_NOT_ADMISSION", provenance["probeClassification"])
        self.assertEqual(["00101", "00100", "00099"], provenance["candidateDrawIds"])
        self.assertEqual(1, len(bodies))

    def test_lotto_requested_slot_is_never_set_as_actual_draw_slot(self):
        body = b"<html>result date page</html>"
        inner_buffer = io.BytesIO()
        session_manifest = {
            "captureKind": "lotto-5-35-session-raw-http-poll",
            "product": "LOTTO_5_35",
            "drawSlot": "NIGHT_21",
            "sessionHourVietnam": 21,
            "localDrawDate": "2026-12-16",
            "captureStartedAtVietnam": "2026-12-16T13:58:47+07:00",
            "items": [{
                "source": "XSKT_COM_VN",
                "product": "LOTTO_5_35",
                "requestedUrl": "https://xskt.com.vn/xslotto-21h/ngay-16-12-2026",
                "finalUrl": "https://xskt.com.vn/xslotto-21h/ngay-16-12-2026",
                "httpStatus": 200,
                "contentType": "text/html; charset=UTF-8",
                "retrievedAtEpoch": 1797404329,
                "bodyFile": "XSKT_COM_VN.response",
                "bodyBytes": len(body),
                "sha256": digest(body),
            }],
        }
        with zipfile.ZipFile(inner_buffer, "w", zipfile.ZIP_DEFLATED) as inner:
            inner.writestr("manifest.json", json.dumps(session_manifest))
            inner.writestr("XSKT_COM_VN.response", body)
        path = self.artifacts / "3.zip"
        write_zip(path, {"LOTOSI-Lotto-Session-Raw-Capture.zip": inner_buffer.getvalue()})
        row = metadata(path, 3, "LOTOSI-Lotto-Session-Raw-Capture-123", "lotto-session-raw-capture")
        archive, _, _, _ = self.run_recovery([row])
        manifest, _ = raw.load_archive(archive)
        capture = manifest["captures"][0]
        self.assertEqual("RESULT_SEARCH_PAGE", capture["role"])
        self.assertEqual("NIGHT_21", capture["requestedSlotContext"])
        self.assertEqual("REQUESTED_SLOT_IS_NOT_RESULT_EVIDENCE", capture["slotEvidencePolicy"])
        self.assertNotIn("drawSlot", capture)

    def test_pr_live_nested_raw_is_verified_and_pr_receipts_are_not_imported(self):
        raw_dir = self.root / "inner"
        raw_dir.mkdir()
        body = b"<html>discovery index body</html>"
        body_sha = digest(body)
        capture = {
            "captureId": f"XSKT_COM_VN:MEGA_6_45:DISCOVERY_INDEX:{body_sha}",
            "source": "XSKT_COM_VN",
            "product": "MEGA_6_45",
            "role": "DISCOVERY_INDEX",
            "classification": "UNPARSED_DISCOVERY_INDEX",
            "parserStatus": "NOT_APPLIED",
            "quorumStatus": "NOT_EVALUATED",
            "canonicalAdmission": False,
            "requestedUrl": "https://xskt.com.vn/xsmega645/200-ngay",
            "finalUrl": "https://xskt.com.vn/xsmega645/200-ngay",
            "httpStatus": 200,
            "retrievedAtUtc": "2026-12-15T08:00:00Z",
            "responseHeaders": {"content-type": "text/html"},
            "bodyBytes": len(body),
            "sha256": body_sha,
            "bodyPath": f"raw/XSKT_COM_VN/MEGA_6_45/{body_sha}.body",
        }
        inner, _, ext = raw.write_bundle(
            {**raw.empty_manifest(), "captures": [capture], "verificationReceipts": {"fake": {"status": "TRUE"}}},
            {capture["bodyPath"]: body},
            raw_dir,
            {"canonicalRowsCreated": 0},
        )
        inner_manifest = {
            "archiveName": inner.name,
            "archiveBytes": ext["archiveBytes"],
            "archiveSha256": ext["archiveSha256"],
            "lakeId": "LOTOSI_RAW_EVIDENCE_LAKE",
            "captureCount": 1,
            "bodyCount": 1,
        }
        path = self.artifacts / "4.zip"
        write_zip(path, {
            f"lotosi-pr-result-search/{inner.name}": inner.read_bytes(),
            "lotosi-pr-result-search/LOTOSI_RAW_EVIDENCE_LAKE_MANIFEST.json": json.dumps(inner_manifest).encode(),
            "lotosi-pr-reconciliation/LOTOSI_SOURCE_RECONCILIATION_REPORT.json": json.dumps({
                "trueIdentities": 1, "canonicalRowsCreated": 0,
            }).encode(),
        })
        row = metadata(path, 4, "LOTOSI-PR-Live-Result-Search-123", "pr-live-result-search")
        archive, _, _, _ = self.run_recovery([row])
        manifest, bodies = raw.load_archive(archive)
        self.assertEqual(1, len(manifest["captures"]))
        self.assertEqual({}, manifest["verificationReceipts"])
        self.assertEqual(1, len(bodies))
        self.assertEqual(
            "RESEARCH_REPORT_ONLY_RECOMPUTE_ON_CANONICAL_MAIN",
            manifest["githubSourceArtifactImports"][0]["researchReconciliationSummary"]["classification"],
        )

    def test_exact_duplicate_capture_is_reused_with_all_artifact_origins(self):
        body = b"<html>same exact source result page</html>"
        item = provider_item(
            "xskt_lotto_13h_today",
            "XSKT_COM_VN",
            "xskt_lotto_13h_today",
            "https://xskt.com.vn/xslotto-13h/ngay-12-12-2026",
            "same.response",
            body,
            ["LOTTO_5_35"],
            role="RESULT_SEARCH_PAGE",
        )
        rows = []
        for artifact_id in (5, 6):
            path = self.make_provider_artifact(
                artifact_id,
                "LOTOSI-Approved-Provider-Raw-Capture",
                [item],
                {"same.response": body},
            )
            rows.append(metadata(path, artifact_id, "LOTOSI-Approved-Provider-Raw-Capture", "provider-capture"))
        archive, _, _, results = self.run_recovery(rows)
        manifest, bodies = raw.load_archive(archive)
        self.assertEqual(1, sum(x["capturesAppended"] for x in results))
        self.assertEqual(1, sum(x["capturesReused"] for x in results))
        self.assertEqual(1, len(manifest["captures"]))
        self.assertEqual(2, len(manifest["captures"][0]["recoveredArtifactOrigins"]))
        self.assertEqual(1, len(bodies))

    def test_bad_outer_digest_and_unapproved_url_fail_closed(self):
        body = b"<html>result</html>"
        item = provider_item(
            "xskt_lotto_today",
            "XSKT_COM_VN",
            "xskt_lotto_today",
            "https://example.invalid/lotto",
            "body.response",
            body,
            ["LOTTO_5_35"],
            role="RESULT_SEARCH_PAGE",
        )
        path = self.make_provider_artifact(
            7, "LOTOSI-Approved-Provider-Raw-Capture", [item], {"body.response": body}
        )
        bad = metadata(path, 7, "LOTOSI-Approved-Provider-Raw-Capture", "provider-capture")
        bad["sha256"] = "0" * 64
        with self.assertRaises(RecoveryError):
            self.run_recovery([bad])
        bad_url_path = self.make_provider_artifact(
            8, "LOTOSI-Approved-Provider-Raw-Capture", [item], {"body.response": body}
        )
        bad_url = metadata(
            bad_url_path, 8, "LOTOSI-Approved-Provider-Raw-Capture", "provider-capture"
        )
        with self.assertRaises(ValueError):
            self.run_recovery([bad_url])

    def test_reimport_same_artifact_id_is_idempotent(self):
        body = b"<html>result</html>"
        item = provider_item(
            "minhngoc_mega_today",
            "MINH_NGOC_NET_VN",
            "minhngoc_mega_today",
            "https://xosominhngoc.net.vn/kqxs-mega-645",
            "body.response",
            body,
            ["MEGA_6_45"],
            role="DISCOVERY_INDEX",
        )
        path = self.make_provider_artifact(
            9, "LOTOSI-Live-Discovery-Index-Capture", [item],
            {"body.response": body}, capture_kind="live-discovery-index",
        )
        row = metadata(path, 9, "LOTOSI-Live-Discovery-Index-Capture", "provider-capture")
        first, _, _, _ = self.run_recovery([row])
        inventory = self.root / "inventory-again.json"
        inventory.write_text(json.dumps({"schemaVersion": 2, "artifacts": [row]}), encoding="utf-8")
        second_output = self.root / "second-output"
        second, _, _, results = recover_artifacts(first, self.artifacts, inventory, second_output)
        manifest, _ = raw.load_archive(second)
        self.assertEqual("ALREADY_IMPORTED", results[0]["status"])
        self.assertEqual(1, len(manifest["captures"]))
        self.assertEqual(1, len(manifest["githubSourceArtifactImports"]))


if __name__ == "__main__":
    unittest.main(verbosity=2)
