#!/usr/bin/env python3
"""Binary-safe guard for excluded-source traces in operational project paths."""

from __future__ import annotations

import argparse
import base64
import sys
from pathlib import Path

# Keep the signature encoded so this guard does not match its own policy token.
MARKER = base64.b64decode("bGVnYWN5LXZpZXRsb3R0LXNvdXJjZQ==", validate=True)

OPERATIONAL_ROOTS = (
    "app",
    "src",
    "gradle",
    ".github/workflows",
    "tools",
    "scripts",
    "resources",
    "config",
    "fixtures",
    "testdata",
    "data",
)

# These critical admission paths must remain inside the scanner's coverage.
REQUIRED_ADMISSION_PATHS = (
    "app/src/main/java/com/lotosi/app/data/ManualRefreshCoordinator.kt",
    "app/src/main/java/com/lotosi/app/data/ImmutableEvidenceRepository.kt",
    "app/src/main/java/com/lotosi/app/domain/DrawVerification.kt",
    "app/src/main/java/com/lotosi/app/domain/TrainingAdmissionPolicy.kt",
)

SKIP_DIRECTORY_NAMES = {".git", ".gradle", "build", "__pycache__"}


def fail(message: str) -> int:
    print(f"::error::{message}", file=sys.stderr)
    return 1


def collect_files(root: Path, extra_paths: list[str]) -> list[Path]:
    files: set[Path] = set()

    for relative in REQUIRED_ADMISSION_PATHS:
        path = root / relative
        if path.is_symlink() or not path.is_file():
            raise RuntimeError(f"Required admission path is missing or unsafe: {relative}")
        files.add(path.resolve())

    for relative_root in OPERATIONAL_ROOTS:
        scan_root = root / relative_root
        if not scan_root.exists():
            continue
        if scan_root.is_symlink():
            raise RuntimeError(f"Operational scan root must not be a symlink: {relative_root}")
        if scan_root.is_file():
            files.add(scan_root.resolve())
            continue
        for path in scan_root.rglob("*"):
            if any(part in SKIP_DIRECTORY_NAMES for part in path.relative_to(root).parts):
                continue
            if path.is_symlink():
                raise RuntimeError(f"Symlink found in operational path: {path.relative_to(root)}")
            if path.is_file():
                files.add(path.resolve())

    for raw in extra_paths:
        candidate = Path(raw)
        candidate = candidate if candidate.is_absolute() else root / candidate
        if candidate.is_symlink() or not candidate.is_file():
            raise RuntimeError(f"Explicit fixture path is missing or unsafe: {raw}")
        resolved = candidate.resolve()
        try:
            resolved.relative_to(root.resolve())
        except ValueError as exc:
            raise RuntimeError(f"Explicit fixture path escapes repository root: {raw}") from exc
        files.add(resolved)

    return sorted(files, key=lambda item: item.as_posix())


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".", help="Repository root; defaults to current directory")
    parser.add_argument(
        "--extra-path",
        action="append",
        default=[],
        help="Additional file to scan, relative to --repo-root or absolute within it; repeatable",
    )
    args = parser.parse_args()

    root = Path(args.repo_root).resolve()
    if not root.is_dir():
        return fail(f"Repository root does not exist or is not a directory: {root}")

    try:
        files = collect_files(root, args.extra_path)
        binary_count = 0
        violations: list[str] = []
        for path in files:
            try:
                content = path.read_bytes()
            except OSError as error:
                raise RuntimeError(f"Could not read operational file {path.relative_to(root)}: {error}") from error
            if b"\x00" in content:
                binary_count += 1
            if MARKER in content:
                violations.append(path.relative_to(root).as_posix())

        if violations:
            for relative in violations:
                print(f"::error file={relative}::Excluded-source marker detected in operational content.")
            return 1

        print(
            f"Operational binary-safe source scan PASS: {len(files)} files scanned "
            f"({binary_count} binary files); admission paths verified."
        )
        return 0
    except (OSError, RuntimeError) as error:
        return fail(str(error))


if __name__ == "__main__":
    raise SystemExit(main())
