#!/usr/bin/env python3
"""Fail-closed checks for the repository-owned portion of LOTOSI G0 CI wiring.

This script verifies that both canonical checks are scheduled for every push
and pull request targeting main, and that their job IDs remain stable for use
as GitHub required-status-check contexts.

It deliberately does not claim to verify GitHub Ruleset settings: those are
server-side repository administration settings, not source-controlled files.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS = ROOT / ".github" / "workflows"


def read_workflow(name: str) -> str:
    path = WORKFLOWS / name
    if not path.is_file():
        raise SystemExit(f"G0 FAIL: missing workflow: {path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


def event_block(source: str, event: str) -> str:
    lines = source.splitlines()
    marker = f"  {event}:"
    try:
        start = lines.index(marker)
    except ValueError:
        raise AssertionError(f"missing '{event}' trigger") from None

    block: list[str] = []
    for line in lines[start + 1 :]:
        if line and not line.startswith(" "):
            break
        if re.match(r"^  [A-Za-z0-9_-]+:", line):
            break
        block.append(line)
    return "\n".join(block)


def verify_workflow(source: str, filename: str, job_id: str) -> None:
    for event in ("push", "pull_request"):
        block = event_block(source, event)
        if not re.search(r"(?m)^    branches:[ \t]*\[main\][ \t]*$", block):
            raise AssertionError(
                f"{filename}: {event} must target main explicitly"
            )
        if re.search(r"(?m)^    paths(?:-ignore)?:", block):
            raise AssertionError(
                f"{filename}: {event} must not path-skip a G0 check"
            )

    jobs_header = re.search(r"(?m)^  jobs:[ \t]*$", source)
    if jobs_header is None:
        raise AssertionError(f"{filename}: missing jobs section")
    jobs_section = source[jobs_header.end() :]
    if not re.search(
        rf"(?m)^    {re.escape(job_id)}:[ \t]*$",
        jobs_section,
    ):
        raise AssertionError(
            f"{filename}: required CI job id '{job_id}' is missing"
        )


def main() -> int:
    checks = (
        ("main.yml", "android-tests"),
        ("source-policy.yml", "source-policy"),
    )
    for filename, job_id in checks:
        verify_workflow(read_workflow(filename), filename, job_id)
        print(
            f"PASS: {filename} runs job '{job_id}' on every push and "
            "pull request targeting main"
        )

    print(
        "PASS: repository-owned G0 CI contract is stable. "
        "GitHub Ruleset enforcement must be verified separately."
    )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except AssertionError as error:
        print(f"G0 FAIL: {error}", file=sys.stderr)
        raise SystemExit(1)
