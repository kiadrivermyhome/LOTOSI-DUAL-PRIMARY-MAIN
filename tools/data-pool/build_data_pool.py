#!/usr/bin/env python3
"""Build and validate the immutable LOTOSI GitHub bootstrap data pool.

The bundle uses the existing LOTOSI_BACKUP ZIP layout so Android can reuse
its established path/hash/SQLite/empty-store restore guards. No draw data is
created or inferred by this tool.
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import re
import sqlite3
import struct
import sys
import tempfile
import shutil
import zipfile
from collections import Counter, defaultdict
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath
from urllib.parse import urlsplit

FORMAT = "LOTOSI_BACKUP"
FORMAT_VERSION = 1
DATABASE_PATH = "database/lotosi-canonical-history.db"
EVIDENCE_PREFIX = "app_files/master-raw-lake/verified-source-evidence/"
LEGACY_EVIDENCE_PREFIX = "app_files/immutable-source-evidence/"
RAW_CAPTURE_PREFIX = "app_files/master-raw-lake/unparsed-captures/"
DATABASE_VERSION = 5
DATA_POOL_FORMAT_VERSION = 3
MAX_DRAWS_PER_STREAM = 200
CANONICAL_DRAWS_PER_STREAM = 161
TRAINING_WINDOW_DRAWS = CANONICAL_DRAWS_PER_STREAM
MAX_ARCHIVE_BYTES = 256 * 1024 * 1024
MAX_CONTENT_FILE_BYTES = 64 * 1024 * 1024
MAX_TOTAL_CONTENT_BYTES = 512 * 1024 * 1024
MAX_CONTENT_FILES = 4096
ACTIVE_SOURCES = {"XSKT_COM_VN", "MINH_CHINH", "MINH_NGOC_NET_VN", "VIETVUDANH_GITHUB"}
STREAMS = {
    "POWER_6_55": ("POWER_6_55", {"EVENING"}),
    "MAX_3D_PRO": ("MAX_3D_PRO", {"EVENING"}),
    "MEGA_6_45": ("MEGA_6_45", {"EVENING"}),
    "MAX_3D": ("MAX_3D", {"EVENING"}),
    # DAY_13 and NIGHT_21 are metadata in one product-wide Lotto stream.
    "LOTTO_5_35": ("LOTTO_5_35", {"DAY_13", "NIGHT_21"}),
}
SHA256_RE = re.compile(r"^[a-f0-9]{64}$")
DRAW_ID_RE = re.compile(r"^[0-9]+$")
EVIDENCE_FILE_RE = re.compile(r"^[a-f0-9]{64}\.(?:evidence(?:\.gz)?|raw\.gz)$")
RAW_CAPTURE_FILE_RE = re.compile(r"^[a-f0-9]{64}\.(?:capture|body\.gz)$")


class PoolValidationError(RuntimeError):
    pass


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def require(condition: bool, message: str) -> None:
    if not condition:
        raise PoolValidationError(message)


def _safe_archive_path(path: str) -> None:
    parsed = PurePosixPath(path)
    require(
        path and not path.startswith("/") and "\\" not in path
        and all(part not in ("", ".", "..") for part in parsed.parts),
        f"Unsafe archive path: {path!r}",
    )


def _stream_scope(product: str, slot: str) -> str:
    require(product in STREAMS, f"Unknown LOTOSI product stream: {product}")
    allowed_slots = STREAMS[product][1]
    require(slot in allowed_slots, f"Invalid {product} metadata slot: {slot}")
    return product


def _payload_is_valid(product: str, kind: str, raw: str) -> bool:
    try:
        payload = json.loads(raw)
    except (TypeError, json.JSONDecodeError):
        return False

    if product in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35"}:
        if kind != "NUMBER_DRAW" or not isinstance(payload, dict):
            return False
        expected_count, maximum, special_max = {
            "MEGA_6_45": (6, 45, None),
            "POWER_6_55": (6, 55, None),
            "LOTTO_5_35": (5, 35, 12),
        }[product]
        main = payload.get("mainNumbers")
        special = payload.get("specialNumber")
        if not isinstance(main, list) or len(main) != expected_count:
            return False
        if any(not isinstance(n, str) or not n.isdigit() for n in main):
            return False
        values = [int(n) for n in main]
        if len(set(values)) != expected_count or any(n < 1 or n > maximum for n in values):
            return False
        if values != sorted(values):
            return False
        if special_max is None:
            return special is None
        return isinstance(special, str) and special.isdigit() and 1 <= int(special) <= special_max

    if product in {"MAX_3D", "MAX_3D_PRO"}:
        if kind != "THREE_DIGIT_DRAW" or not isinstance(payload, dict):
            return False
        prize_groups = payload.get("prizeGroups")
        expected = {"SPECIAL": 2, "FIRST": 4, "SECOND": 6, "THIRD": 8}
        if set(payload) != {"prizeGroups"} or not isinstance(prize_groups, dict):
            return False
        if set(prize_groups) != set(expected):
            return False
        # Repeated three-digit values are valid lots; preserve order and duplicates.
        if sum(len(values) for values in prize_groups.values() if isinstance(values, list)) != 20:
            return False
        for group, count in expected.items():
            values = prize_groups[group]
            if not isinstance(values, list) or len(values) != count:
                return False
            if any(not isinstance(value, str) or not re.fullmatch(r"\d{3}", value) for value in values):
                return False
        return True
    return False


def _normalized_payload(product: str, kind: str, raw: str) -> str:
    """Return the exact canonical normalized-result representation used by Android."""
    payload = json.loads(raw)
    if kind == "NUMBER_DRAW":
        result = ",".join(payload["mainNumbers"])
        special = payload.get("specialNumber")
        return result + (f"|S:{special}" if special is not None else "")
    if kind == "THREE_DIGIT_DRAW":
        groups = payload["prizeGroups"]
        return "|".join(
            f"{group}:" + ",".join(groups[group])
            for group in sorted(groups)
        )
    raise PoolValidationError(f"Unsupported canonical payload kind: {kind}")


def _read_java_utf(data: bytes, offset: int) -> tuple[str, int]:
    require(offset + 2 <= len(data), "Truncated Java evidence UTF field.")
    length = struct.unpack_from(">H", data, offset)[0]
    offset += 2
    require(offset + length <= len(data), "Truncated Java evidence UTF payload.")
    try:
        value = data[offset:offset + length].decode("utf-8")
    except UnicodeDecodeError as exc:
        raise PoolValidationError(f"Evidence metadata contains invalid UTF-8: {exc}") from exc
    return value, offset + length


def _read_java_instant(data: bytes, offset: int) -> tuple[int, int]:
    require(offset + 12 <= len(data), "Truncated Java evidence Instant.")
    seconds, nanos = struct.unpack_from(">qi", data, offset)
    require(0 <= nanos <= 999_999_999, "Evidence metadata contains invalid Instant nanoseconds.")
    return seconds * 1000 + nanos // 1_000_000, offset + 12


def _parse_evidence_metadata(data: bytes) -> tuple[str, str, str, int, str, str, int, str]:
    require(len(data) >= 8, "Evidence metadata record is too short.")
    magic, version = struct.unpack_from(">ii", data, 0)
    require(magic == 0x4C4F5445, "Evidence metadata magic does not match LOTOSI.")
    require(version in (1, 2, 3, 4), f"Unsupported evidence metadata format: {version}.")
    offset = 8
    source, offset = _read_java_utf(data, offset)
    product, offset = _read_java_utf(data, offset)
    draw_id, offset = _read_java_utf(data, offset)
    if version < 3:
        require(offset + 8 <= len(data), "Truncated legacy evidence draw timestamp.")
        draw_at_ms = struct.unpack_from(">q", data, offset)[0]
        offset += 8
    else:
        draw_at_ms, offset = _read_java_instant(data, offset)
    slot, offset = _read_java_utf(data, offset)
    normalized_result, offset = _read_java_utf(data, offset)
    if version < 3:
        require(offset + 8 <= len(data), "Truncated legacy evidence retrieval timestamp.")
        offset += 8
    else:
        _retrieved_at_ms, offset = _read_java_instant(data, offset)
    _parser_version, offset = _read_java_utf(data, offset)
    raw_sha, offset = _read_java_utf(data, offset)
    if version >= 2:
        _requested_url, offset = _read_java_utf(data, offset)
        _source_url, offset = _read_java_utf(data, offset)
        require(offset + 8 <= len(data), "Evidence metadata is truncated before HTTP provenance.")
        http_status = struct.unpack_from(">i", data, offset)[0]
        header_count = struct.unpack_from(">i", data, offset + 4)[0]
        offset += 8
        require(0 <= header_count <= 32, "Evidence metadata response-header count is invalid.")
        for _ in range(header_count):
            _header_name, offset = _read_java_utf(data, offset)
            _header_value, offset = _read_java_utf(data, offset)
    else:
        _source_url, offset = _read_java_utf(data, offset)
        http_status = 200
    require(offset + 4 <= len(data), "Evidence metadata is truncated before raw body length.")
    raw_length = struct.unpack_from(">i", data, offset)[0]
    offset += 4
    require(source in ACTIVE_SOURCES, f"Evidence metadata uses an inactive provider: {source}")
    require(product in {item[0] for item in STREAMS.values()}, f"Evidence metadata uses an unknown LOTOSI product: {product}")
    require(DRAW_ID_RE.fullmatch(draw_id) is not None and int(draw_id) > 0, "Evidence metadata draw ID is invalid.")
    require(SHA256_RE.fullmatch(raw_sha) is not None, "Evidence metadata raw SHA-256 is invalid.")
    require(http_status == 200 and raw_length > 0, "Evidence metadata is not a successful parsed HTTP response.")
    if version == 4:
        require(offset == len(data), "V4 evidence metadata has trailing bytes.")
    else:
        require(offset + raw_length == len(data), "Legacy evidence metadata raw body length is invalid.")
        embedded_raw = data[offset:offset + raw_length]
        require(sha256_bytes(embedded_raw) == raw_sha, "Embedded legacy raw evidence SHA-256 mismatch.")
    require(bool(normalized_result), "Evidence metadata normalized result is empty.")
    return source, product, draw_id, draw_at_ms, slot, raw_sha, raw_length, normalized_result

def _verify_evidence_files(
    zf: zipfile.ZipFile,
    evidence_files: list[str],
    minimum_metadata_records: int,
    canonical_evidence_references: set[tuple],
) -> tuple[int, int]:
    metadata_files = [name for name in evidence_files if name.endswith(".evidence") or name.endswith(".evidence.gz")]
    raw_blob_files = [name for name in evidence_files if name.endswith(".raw.gz")]
    require(len(metadata_files) >= minimum_metadata_records,
            f"Evidence metadata files ({len(metadata_files)}) are fewer than canonical evidence references ({minimum_metadata_records}).")

    metadata_by_record_id: dict[str, tuple] = {}
    metadata_raw_lengths: dict[str, int] = {}
    for name in metadata_files:
        filename = name.removeprefix(EVIDENCE_PREFIX).removeprefix(LEGACY_EVIDENCE_PREFIX)
        record_id = filename.removesuffix(".evidence.gz").removesuffix(".evidence")
        try:
            stored = zf.read(name)
            encoded = gzip.decompress(stored) if name.endswith(".gz") else stored
        except (OSError, EOFError) as exc:
            raise PoolValidationError(f"Cannot read evidence metadata record {filename}: {exc}") from exc
        require(sha256_bytes(encoded) == record_id, f"Evidence metadata record SHA-256 mismatch: {filename}")
        parsed = _parse_evidence_metadata(encoded)
        require(record_id not in metadata_by_record_id, f"Duplicate evidence record ID: {record_id}")
        metadata_by_record_id[record_id] = parsed
        raw_sha = parsed[5]
        prior_length = metadata_raw_lengths.setdefault(raw_sha, parsed[6])
        require(prior_length == parsed[6], f"Conflicting raw evidence lengths for SHA-256 {raw_sha}.")

    # canonical_draw_evidence.evidence_sha256 stores the SHA-256 ID of the
    # metadata record (SourceEvidenceStore.append return value), not the raw
    # HTTP body SHA. The body SHA lives inside that metadata record.
    for record_id, source, product, draw_id, draw_at_ms, slot, canonical_normalized in canonical_evidence_references:
        parsed = metadata_by_record_id.get(record_id)
        require(parsed is not None,
                f"Canonical evidence reference has no metadata file: {record_id}")
        require(parsed[:5] == (source, product, draw_id, draw_at_ms, slot),
                f"Evidence metadata identity/source does not match SQLite reference: {product}/{draw_id}/{slot}/{source}")
        require(parsed[7] == canonical_normalized,
                f"Evidence normalized payload does not match Canonical History: {product}/{draw_id}/{slot}/{source}")

    raw_blobs_by_hash = {}
    for name in raw_blob_files:
        filename = name.removeprefix(EVIDENCE_PREFIX).removeprefix(LEGACY_EVIDENCE_PREFIX)
        digest = filename.removesuffix(".raw.gz")
        try:
            raw = gzip.decompress(zf.read(name))
        except (OSError, EOFError) as exc:
            raise PoolValidationError(f"Cannot decompress raw evidence blob {digest}: {exc}") from exc
        require(sha256_bytes(raw) == digest, f"Raw evidence SHA-256 mismatch: {digest}")
        raw_blobs_by_hash[digest] = len(raw)

    for digest, expected_length in metadata_raw_lengths.items():
        require(digest in raw_blobs_by_hash,
                f"Missing raw evidence blob referenced by metadata SHA-256 {digest}")
        require(raw_blobs_by_hash[digest] == expected_length,
                f"Raw evidence length does not match its metadata record: {digest}")

    return len(metadata_files), len(raw_blob_files)


def _parse_raw_capture_metadata(data: bytes) -> tuple[str, int, str, str | None, str | None, str]:
    """Parse UNPARSED raw capture metadata and return body SHA, length and stable record ID."""
    require(len(data) >= 8, "UNPARSED capture metadata is too short.")
    magic, version = struct.unpack_from(">ii", data, 0)
    require(magic == 0x4C4F5257 and version in (1, 2),
            "UNPARSED capture metadata magic/version is unsupported.")
    offset = 8
    source = product = role = None
    identity_key = ""
    draw_id = draw_slot = None
    if version == 2:
        source, offset = _read_java_utf(data, offset)
        product, offset = _read_java_utf(data, offset)
        role, offset = _read_java_utf(data, offset)
        require(source in ACTIVE_SOURCES, "UNPARSED capture source is not an approved active provider.")
        require(product in {"MEGA_6_45", "POWER_6_55", "LOTTO_5_35", "MAX_3D", "MAX_3D_PRO"},
                "UNPARSED capture product is not configured.")
        require(offset < len(data) and data[offset] in (0, 1),
                "UNPARSED capture identity flag is malformed.")
        has_identity = data[offset]
        offset += 1
        if has_identity:
            draw_id, offset = _read_java_utf(data, offset)
            require(offset + 12 <= len(data), "UNPARSED capture identity timestamp is truncated.")
            draw_at_seconds, draw_at_nanos = struct.unpack_from(">qi", data, offset)
            offset += 12
            draw_slot, offset = _read_java_utf(data, offset)
            require(role == "DATED_RESULT", "Only dated-result captures may carry a DrawIdentity.")
            require(re.fullmatch(r"[0-9]{1,12}", draw_id) is not None and int(draw_id) > 0,
                    "UNPARSED capture Draw ID is invalid.")
            require(0 <= draw_at_nanos <= 999_999_999,
                    "UNPARSED capture DrawIdentity timestamp is invalid.")
            allowed_slots = {"DAY_13", "NIGHT_21"} if product == "LOTTO_5_35" else {"EVENING"}
            require(draw_slot in allowed_slots,
                    "UNPARSED capture DrawIdentity slot is invalid for its product.")
            identity_key = f"{draw_id}|{draw_at_seconds}|{draw_at_nanos}|{draw_slot}"
        else:
            require(role == "DISCOVERY_INDEX", "Index captures must not invent a DrawIdentity.")

    requested_url, offset = _read_java_utf(data, offset)
    final_url, offset = _read_java_utf(data, offset)
    _retrieved_at_ms, offset = _read_java_instant(data, offset)
    require(offset + 4 <= len(data), "UNPARSED capture metadata is truncated before HTTP status.")
    status = struct.unpack_from(">i", data, offset)[0]
    offset += 4
    content_type, offset = _read_java_utf(data, offset)
    body_sha, offset = _read_java_utf(data, offset)
    require(offset + 4 <= len(data), "UNPARSED capture metadata is truncated before body length.")
    body_length = struct.unpack_from(">i", data, offset)[0]
    offset += 4
    require(offset + 4 <= len(data), "UNPARSED capture metadata is truncated before header count.")
    header_count = struct.unpack_from(">i", data, offset)[0]
    offset += 4
    require(0 <= header_count <= 32, "UNPARSED capture response-header count is invalid.")
    seen_headers = set()
    sensitive = {
        "set-cookie", "set-cookie2", "cookie", "authorization",
        "proxy-authorization", "www-authenticate", "proxy-authenticate",
    }
    for _ in range(header_count):
        name, offset = _read_java_utf(data, offset)
        value, offset = _read_java_utf(data, offset)
        normalized_name = name.lower()
        require(re.fullmatch(r"[a-z0-9-]{1,64}", normalized_name) is not None,
                "UNPARSED capture response-header name is invalid.")
        require(normalized_name not in sensitive,
                "UNPARSED capture contains a forbidden credential/cookie header.")
        require(normalized_name not in seen_headers, "UNPARSED capture has duplicate response headers.")
        require(value and len(value) <= 4096 and chr(13) not in value and chr(10) not in value,
                "UNPARSED capture response-header value is invalid.")
        seen_headers.add(normalized_name)

    if version == 2:
        checksum_start = offset
        metadata_checksum, offset = _read_java_utf(data, offset)
        require(SHA256_RE.fullmatch(metadata_checksum) is not None and
                sha256_bytes(data[:checksum_start]) == metadata_checksum,
                "UNPARSED capture metadata checksum mismatch.")
    require(offset == len(data), "UNPARSED capture metadata has trailing bytes.")
    require(200 <= status <= 299, "UNPARSED capture did not come from a successful HTTP response.")
    require(len(content_type) <= 4096, "UNPARSED capture Content-Type exceeds its limit.")
    require(SHA256_RE.fullmatch(body_sha) is not None, "UNPARSED capture body SHA-256 is invalid.")
    require(0 < body_length <= 16 * 1024 * 1024,
            "UNPARSED capture body length is outside its supported limit.")

    approved_hosts = {
        "XSKT_COM_VN": {"xskt.com.vn"},
        "MINH_CHINH": {"minhchinh.com"},
        "MINH_NGOC_NET_VN": {"xosominhngoc.net.vn"},
        "VIETVUDANH_GITHUB": {"raw.githubusercontent.com"},
    }
    for value in (requested_url, final_url):
        parsed = urlsplit(value)
        safe_url = (
            parsed.scheme.lower() == "https"
            and bool(parsed.hostname)
            and parsed.username is None
            and parsed.password is None
            and parsed.port in (None, 443)
        )
        require(safe_url, "UNPARSED capture contains a non-HTTPS or unsafe URL.")
        if version == 2:
            host = (parsed.hostname or "").lower()
            allowed = approved_hosts[source]
            require(any(host == item or host.endswith("." + item) for item in allowed),
                    "UNPARSED capture URL does not match its approved source provenance.")

    if version == 1:
        expected_id = sha256_bytes(data)
    else:
        stable_key = chr(0).join([
            "LOTOSI_RAW_CAPTURE_V2", source, product, role, identity_key, body_sha
        ]).encode("utf-8")
        expected_id = sha256_bytes(stable_key)
    return body_sha, body_length, expected_id, product, draw_id, role

def verify_raw_capture_files(
    zf: zipfile.ZipFile,
    capture_files: list[str],
) -> tuple[int, int]:
    """Verify UNPARSED metadata and body blobs as a separate Raw Lake namespace."""
    metadata_files = [name for name in capture_files if name.endswith(".capture")]
    body_files = [name for name in capture_files if name.endswith(".body.gz")]
    metadata_body_lengths: dict[str, int] = {}
    metadata_ids = set()
    dated_draw_ids: dict[str, set[int]] = defaultdict(set)
    discovery_counts: Counter[str] = Counter()

    for name in metadata_files:
        filename = name.removeprefix(RAW_CAPTURE_PREFIX)
        record_id = filename.removesuffix(".capture")
        encoded = zf.read(name)
        require(record_id not in metadata_ids, f"Duplicate UNPARSED capture metadata ID: {record_id}")
        metadata_ids.add(record_id)
        body_sha, body_length, expected_record_id, product, draw_id, role = _parse_raw_capture_metadata(encoded)
        require(expected_record_id == record_id,
                f"UNPARSED capture provenance/deduplication ID mismatch: {filename}")
        if product is not None:
            if role == "DATED_RESULT":
                require(draw_id is not None,
                        f"UNPARSED dated-result capture has no Draw ID: {filename}")
                dated_draw_ids[product].add(int(draw_id))
            elif role == "DISCOVERY_INDEX":
                discovery_counts[product] += 1
        prior = metadata_body_lengths.setdefault(body_sha, body_length)
        require(prior == body_length, f"Conflicting UNPARSED body lengths for SHA-256 {body_sha}.")

    body_lengths = {}
    for name in body_files:
        filename = name.removeprefix(RAW_CAPTURE_PREFIX)
        digest = filename.removesuffix(".body.gz")
        try:
            raw = gzip.decompress(zf.read(name))
        except (OSError, EOFError) as exc:
            raise PoolValidationError(f"Cannot decompress UNPARSED capture body {digest}: {exc}") from exc
        require(sha256_bytes(raw) == digest, f"UNPARSED capture body SHA-256 mismatch: {digest}")
        body_lengths[digest] = len(raw)

    for digest, expected_length in metadata_body_lengths.items():
        require(digest in body_lengths,
                f"UNPARSED capture metadata has no body blob: {digest}")
        require(body_lengths[digest] == expected_length,
                f"UNPARSED capture body length differs from metadata: {digest}")

    for product, draw_ids in dated_draw_ids.items():
        require(
            len(draw_ids) <= MAX_DRAWS_PER_STREAM,
            f"UNPARSED RAW capture window exceeds {MAX_DRAWS_PER_STREAM} distinct Draw IDs "
            f"for {product}: {len(draw_ids)}.",
        )
    for product, count in discovery_counts.items():
        require(
            count <= MAX_DRAWS_PER_STREAM,
            f"UNPARSED discovery-index window exceeds {MAX_DRAWS_PER_STREAM} captures "
            f"for {product}: {count}.",
        )

    return len(metadata_files), len(body_files)


def validate_archive(archive: Path, max_draws: int = MAX_DRAWS_PER_STREAM) -> dict:
    """Validate a bounded APK distribution snapshot and its latest 161-draw window."""
    require(max_draws == MAX_DRAWS_PER_STREAM,
            "RAW intake window must remain fixed at 200 draws per stream.")
    require(archive.is_file() and archive.stat().st_size in range(1, MAX_ARCHIVE_BYTES + 1), "Data-pool archive is missing or exceeds the Android restore limit.")
    with zipfile.ZipFile(archive, "r") as zf:
        infos = zf.infolist()
        names = [item.filename for item in infos]
        require(len(names) == len(set(names)), "Archive contains duplicate paths.")
        require(len(names) <= MAX_CONTENT_FILES + 1, "Archive contains too many files for Android restore.")
        for name in names:
            _safe_archive_path(name)
        require("backup-manifest.json" in names, "Archive is missing backup-manifest.json.")
        manifest = json.loads(zf.read("backup-manifest.json"))
        require(manifest.get("format") == FORMAT, "Archive format is not LOTOSI_BACKUP.")
        require(manifest.get("formatVersion") == FORMAT_VERSION, "Unsupported backup format version.")
        entries = manifest.get("contentFiles")
        require(isinstance(entries, list) and entries, "Backup manifest contentFiles is empty.")
        expected = {}
        total_uncompressed = 0
        for entry in entries:
            path = entry.get("path")
            _safe_archive_path(path or "")
            require(path != "backup-manifest.json", "Manifest cannot include itself.")
            require(path in names, f"Manifest path is absent from ZIP: {path}")
            require(path not in expected, f"Manifest repeats path: {path}")
            size = entry.get("sizeBytes")
            digest = entry.get("sha256")
            require(isinstance(size, int) and 0 <= size <= MAX_CONTENT_FILE_BYTES, f"Invalid or oversized content file: {path}")
            total_uncompressed += size
            require(total_uncompressed <= MAX_TOTAL_CONTENT_BYTES, "Uncompressed pool exceeds the Android restore limit.")
            require(isinstance(digest, str) and SHA256_RE.fullmatch(digest), f"Invalid SHA-256 in manifest: {path}")
            body = zf.read(path)
            require(len(body) == size, f"File size mismatch: {path}")
            require(sha256_bytes(body) == digest, f"File SHA-256 mismatch: {path}")
            expected[path] = (size, digest)
        content_names = set(names) - {"backup-manifest.json"}
        require(content_names == set(expected), "ZIP contents do not exactly match backup manifest.")
        require(DATABASE_PATH in expected, "Canonical SQLite database is missing.")

        evidence_files = [
            name for name in names
            if name.startswith(EVIDENCE_PREFIX) or name.startswith(LEGACY_EVIDENCE_PREFIX)
        ]
        require(evidence_files, "Verified source-evidence directory is empty.")
        for name in evidence_files:
            base = name.removeprefix(EVIDENCE_PREFIX).removeprefix(LEGACY_EVIDENCE_PREFIX)
            require(EVIDENCE_FILE_RE.fullmatch(base) is not None, f"Unexpected evidence file: {name}")

        raw_capture_files = [name for name in names if name.startswith(RAW_CAPTURE_PREFIX)]
        for name in raw_capture_files:
            base = name.removeprefix(RAW_CAPTURE_PREFIX)
            require(RAW_CAPTURE_FILE_RE.fullmatch(base) is not None,
                    f"Unexpected UNPARSED Raw Lake file: {name}")

        database_bytes = zf.read(DATABASE_PATH)
        import tempfile
        with tempfile.TemporaryDirectory(prefix="lotosi-pool-") as tmp:
            db_path = Path(tmp) / "canonical.db"
            db_path.write_bytes(database_bytes)
            connection = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
            try:
                integrity = connection.execute("PRAGMA integrity_check").fetchall()
                require(integrity == [("ok",)], f"SQLite integrity_check failed: {integrity}")
                version = connection.execute("PRAGMA user_version").fetchone()[0]
                require(version == DATABASE_VERSION, f"Unsupported SQLite user_version {version}; expected {DATABASE_VERSION}")
                table_names = {
                    row[0] for row in connection.execute(
                        "SELECT name FROM sqlite_master WHERE type='table'"
                    )
                }
                required_tables = {
                    "canonical_draws", "canonical_draw_evidence",
                    "source_reconciliation_audits", "source_reconciliation_source_audits",
                }
                require(required_tables <= table_names, "SQLite is missing mandatory LOTOSI history/audit tables.")
                fk_errors = connection.execute("PRAGMA foreign_key_check").fetchall()
                require(not fk_errors, f"SQLite foreign_key_check failed: {fk_errors[:5]}")

                rows = connection.execute("""
                    SELECT product_id, draw_id, draw_at_epoch_ms, draw_slot,
                           payload_kind, payload_data, verification_status
                    FROM canonical_draws
                    ORDER BY product_id, draw_slot, draw_at_epoch_ms
                """).fetchall()
                require(rows, "Canonical history is empty.")
                evidence_rows = connection.execute("""
                    SELECT product_id, draw_id, draw_at_epoch_ms, draw_slot,
                           source_id, evidence_sha256
                    FROM canonical_draw_evidence
                """).fetchall()
            finally:
                connection.close()

        by_scope: dict[str, list[tuple]] = defaultdict(list)
        seen_numeric_ids: set[tuple[str, int]] = set()
        for row in rows:
            product, draw_id, draw_at_ms, slot, kind, payload, status = row
            scope = _stream_scope(product, slot)
            require(scope in STREAMS, f"Unexpected product/slot in canonical history: {product}::{slot}")
            require(status == "TRUE", f"Non-TRUE canonical record found: {scope}/{draw_id}")
            require(isinstance(draw_id, str) and DRAW_ID_RE.fullmatch(draw_id) and int(draw_id) > 0,
                    f"Invalid natural draw ID: {scope}/{draw_id}")
            require(isinstance(draw_at_ms, int) and draw_at_ms > 0, f"Invalid draw timestamp: {scope}/{draw_id}")
            require(_payload_is_valid(product, kind, payload), f"Invalid result payload: {scope}/{draw_id}")
            numeric_key = (product, int(draw_id))
            require(numeric_key not in seen_numeric_ids,
                    f"Draw ID is duplicated across slots or metadata for product {product}: {draw_id}")
            seen_numeric_ids.add(numeric_key)
            by_scope[scope].append(row)

        evidence_by_identity: dict[tuple, set[str]] = defaultdict(set)
        canonical_evidence_references: set[tuple] = set()
        canonical_payload_by_identity = {
            (row[0], row[1], row[2], row[3]): _normalized_payload(row[0], row[4], row[5])
            for row in rows
        }
        for product, draw_id, draw_at_ms, slot, source_id, digest in evidence_rows:
            scope = _stream_scope(product, slot)
            require(scope in STREAMS, f"Unexpected evidence identity: {product}::{slot}/{draw_id}")
            require(source_id in ACTIVE_SOURCES, f"Inactive source evidence found: {source_id}")
            require(isinstance(digest, str) and SHA256_RE.fullmatch(digest),
                    f"Invalid evidence SHA-256: {scope}/{draw_id}")
            evidence_by_identity[(product, draw_id, draw_at_ms, slot)].add(source_id)
            canonical_normalized = canonical_payload_by_identity.get((product, draw_id, draw_at_ms, slot))
            require(canonical_normalized is not None,
                    f"Evidence reference has no canonical payload: {scope}/{draw_id}")
            canonical_evidence_references.add(
                (digest, source_id, product, draw_id, draw_at_ms, slot, canonical_normalized)
            )

        for row in rows:
            identity = (row[0], row[1], row[2], row[3])
            sources = evidence_by_identity.get(identity, set())
            require(len(sources) >= 2,
                    f"Canonical record does not have 2-of-4 evidence: {row[0]}::{row[3]}/{row[1]}")
            require(len(sources) <= 4, f"Too many source identities for {identity}")

        metadata_record_count, raw_blob_count = _verify_evidence_files(
            zf, evidence_files, len(evidence_rows), canonical_evidence_references
        )
        unparsed_capture_count, unparsed_body_count = verify_raw_capture_files(
            zf, raw_capture_files
        )

        counts = {scope: len(by_scope.get(scope, [])) for scope in STREAMS}
        for scope in STREAMS:
            scope_rows = by_scope.get(scope, [])
            require(
                len(scope_rows) <= max_draws,
                f"Distribution snapshot exceeds {max_draws} Draw IDs in {scope}: {len(scope_rows)}.",
            )
            ordered_rows = sorted(scope_rows, key=lambda row: int(row[1]))
            require(len(ordered_rows) >= TRAINING_WINDOW_DRAWS,
                    f"Canonical History requires at least {TRAINING_WINDOW_DRAWS} verified TRUE draws in {scope}; observed {len(ordered_rows)}.")
            canonical_ids = [int(row[1]) for row in ordered_rows]
            training_ids = canonical_ids[-TRAINING_WINDOW_DRAWS:]
            require(
                len(training_ids) == TRAINING_WINDOW_DRAWS and
                all(right == left + 1 for left, right in zip(training_ids, training_ids[1:])),
                f"The latest {TRAINING_WINDOW_DRAWS} Canonical TRUE Draw IDs are not consecutive in {scope}.",
            )
            chronological_ids = [
                int(row[1]) for row in sorted(scope_rows, key=lambda row: row[2])
            ]
            require(chronological_ids == sorted(chronological_ids),
                    f"Draw ID order conflicts with chronological order in {scope}.")

        date_ranges = {}
        for scope, scope_rows in by_scope.items():
            times = [row[2] for row in scope_rows]
            date_ranges[scope] = {
                "oldestDrawAtEpochMs": min(times),
                "newestDrawAtEpochMs": max(times),
            }

    return {
        "format": "LOTOSI_DATA_POOL",
        "formatVersion": DATA_POOL_FORMAT_VERSION,
        "status": "READY",
        "createdAtUtc": datetime.now(timezone.utc).isoformat(),
        "databaseSchemaVersion": DATABASE_VERSION,
        "maximumRawDrawsPerStream": max_draws,
        "minimumCanonicalDrawsPerStream": TRAINING_WINDOW_DRAWS,
        "canonicalHistoryPolicy": "FULL_VERIFIED_APPEND_ONLY",
        "distributionPolicy": "DISTRIBUTION_SLIDING_WINDOW_LATEST_200_PER_PRODUCT",
        "trainingWindowDraws": TRAINING_WINDOW_DRAWS,
        "totalCanonicalRecords": len(rows),
        "totalEvidenceReferences": len(evidence_rows),
        "evidenceMetadataRecordCount": metadata_record_count,
        "rawEvidenceBlobCount": raw_blob_count,
        "unparsedCaptureRecordCount": unparsed_capture_count,
        "unparsedRawBodyCount": unparsed_body_count,
        "activeSources": sorted(ACTIVE_SOURCES),
        "requiredQuorum": 2,
        "minimumDrawsPerStream": TRAINING_WINDOW_DRAWS,
        "streamCounts": counts,
        "streamDateRanges": date_ranges,
        "archiveName": archive.name,
        "archiveBytes": archive.stat().st_size,
        "archiveSha256": sha256_file(archive),
    }


def build_archive(
    database: Path,
    evidence_dir: Path,
    archive: Path,
    raw_capture_dir: Path | None = None,
) -> None:
    """Build an APK distribution snapshot without modifying server-side Canonical/evidence."""
    require(database.is_file(), f"SQLite database not found: {database}")
    require(evidence_dir.is_dir(), f"Verified evidence directory not found: {evidence_dir}")
    require(not archive.exists(), f"Refusing to overwrite existing archive: {archive}")

    with tempfile.TemporaryDirectory(prefix="lotosi-distribution-window-") as temporary:
        work = Path(temporary)
        snapshot_db = work / "canonical-window.db"
        shutil.copyfile(database, snapshot_db)
        connection = sqlite3.connect(snapshot_db)
        try:
            connection.execute("PRAGMA foreign_keys=ON")
            connection.execute("BEGIN IMMEDIATE")
            for product in (item[0] for item in STREAMS.values()):
                stale = connection.execute(
                    "SELECT draw_id FROM canonical_draws WHERE product_id=? "
                    "ORDER BY CAST(draw_id AS INTEGER) DESC LIMIT -1 OFFSET ?",
                    (product, MAX_DRAWS_PER_STREAM),
                ).fetchall()
                for (draw_id,) in stale:
                    connection.execute(
                        "DELETE FROM canonical_draw_evidence WHERE product_id=? AND draw_id=?",
                        (product, draw_id),
                    )
                    connection.execute(
                        "DELETE FROM canonical_draws WHERE product_id=? AND draw_id=?",
                        (product, draw_id),
                    )
            # Keep all source observations on the server. The bounded APK
            # snapshot needs only the minimum 2-of-4 proof for each retained draw.
            evidence_rows = connection.execute(
                "SELECT product_id, draw_id, draw_slot, source_id FROM canonical_draw_evidence "
                "ORDER BY product_id, CAST(draw_id AS INTEGER), draw_slot, source_id"
            ).fetchall()
            grouped_sources = defaultdict(list)
            for product_id, draw_id, draw_slot, source_id in evidence_rows:
                grouped_sources[(product_id, draw_id, draw_slot)].append(source_id)
            for (product_id, draw_id, draw_slot), source_ids in grouped_sources.items():
                scope = _stream_scope(product_id, draw_slot)
                require(len(source_ids) >= 2,
                        f"Canonical record does not have 2-of-4 evidence: {scope}::{draw_slot}/{draw_id}")
                for source_id in source_ids[2:]:
                    connection.execute(
                        "DELETE FROM canonical_draw_evidence "
                        "WHERE product_id=? AND draw_id=? AND draw_slot=? AND source_id=?",
                        (product_id, draw_id, draw_slot, source_id),
                    )
            connection.commit()
            refs = connection.execute(
                "SELECT DISTINCT evidence_sha256 FROM canonical_draw_evidence"
            ).fetchall()
        except Exception:
            connection.rollback()
            raise
        finally:
            connection.close()

        required_metadata = {row[0] for row in refs}
        selected_evidence = work / "evidence"
        selected_evidence.mkdir()
        required_raw = set()
        for record_id in required_metadata:
            candidates = [
                evidence_dir / f"{record_id}.evidence.gz",
                evidence_dir / f"{record_id}.evidence",
            ]
            source = next((item for item in candidates if item.is_file()), None)
            require(source is not None, f"Canonical evidence reference has no server file: {record_id}")
            encoded = source.read_bytes()
            metadata = gzip.decompress(encoded) if source.name.endswith(".gz") else encoded
            parsed = _parse_evidence_metadata(metadata)
            required_raw.add(parsed[5])
            shutil.copyfile(source, selected_evidence / source.name)
        for digest in required_raw:
            source = evidence_dir / f"{digest}.raw.gz"
            require(source.is_file(), f"Canonical evidence raw blob is missing: {digest}")
            shutil.copyfile(source, selected_evidence / source.name)

        sources = [(DATABASE_PATH, snapshot_db)]
        for path in sorted(selected_evidence.iterdir()):
            sources.append((EVIDENCE_PREFIX + path.name, path))
        if raw_capture_dir is not None:
            require(raw_capture_dir.is_dir(), f"UNPARSED capture directory not found: {raw_capture_dir}")
            capture_metadata = []
            for path in sorted(raw_capture_dir.glob("*.capture")):
                encoded = path.read_bytes()
                body_sha, body_length, record_id, product, draw_id, role = _parse_raw_capture_metadata(encoded)
                require(path.stem == record_id, f"UNPARSED capture ID mismatch: {path.name}")
                if product is not None:
                    capture_metadata.append((product, int(draw_id) if draw_id is not None else None,
                                             path, body_sha, role))
            retained = set()
            for product in (item[0] for item in STREAMS.values()):
                dated = [item for item in capture_metadata
                         if item[0] == product and item[4] == "DATED_RESULT" and item[1] is not None]
                latest_ids = sorted({item[1] for item in dated}, reverse=True)[:MAX_DRAWS_PER_STREAM]
                latest_id_set = set(latest_ids)
                # Preserve all provider captures for each retained natural Draw ID.
                retained.update(item[2] for item in dated if item[1] in latest_id_set)
                # Discovery indexes are bounded independently per product.
                discoveries = sorted(
                    (item for item in capture_metadata
                     if item[0] == product and item[4] == "DISCOVERY_INDEX"),
                    key=lambda item: item[2].stat().st_mtime_ns,
                    reverse=True,
                )[:MAX_DRAWS_PER_STREAM]
                retained.update(item[2] for item in discoveries)
            required_bodies = set()
            for path in retained:
                body_sha, _, _record_id, _, _, _ = _parse_raw_capture_metadata(path.read_bytes())
                required_bodies.add(body_sha)
                sources.append((RAW_CAPTURE_PREFIX + path.name, path))
            for digest in required_bodies:
                body_path = raw_capture_dir / f"{digest}.body.gz"
                require(body_path.is_file(), f"Retained RAW capture body is missing: {digest}")
                sources.append((RAW_CAPTURE_PREFIX + body_path.name, body_path))
        require(1 < len(sources) <= MAX_CONTENT_FILES,
                "Distribution snapshot file count exceeds Android restore limits.")
        total_bytes = sum(source.stat().st_size for _, source in sources)
        require(total_bytes <= MAX_TOTAL_CONTENT_BYTES, "Uncompressed pool exceeds the Android restore limit.")
        require(all(source.stat().st_size <= MAX_CONTENT_FILE_BYTES for _, source in sources), "A pool file exceeds the Android restore per-file limit.")
    
        content_entries = []
        try:
            with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
                for archive_path, source in sources:
                    body = source.read_bytes()
                    if archive_path.endswith(".gz"):
                        # Evidence payloads are already gzip streams. Re-encode only the
                        # gzip container at level 9 (mtime=0), preserve decompressed bytes,
                        # then store the stream directly instead of DEFLATE-compressing it
                        # a second time inside ZIP.
                        try:
                            body = gzip.compress(gzip.decompress(body), compresslevel=9, mtime=0)
                        except (OSError, EOFError) as exc:
                            raise PoolValidationError(
                                f"Cannot normalize gzip evidence member {archive_path}: {exc}"
                            ) from exc
                        zf.writestr(archive_path, body, compress_type=zipfile.ZIP_STORED)
                    else:
                        zf.writestr(
                            archive_path, body,
                            compress_type=zipfile.ZIP_DEFLATED, compresslevel=9,
                        )
                    content_entries.append({
                        "path": archive_path,
                        "sizeBytes": len(body),
                        "sha256": sha256_bytes(body),
                    })
                backup_manifest = {
                    "format": FORMAT,
                    "formatVersion": FORMAT_VERSION,
                    "createdAtUtc": datetime.now(timezone.utc).isoformat(),
                    "appVersionName": "LOTOSI-DATA-POOL",
                    "appVersionCode": 0,
                    "contentFiles": content_entries,
                    "integrity": "SHA-256 per content file; verify before restore",
                }
                zf.writestr(
                    "backup-manifest.json",
                    json.dumps(backup_manifest, ensure_ascii=False, indent=2) + "\n",
                )
            require(archive.stat().st_size <= MAX_ARCHIVE_BYTES, "Compressed data pool exceeds the Android restore limit.")
            validate_archive(archive)
        except Exception:
            archive.unlink(missing_ok=True)
            raise


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--database", type=Path, required=True)
    parser.add_argument("--evidence-dir", type=Path, required=True)
    parser.add_argument("--raw-capture-dir", type=Path)
    parser.add_argument("--archive", type=Path, required=True)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--source-commit", required=True)
    parser.add_argument(
        "--maximum-draws", "--minimum-draws", dest="maximum_draws", type=int,
        default=MAX_DRAWS_PER_STREAM,
        help="Fixed RAW intake window size (200); not a Canonical History retention cap.",
    )
    args = parser.parse_args()
    require(re.fullmatch(r"[0-9a-f]{40}", args.source_commit) is not None,
            "source-commit must be a full 40-character Git SHA.")
    require(args.maximum_draws == MAX_DRAWS_PER_STREAM,
            "RAW intake window is fixed at 200 draws per stream; Canonical History remains append-only.")

    build_archive(args.database, args.evidence_dir, args.archive, args.raw_capture_dir)
    manifest = validate_archive(args.archive, args.maximum_draws)
    manifest["sourceCommitSha"] = args.source_commit
    manifest["downloadUrl"] = (
        "https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/"
        "releases/download/data-pool-current/LOTOSI_DATA_POOL.zip"
    )
    manifest["integrity"] = "HTTPS download + SHA-256 bundle verification + LOTOSI backup manifest verification"
    args.manifest.parent.mkdir(parents=True, exist_ok=True)
    args.manifest.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(manifest, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except PoolValidationError as error:
        print(f"DATA_POOL_BLOCKED: {error}", file=sys.stderr)
        raise SystemExit(2)
