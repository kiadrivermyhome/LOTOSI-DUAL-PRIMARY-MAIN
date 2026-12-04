#!/usr/bin/env python3
"""Historical Lotto 5/35 slot-binding contract checks; offline and read-only.

Usage: python tools/source-audit/test_historical_lotto_slots.py <historical-capture.zip>
Requires beautifulsoup4. This validates observed DOM identity and cross-source
number agreement; it does not write canonical history or authorize training.
"""
import hashlib
import json
import re
import sys
import zipfile
from pathlib import Path
from bs4 import BeautifulSoup

# draw ID, (13h main+special), (21h main+special)
EXPECTED = {
    "29-11-2026": ("01037", ["08", "13", "15", "16", "34", "04"],
                   "01038", ["01", "04", "08", "09", "10", "11"]),
    "30-11-2026": ("01039", ["01", "02", "04", "30", "33", "05"],
                   "01040", ["03", "06", "11", "21", "25", "12"]),
    "01-12-2026": ("01041", ["11", "13", "15", "18", "34", "06"],
                   "01042", ["04", "06", "26", "28", "32", "09"]),
    "02-12-2026": ("01043", ["12", "13", "20", "21", "24", "01"],
                   "01044", ["05", "19", "20", "24", "35", "01"]),
    "03-12-2026": ("01045", ["02", "06", "11", "17", "19", "04"],
                   "01046", ["18", "19", "20", "29", "30", "07"]),
}

def text(node):
    return " ".join(node.get_text(" ", strip=True).split())

def numbers(node):
    return re.findall(r"(?<!\d)\d{2}(?!\d)", text(node))

def main(archive_path):
    with zipfile.ZipFile(archive_path) as archive:
        manifest = json.loads(archive.read("manifest.json"))
        entries = {item.get("bodyFile"): item for item in manifest["items"]}
        checks = 0
        def check(ok, message):
            nonlocal checks
            checks += 1
            if not ok:
                raise AssertionError(message)
            print("PASS", message)

        for date, (id13, nums13, id21, nums21) in EXPECTED.items():
            mn_name = f"minhngoc_lotto_{date}.response"
            raw = archive.read(mn_name)
            digest = hashlib.sha256(raw).hexdigest()
            check(entries[mn_name]["sha256"] == digest, f"{date} Minh Ngoc manifest SHA-256")
            soup = BeautifulSoup(raw, "html.parser")
            articles = soup.select("article.vk.vk-niemyet.vkt-lotto")
            check(len(articles) == 2, f"{date} Minh Ngoc exactly two Lotto article blocks")
            found = {}
            for article in articles:
                body = text(article)
                slot = "13h" if "13 giờ" in body else ("21h" if "21 giờ" in body else None)
                match = re.search(r"Kỳ vé\s*#?(\d{5})", body)
                result = numbers(article.select_one(".vk-so")) if article.select_one(".vk-so") else []
                check(slot is not None and match is not None, f"{date} Minh Ngoc slot and draw identity present")
                check(slot not in found, f"{date} Minh Ngoc unique {slot} block")
                found[slot] = (match.group(1), result)
            check(found.get("13h") == (id13, nums13), f"{date} Minh Ngoc 13h draw/result binding")
            check(found.get("21h") == (id21, nums21), f"{date} Minh Ngoc 21h draw/result binding")

            mc_name = f"minhchinh_daily_{date}.response"
            mc_raw = archive.read(mc_name)
            mc_digest = hashlib.sha256(mc_raw).hexdigest()
            check(entries[mc_name]["sha256"] == mc_digest, f"{date} Minh Chinh manifest SHA-256")
            mc = BeautifulSoup(mc_raw, "html.parser")
            ids = [a.get_text(" ", strip=True).strip().lstrip("#") for a in mc.select("a")
                   if re.fullmatch(r"#?10\d{3}", a.get_text(" ", strip=True).strip())]
            check(id13.lstrip("0") in ids and id21.lstrip("0") in ids,
                  f"{date} Minh Chinh both source draw IDs present")
            check(len(mc.select("table.table_vietlott.table-lotto")) == 2,
                  f"{date} Minh Chinh two Lotto prize tables")

            xskt_name = "xskt_daily_" + date.replace("-11-", "-11-").replace("-12-", "-") + ".response"
            # XSKT uses unpadded day/month in the observed route/file naming.
            day, month, year = date.split("-")
            xskt_name = f"xskt_daily_{int(day)}-{int(month)}-{year}.response"
            xskt_raw = archive.read(xskt_name)
            xskt_digest = hashlib.sha256(xskt_raw).hexdigest()
            check(entries[xskt_name]["sha256"] == xskt_digest, f"{date} XSKT manifest SHA-256")
            xskt = BeautifulSoup(xskt_raw, "html.parser")
            blocks = []
            for table in xskt.select("table.result"):
                label = text(table.select_one(".kmt") or table)
                if "(13h)" in label or "(21h)" in label:
                    slot = "13h" if "(13h)" in label else "21h"
                    m = re.search(r"#(\d{5})", label)
                    result_text = re.search(r"Kết quả\\s+((?:\\d{2}\\s+){5}\\d{2})", text(table))
                    result = result_text.group(1).split() if result_text else []
                    blocks.append((slot, m.group(1) if m else None, result))
            if date == "29-11-2026":
                check(not blocks, "29/11 XSKT missing Lotto blocks explicitly retained as missing evidence")
            else:
                got = {slot: (draw_id, result) for slot, draw_id, result in blocks}
                check(got.get("13h") == (id13, nums13), f"{date} XSKT 13h draw/result binding")
                check(got.get("21h") == (id21, nums21), f"{date} XSKT 21h draw/result binding")

        print(f"PASS: {checks} historical Lotto slot contract checks")
if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Pass the historical capture ZIP path")
    main(Path(sys.argv[1]))
