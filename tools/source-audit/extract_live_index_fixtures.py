#!/usr/bin/env python3
"""Build test-only fixtures from the exact production-UA raw Discovery Index capture.

The raw response bytes are never modified or admitted to Canonical History.
Every input is verified against its capture manifest before fixture packaging.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import zipfile
from pathlib import Path
from urllib.parse import urlparse

ALLOWED_HOSTS = {
    "xskt.com.vn",
    "www.xskt.com.vn",
    "xosominhngoc.net.vn",
    "www.xosominhngoc.net.vn",
    "minhchinh.com",
    "www.minhchinh.com",
}
EXPECTED = {
    "xskt_index_mega": ("XSKT_COM_VN", ["MEGA_6_45"]),
    "xskt_index_power": ("XSKT_COM_VN", ["POWER_6_55"]),
    "xskt_index_max3d": ("XSKT_COM_VN", ["MAX_3D"]),
    "xskt_index_max3dpro": ("XSKT_COM_VN", ["MAX_3D_PRO"]),
    "xskt_index_lotto535": ("XSKT_COM_VN", ["LOTTO_5_35"]),
    "minhngoc_index_mega": ("MINH_NGOC_NET_VN", ["MEGA_6_45"]),
    "minhngoc_index_power": ("MINH_NGOC_NET_VN", ["POWER_6_55"]),
    "minhngoc_index_max3d": ("MINH_NGOC_NET_VN", ["MAX_3D"]),
    "minhngoc_index_max3dpro": ("MINH_NGOC_NET_VN", ["MAX_3D_PRO"]),
    "minhngoc_index_lotto535": ("MINH_NGOC_NET_VN", ["LOTTO_5_35"]),
    "minhchinh_index_mega": ("MINH_CHINH", ["MEGA_6_45"]),
    "minhchinh_index_power": ("MINH_CHINH", ["POWER_6_55"]),
    "minhchinh_index_max3d": ("MINH_CHINH", ["MAX_3D"]),
    "minhchinh_index_max3dpro": ("MINH_CHINH", ["MAX_3D_PRO"]),
    "minhchinh_index_lotto535": ("MINH_CHINH", ["LOTTO_5_35"]),
}


def sha256(body: bytes) -> str:
    return hashlib.sha256(body).hexdigest()


def read_capture(source: Path):
    archive = None
    if source.is_dir():
        manifest = json.loads((source / "manifest.json").read_text(encoding="utf-8"))
        read_body = lambda name: (source / name).read_bytes()
    else:
        archive = zipfile.ZipFile(source)
        manifest = json.loads(archive.read("manifest.json"))
        read_body = archive.read

    selected = {}
    try:
        for item in manifest.get("items", []):
            if item.get("endpointRole") != "DISCOVERY_INDEX":
                continue
            if item.get("userAgentProfile") != "production_app":
                continue

            name = item.get("baseTarget", "")
            if name not in EXPECTED:
                raise ValueError(f"Unexpected Discovery Index target: {name}")
            expected_source, expected_products = EXPECTED[name]
            if item.get("source") != expected_source:
                raise ValueError(f"{name}: source does not match the approved target map.")
            if item.get("productIds") != expected_products:
                raise ValueError(f"{name}: product mapping does not match the approved target map.")
            if item.get("parserStatus") != "NOT_APPLIED_RAW_CAPTURE_ONLY":
                raise ValueError(f"{name}: raw capture was unexpectedly marked as parsed.")
            if item.get("httpStatus") != 200:
                raise ValueError(f"{name}: response is not HTTP 200.")
            if "text/html" not in item.get("contentType", "").lower():
                raise ValueError(f"{name}: response is not HTML.")

            body_file = item.get("bodyFile")
            if not body_file:
                raise ValueError(f"{name}: bodyFile is missing.")
            body = read_body(body_file)
            if len(body) != item.get("bodyBytes") or sha256(body) != item.get("sha256"):
                raise ValueError(f"{name}: raw response byte count or SHA-256 mismatch.")

            for field in ("requestedUrl", "finalUrl"):
                parsed = urlparse(item.get(field, ""))
                if (
                    parsed.scheme.lower() != "https"
                    or (parsed.hostname or "").lower() not in ALLOWED_HOSTS
                    or parsed.username is not None
                    or parsed.password is not None
                ):
                    raise ValueError(f"{name}: unapproved {field}.")

            if name in selected:
                raise ValueError(f"Duplicate production-UA index capture: {name}")
            selected[name] = (item, body)

        if set(selected) != set(EXPECTED):
            missing = sorted(set(EXPECTED) - set(selected))
            extra = sorted(set(selected) - set(EXPECTED))
            raise ValueError(f"Discovery Index capture set mismatch; missing={missing}, extra={extra}.")
        return selected
    finally:
        if archive is not None:
            archive.close()


def build(source: Path, output: Path) -> None:
    selected = read_capture(source)
    output.parent.mkdir(parents=True, exist_ok=True)

    rows = [
        "fixture\tbaseTarget\tsource\tproductIds\trequestedUrl\tfinalUrl\t"
        "retrievedAtEpoch\tsha256\tbodyBytes\thttpStatus\tcontentType"
    ]
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as target:
        for base_target in EXPECTED:
            item, body = selected[base_target]
            filename = base_target + ".html"
            target.writestr(filename, body)
            rows.append("\t".join([
                filename,
                base_target,
                item["source"],
                ",".join(item["productIds"]),
                item["requestedUrl"],
                item["finalUrl"],
                str(item["retrievedAtEpoch"]),
                item["sha256"],
                str(item["bodyBytes"]),
                str(item["httpStatus"]),
                item.get("contentType", ""),
            ]))
        target.writestr("manifest.tsv", "\n".join(rows) + "\n")

    print(f"PASS: {len(selected)}/{len(EXPECTED)} production-app XSKT candidate-seed index responses verified.")
    print(f"Fixture archive SHA-256: {sha256(output.read_bytes())}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("capture", type=Path, help="Extracted capture directory or ZIP archive.")
    parser.add_argument("output", type=Path, help="Output test-only fixture ZIP.")
    args = parser.parse_args()
    build(args.capture, args.output)
