#!/usr/bin/env python3
"""Binary- and archive-safe guard for excluded-source traces in operational paths."""

from __future__ import annotations

import argparse
import base64
import gzip
import io
import sys
import tarfile
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath

# Keep the signature encoded so this guard and its tests do not match their own policy token.
MARKER = base64.b64decode("bGVnYWN5LXZpZXRsb3R0LXNvdXJjZQ==", validate=True)

OPERATIONAL_ROOTS = (
    "app", "src", "gradle", ".github/workflows", "tools", "scripts",
    "resources", "config", "fixtures", "testdata", "data",
)

REQUIRED_ADMISSION_PATHS = (
    "app/src/main/java/com/lotosi/app/data/ManualRefreshCoordinator.kt",
    "app/src/main/java/com/lotosi/app/data/ImmutableEvidenceRepository.kt",
    "app/src/main/java/com/lotosi/app/domain/DrawVerification.kt",
    "app/src/main/java/com/lotosi/app/domain/TrainingAdmissionPolicy.kt",
)

SKIP_DIRECTORY_NAMES = {".git", ".gradle", "build", "__pycache__"}
MAX_ARCHIVE_DEPTH = 5
MAX_ARCHIVE_MEMBER_BYTES = 32 * 1024 * 1024
MAX_ARCHIVE_TOTAL_BYTES = 256 * 1024 * 1024
MAX_ARCHIVE_MEMBERS = 20_000
READ_CHUNK_BYTES = 1024 * 1024


@dataclass
class ScanBudget:
    remaining_bytes: int = MAX_ARCHIVE_TOTAL_BYTES
    remaining_members: int = MAX_ARCHIVE_MEMBERS
    archive_members_scanned: int = 0

    def consume_member(self, size: int, virtual_path: str) -> None:
        self.remaining_members -= 1
        self.archive_members_scanned += 1
        if self.remaining_members < 0:
            raise RuntimeError(f"Archive member-count limit exceeded while scanning: {virtual_path}")
        if size < 0 or size > MAX_ARCHIVE_MEMBER_BYTES:
            raise RuntimeError(f"Archive member exceeds the per-member size limit: {virtual_path}")
        self.remaining_bytes -= size
        if self.remaining_bytes < 0:
            raise RuntimeError(f"Archive expansion limit exceeded while scanning: {virtual_path}")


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


def _read_bounded(stream, limit: int, virtual_path: str) -> bytes:
    chunks: list[bytes] = []
    total = 0
    while True:
        chunk = stream.read(min(READ_CHUNK_BYTES, limit + 1 - total))
        if not chunk:
            break
        chunks.append(chunk)
        total += len(chunk)
        if total > limit:
            raise RuntimeError(f"Archive expansion limit exceeded while reading: {virtual_path}")
    return b"".join(chunks)


def _validate_member_name(name: str, parent_path: str) -> None:
    path = PurePosixPath(name)
    if path.is_absolute() or ".." in path.parts or not name:
        raise RuntimeError(f"Unsafe archive member path: {parent_path}!{name}")


def scan_content(
    content: bytes,
    virtual_path: str,
    depth: int,
    budget: ScanBudget,
    violations: list[str],
) -> None:
    if MARKER in content:
        violations.append(virtual_path)
        return

    if depth >= MAX_ARCHIVE_DEPTH:
        if _looks_like_archive(content):
            raise RuntimeError(f"Nested archive depth limit reached: {virtual_path}")
        return

    # ZIP/APK/JAR and zipped DOM fixture archives.
    if content.startswith((b"PK\x03\x04", b"PK\x05\x06", b"PK\x07\x08")):
        try:
            with zipfile.ZipFile(io.BytesIO(content)) as archive:
                for info in archive.infolist():
                    if info.is_dir():
                        continue
                    _validate_member_name(info.filename, virtual_path)
                    if info.flag_bits & 0x1:
                        raise RuntimeError(f"Encrypted archive member cannot be scanned: {virtual_path}!{info.filename}")
                    budget.consume_member(info.file_size, f"{virtual_path}!{info.filename}")
                    with archive.open(info, "r") as member:
                        nested = _read_bounded(member, MAX_ARCHIVE_MEMBER_BYTES, f"{virtual_path}!{info.filename}")
                    if len(nested) != info.file_size:
                        raise RuntimeError(f"Archive member size mismatch: {virtual_path}!{info.filename}")
                    scan_content(nested, f"{virtual_path}!{info.filename}", depth + 1, budget, violations)
        except (zipfile.BadZipFile, OSError, EOFError) as exc:
            raise RuntimeError(f"Unreadable ZIP archive in operational path: {virtual_path}: {exc}") from exc
        return

    # Gzip streams, including gzipped patches and tarballs.
    if content.startswith(b"\x1f\x8b"):
        try:
            with gzip.GzipFile(fileobj=io.BytesIO(content), mode="rb") as stream:
                nested = _read_bounded(stream, MAX_ARCHIVE_MEMBER_BYTES, virtual_path + "!<gzip>")
        except (OSError, EOFError) as exc:
            raise RuntimeError(f"Unreadable gzip archive in operational path: {virtual_path}: {exc}") from exc
        budget.consume_member(len(nested), virtual_path + "!<gzip>")
        scan_content(nested, virtual_path + "!<gzip>", depth + 1, budget, violations)
        return

    # Plain tar archives. Symlinks and special members are rejected, not followed.
    if len(content) >= 262 and content[257:262] == b"ustar":
        try:
            with tarfile.open(fileobj=io.BytesIO(content), mode="r:") as archive:
                for member in archive.getmembers():
                    if member.isdir():
                        continue
                    _validate_member_name(member.name, virtual_path)
                    if not member.isfile():
                        raise RuntimeError(f"Non-regular archive member cannot be scanned: {virtual_path}!{member.name}")
                    budget.consume_member(member.size, f"{virtual_path}!{member.name}")
                    stream = archive.extractfile(member)
                    if stream is None:
                        raise RuntimeError(f"Could not read archive member: {virtual_path}!{member.name}")
                    with stream:
                        nested = _read_bounded(stream, MAX_ARCHIVE_MEMBER_BYTES, f"{virtual_path}!{member.name}")
                    if len(nested) != member.size:
                        raise RuntimeError(f"Archive member size mismatch: {virtual_path}!{member.name}")
                    scan_content(nested, f"{virtual_path}!{member.name}", depth + 1, budget, violations)
        except (tarfile.TarError, OSError, EOFError) as exc:
            raise RuntimeError(f"Unreadable TAR archive in operational path: {virtual_path}: {exc}") from exc


def _looks_like_archive(content: bytes) -> bool:
    return (
        content.startswith((b"PK\x03\x04", b"PK\x05\x06", b"PK\x07\x08", b"\x1f\x8b"))
        or (len(content) >= 262 and content[257:262] == b"ustar")
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".", help="Repository root; defaults to current directory")
    parser.add_argument("--extra-path", action="append", default=[], help="Additional file to scan, relative to --repo-root or absolute within it; repeatable")
    args = parser.parse_args()

    root = Path(args.repo_root).resolve()
    if not root.is_dir():
        return fail(f"Repository root does not exist or is not a directory: {root}")

    try:
        files = collect_files(root, args.extra_path)
        budget = ScanBudget()
        violations: list[str] = []
        binary_count = 0
        for path in files:
            try:
                content = path.read_bytes()
            except OSError as error:
                raise RuntimeError(f"Could not read operational file {path.relative_to(root)}: {error}") from error
            if b"\x00" in content:
                binary_count += 1
            scan_content(content, path.relative_to(root).as_posix(), 0, budget, violations)

        if violations:
            for relative in violations:
                print(f"::error file={relative}::Excluded-source marker detected in operational content.")
            return 1

        print(
            f"Operational archive-aware source scan PASS: {len(files)} files scanned "
            f"({binary_count} binary files; {budget.archive_members_scanned} archive members inspected); "
            "admission paths verified."
        )
        return 0
    except (OSError, RuntimeError) as error:
        return fail(str(error))


if __name__ == "__main__":
    raise SystemExit(main())
