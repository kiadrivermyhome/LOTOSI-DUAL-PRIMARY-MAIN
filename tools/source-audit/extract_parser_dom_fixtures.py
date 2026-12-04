#!/usr/bin/env python3
"""Extract parser test excerpts from a SHA-256-verified approved-provider capture."""
from __future__ import annotations
import argparse, copy, hashlib, json, re, zipfile
from pathlib import Path
from urllib.parse import urlparse
from bs4 import BeautifulSoup

ALLOWED_HOSTS = {
    "xskt.com.vn", "www.xskt.com.vn", "minhchinh.com", "www.minhchinh.com",
    "xosominhngoc.net.vn", "www.xosominhngoc.net.vn",
}
CASES = [
    ("xskt_27.html", "xskt_daily_27-11-2026.response", {"MEGA_6_45", "MAX_3D"}, "XSKT"),
    ("xskt_28.html", "xskt_daily_28-11-2026.response", {"POWER_6_55", "MAX_3D_PRO"}, "XSKT"),
    ("xskt_lotto_13h.html", "xskt_lotto_13h_27-11-2026.response", "LOTTO_DAY", "XSKT_LOTTO"),
    ("xskt_lotto_21h.html", "xskt_lotto_21h_27-11-2026.response", "LOTTO_NIGHT", "XSKT_LOTTO"),
    ("minhchinh_27.html", "minhchinh_daily_27-11-2026.response", "DAY_27", "MINH_CHINH"),
    ("minhchinh_28.html", "minhchinh_daily_28-11-2026.response", "DAY_28", "MINH_CHINH"),
    ("mn_mega.html", "minhngoc_mega_27-11-2026.response", "MEGA_6_45", "MINH_NGOC"),
    ("mn_power.html", "minhngoc_power_28-11-2026.response", "POWER_6_55", "MINH_NGOC"),
    ("mn_lotto.html", "minhngoc_lotto_27-11-2026.response", "LOTTO_5_35", "MINH_NGOC"),
    ("mn_max3d.html", "minhngoc_max3d_27-11-2026.response", "MAX_3D", "MINH_NGOC"),
    ("mn_max3dpro.html", "minhngoc_max3dpro_28-11-2026.response", "MAX_3D_PRO", "MINH_NGOC"),
]

def sha256(body: bytes) -> str:
    return hashlib.sha256(body).hexdigest()

def product_from_text(value: str) -> str | None:
    text = re.sub(r"\s+", " ", value.lower()).replace("max3d", "max 3d")
    for token, product in (
        ("max 3d pro", "MAX_3D_PRO"), ("max 3d", "MAX_3D"),
        ("mega 6/45", "MEGA_6_45"), ("power 6/55", "POWER_6_55"),
        ("lotto 5/35", "LOTTO_5_35"),
    ):
        if token in text:
            return product
    return None

def load_capture(source: Path):
    archive = None
    if source.is_dir():
        manifest = json.loads((source / "manifest.json").read_text(encoding="utf-8"))
        read = lambda name: (source / name).read_bytes()
    else:
        archive = zipfile.ZipFile(source)
        manifest = json.loads(archive.read("manifest.json"))
        read = archive.read
    items = {}
    for item in manifest.get("items", []):
        name = item.get("bodyFile")
        if not name:
            continue
        body = read(name)
        if item.get("httpStatus") != 200 or "text/html" not in item.get("contentType", "").lower():
            raise ValueError(f"{name}: not HTTP 200 HTML.")
        if len(body) != item.get("bodyBytes") or sha256(body) != item.get("sha256"):
            raise ValueError(f"{name}: raw SHA-256/byte-count mismatch.")
        for field in ("requestedUrl", "finalUrl"):
            parsed = urlparse(item.get(field, ""))
            if parsed.scheme.lower() != "https" or (parsed.hostname or "").lower() not in ALLOWED_HOSTS:
                raise ValueError(f"{name}: unapproved {field}.")
        if name in items:
            raise ValueError(f"Duplicate body file: {name}")
        items[name] = (item, body)
    return items, archive

def wrap(original: BeautifulSoup, nodes: list, output_name: str) -> bytes:
    title = original.title.get_text(" ", strip=True) if original.title else output_name
    out = BeautifulSoup("<!doctype html><html><head><meta charset='utf-8'><title></title></head><body></body></html>", "html.parser")
    out.title.string = title
    for node in nodes:
        out.body.append(copy.deepcopy(node))
    return out.encode("utf-8")

def extract(case, items):
    output_name, original_file, selector, kind = case
    if original_file not in items:
        raise ValueError(f"Missing raw response: {original_file}")
    item, body = items[original_file]
    soup = BeautifulSoup(body, "html.parser")
    if kind == "XSKT":
        expected = set(selector)
        nodes, observed = [], set()
        for box in soup.select("div.box-ketqua"):
            heading = box.select_one("h2")
            product = product_from_text(heading.get_text(" ", strip=True) if heading else box.get_text(" ", strip=True))
            if product in expected:
                nodes.append(box)
                observed.add(product)
        if observed != expected or len(nodes) != len(expected):
            raise ValueError(f"{original_file}: expected {sorted(expected)}, observed {sorted(observed)}.")
    elif kind == "XSKT_LOTTO":
        nodes = soup.select("div.box-ketqua")
        if len(nodes) != 1 or not nodes[0].select_one("table.result"):
            raise ValueError(f"{original_file}: expected one dedicated Lotto result box.")
        slot = "13h" if selector == "LOTTO_DAY" else "21h"
        title = soup.title.get_text(" ", strip=True).lower() if soup.title else ""
        if slot not in title:
            raise ValueError(f"{original_file}: page title does not identify {slot}.")
    elif kind == "MINH_CHINH":
        nodes = []
        allowed = {"MEGA_6_45", "LOTTO_5_35", "MAX_3D"} if selector == "DAY_27" else {"POWER_6_55", "MAX_3D_PRO"}
        for content in soup.select("div.content_vl"):
            parent = content.parent
            heading = parent.select_one(".title") if parent else None
            if product_from_text(heading.get_text(" ", strip=True) if heading else "") in allowed:
                nodes.append(parent)
        text = " ".join(node.get_text(" ", strip=True) for node in nodes).lower().replace("max3d", "max 3d")
        required = ["mega 6/45", "lotto 5/35", "max 3d"] if selector == "DAY_27" else ["power 6/55", "max 3d pro"]
        if any(token not in text for token in required):
            raise ValueError(f"{original_file}: selected cards are incomplete.")
    elif kind == "MINH_NGOC":
        classes = {
            "MEGA_6_45": "vkt-mega", "POWER_6_55": "vkt-power",
            "LOTTO_5_35": "vkt-lotto", "MAX_3D": "vkt-max3d", "MAX_3D_PRO": "vkt-max3dpro",
        }
        nodes = soup.select("article.vk-niemyet." + classes[selector])
        expected_count = 2 if selector == "LOTTO_5_35" else 1
        if len(nodes) != expected_count:
            raise ValueError(f"{original_file}: expected {expected_count} {selector} articles, got {len(nodes)}.")
    else:
        raise ValueError("Unknown extraction type.")
    if not nodes:
        raise ValueError(f"{original_file}: empty DOM excerpt.")
    return item, wrap(soup, nodes, output_name)

def build(source: Path, output: Path):
    items, archive = load_capture(source)
    try:
        output.parent.mkdir(parents=True, exist_ok=True)
        rows = ["fixture\toriginalBodyFile\trequestedUrl\toriginalBodySha256\toriginalBodyBytes\tfixtureSha256\tfixtureBytes"]
        with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as target:
            used = set()
            for case in CASES:
                filename = case[0]
                if filename in used:
                    raise ValueError(f"Duplicate fixture output name: {filename}")
                used.add(filename)
                item, fragment = extract(case, items)
                target.writestr(filename, fragment)
                rows.append("\t".join([
                    filename, item["bodyFile"], item["requestedUrl"], item["sha256"],
                    str(item["bodyBytes"]), sha256(fragment), str(len(fragment))
                ]))
            target.writestr("manifest.tsv", "\n".join(rows) + "\n")
    finally:
        if archive:
            archive.close()
    print(f"PASS: {len(CASES)} unique DOM excerpts from SHA-256-verified raw responses.")
    print(f"Fixture archive SHA-256: {sha256(output.read_bytes())}")

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("capture", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build(args.capture, args.output)
