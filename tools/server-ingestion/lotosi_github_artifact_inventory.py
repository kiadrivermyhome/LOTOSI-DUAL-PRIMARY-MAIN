#!/usr/bin/env python3
"""Discover recoverable LOTOSI source-data artifacts from this GitHub repository.

Only GitHub Actions metadata is queried. No lottery provider website is accessed.
"""
from __future__ import annotations

import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

API = "https://api.github.com"
PAGE_SIZE = 100


def artifact_kind(name: str) -> str | None:
    if name in {
        "LOTOSI-Approved-Provider-Raw-Capture",
        "LOTOSI-Approved-Provider-Historical-Capture",
        "LOTOSI-Live-Discovery-Index-Capture",
    }:
        return "provider-capture"
    if name == "LOTOSI-History-Pagination-Probe":
        return "history-pagination-probe"
    if re.fullmatch(r"LOTOSI-PR-Live-Result-Search-[0-9]+", name):
        return "pr-live-result-search"
    if re.fullmatch(r"LOTOSI-Lotto-Session-Raw-Capture-[0-9]+", name):
        return "lotto-session-raw-capture"
    return None


def _get_page(url: str, token: str) -> dict[str, Any]:
    request = urllib.request.Request(url, headers={
        "Accept": "application/vnd.github+json",
        "Authorization": "Bearer " + token,
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "LOTOSI-GitHub-Artifact-Recovery/1.0",
    })
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            data = response.read(8 * 1024 * 1024 + 1)
            if len(data) > 8 * 1024 * 1024:
                raise RuntimeError("GitHub artifact listing page exceeded 8 MiB.")
            return json.loads(data.decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise RuntimeError(
            f"GitHub artifact listing request failed: {type(exc).__name__}: {exc}"
        ) from exc


def discover(repo: str, token: str) -> dict[str, Any]:
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo or ""):
        raise ValueError("GITHUB_REPOSITORY is missing or malformed.")
    if not token:
        raise ValueError("GH_TOKEN is required to list and download workflow artifacts.")

    artifacts: list[dict[str, Any]] = []
    page = 1
    total_count = None
    while True:
        query = urllib.parse.urlencode({"per_page": PAGE_SIZE, "page": page})
        payload = _get_page(
            f"{API}/repos/{repo}/actions/artifacts?{query}", token
        )
        total_count = payload.get("total_count", total_count)
        rows = payload.get("artifacts", [])
        if not isinstance(rows, list):
            raise RuntimeError("GitHub artifact listing has an invalid artifacts field.")
        for row in rows:
            name = str(row.get("name") or "")
            kind = artifact_kind(name)
            if kind is None or row.get("expired") is True:
                continue
            digest = str(row.get("digest") or "")
            if not re.fullmatch(r"sha256:[0-9a-fA-F]{64}", digest):
                raise RuntimeError(
                    f"Artifact {row.get('id')} is missing a valid GitHub SHA-256 digest."
                )
            run = row.get("workflow_run") or {}
            artifacts.append({
                "artifactId": int(row["id"]),
                "name": name,
                "kind": kind,
                "workflowRunId": int(run["id"]) if run.get("id") is not None else None,
                "headBranch": run.get("head_branch"),
                "headSha": run.get("head_sha"),
                "sizeBytes": int(row["size_in_bytes"]),
                "sha256": digest.split(":", 1)[1].lower(),
                "createdAt": row.get("created_at"),
                "expiresAt": row.get("expires_at"),
            })
        if len(rows) < PAGE_SIZE:
            break
        page += 1
        if page > 100:
            raise RuntimeError("Refusing to paginate beyond 100 GitHub artifact pages.")

    artifacts.sort(key=lambda x: (x.get("createdAt") or "", x["artifactId"]))
    if not artifacts:
        raise RuntimeError("No non-expired LOTOSI source-data artifacts were found.")
    counts = Counter(row["kind"] for row in artifacts)
    return {
        "schemaVersion": 2,
        "repository": repo,
        "discoveredAtUtc": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
        "githubArtifactTotalCount": total_count,
        "eligibleArtifactCount": len(artifacts),
        "artifactKinds": dict(sorted(counts.items())),
        "artifacts": artifacts,
        "notice": (
            "GitHub Actions artifact metadata only. Downloaded payloads are imported as immutable RAW evidence; "
            "probe candidate Draw IDs and PR reconciliation summaries are audit metadata only."
        ),
    }


def main() -> int:
    if len(sys.argv) != 2:
        raise SystemExit("Usage: lotosi_github_artifact_inventory.py <output.json>")
    result = discover(
        os.environ.get("GITHUB_REPOSITORY", ""),
        os.environ.get("GH_TOKEN", ""),
    )
    output = Path(sys.argv[1])
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(
        json.dumps(result, ensure_ascii=False, sort_keys=True, indent=2) + "\n",
        encoding="utf-8",
    )
    print(json.dumps({
        "repository": result["repository"],
        "githubArtifactTotalCount": result["githubArtifactTotalCount"],
        "eligibleArtifactCount": result["eligibleArtifactCount"],
        "artifactKinds": result["artifactKinds"],
        "inventory": str(output),
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ValueError, RuntimeError, KeyError, TypeError) as exc:
        raise SystemExit(f"LOTOSI ARTIFACT INVENTORY FAILED: {type(exc).__name__}: {exc}")
