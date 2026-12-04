#!/usr/bin/env python3
"""Offline structural audit for the approved-provider capture ZIP.
Requires beautifulsoup4. No network, canonical writes, or training side effects.
"""
import argparse, hashlib, json, re, zipfile
from bs4 import BeautifulSoup

EXPECTED = {
    "minhngoc_mega.response": ("vkt-mega", 6, "#01596"),
    "minhngoc_power.response": ("vkt-power", 7, "#01432"),
    "minhngoc_lotto535.response": ("vkt-lotto", 6, "#01046"),
    "minhngoc_max3d.response": ("vkt-max3d", None, "#01166"),
    "minhngoc_max3dpro.response": ("vkt-max3dpro", None, "#00813"),
}

def node_text(node):
    return " ".join(node.get_text(" ", strip=True).split())

def run(path):
    archive = zipfile.ZipFile(path)
    manifest = json.loads(archive.read("manifest.json"))
    checks = []
    def check(name, condition, detail):
        checks.append((name, bool(condition), detail))
        if not condition:
            raise AssertionError(f"{name}: {detail}")

    for filename, (product_class, expected_count, draw_id) in EXPECTED.items():
        raw = archive.read(filename)
        soup = BeautifulSoup(raw, "html.parser")
        roots = soup.select(f"article.vk.vk-niemyet.vk-tt.{product_class}")
        check(filename + ":unique-product-root", len(roots) == 1, f"roots={len(roots)}")
        root = roots[0]
        body = node_text(root)
        check(filename + ":draw-id", draw_id in body, f"expected {draw_id}")

        if expected_count is not None:
            block = root.select_one(".vk-so")
            tokens = re.findall(r"(?<!\\d)\\d{2}(?!\\d)", node_text(block)) if block else []
            check(filename + ":token-count", len(tokens) == expected_count, f"tokens={tokens}")
            if product_class in ("vkt-power", "vkt-lotto"):
                check(filename + ":special-label", "số cuối là số đặc biệt" in body.lower(), "special-number label")
        else:
            block = root.select_one(".vk-bo")
            tokens = re.findall(r"(?<!\\d)\\d{3}(?!\\d)", node_text(block)) if block else []
            check(filename + ":3d-token-structure", len(tokens) >= 20, f"tokens={tokens}")
            if product_class == "vkt-max3d":
                check(filename + ":leading-zero-preserved", "082" in tokens, f"tokens={tokens}")
            check(filename + ":prize-groups", all(label in node_text(block) for label in ("Đặc biệt", "Nhất", "Nhì", "Ba")), "group labels")

        item = next((entry for entry in manifest.get("items", []) if entry.get("bodyFile") == filename), {})
        digest = hashlib.sha256(raw).hexdigest()
        check(filename + ":manifest-hash", item.get("sha256") == digest, f"computed={digest}")

    raw = archive.read("xskt_aggregate.response")
    soup = BeautifulSoup(raw, "html.parser")
    lotto_labels = []
    for table in soup.select("table.result"):
        label = node_text(table.select_one(".kmt") or table)
        if "(13h)" in label or "(21h)" in label:
            lotto_labels.append(label)
    check("xskt:two-lotto-slots", len(lotto_labels) == 2 and any("(13h)" in x for x in lotto_labels) and any("(21h)" in x for x in lotto_labels), str(lotto_labels))
    power_tables = [table for table in soup.select("table.result") if "Số JP2" in node_text(table)]
    check("xskt:power-special", len(power_tables) == 1 and "19" in node_text(power_tables[0]), f"tables={len(power_tables)}")
    check("xskt:max3d-and-pro", len(soup.select("table.max3d")) == 2, f"tables={len(soup.select('table.max3d'))}")

    # Minh Chính result identity is not safely bound to these prize tables yet.
    raw = archive.read("minhchinh_daily.response")
    soup = BeautifulSoup(raw, "html.parser")
    lotto_tables = soup.select("table.table_vietlott.table-lotto")
    check("minhchinh:two-lotto-prize-tables", len(lotto_tables) == 2, f"tables={len(lotto_tables)}")
    return checks

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("capture_zip")
    args = parser.parse_args()
    results = run(args.capture_zip)
    print(f"PASS: {sum(ok for _, ok, _ in results)}/{len(results)} structural checks")
    for name, ok, detail in results:
        print(("PASS" if ok else "FAIL") + " " + name + " — " + detail)
