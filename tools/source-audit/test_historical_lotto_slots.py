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

EXPECTED = {
    "27-11-2026": ("01033", ["03", "12", "18", "28", "33", "07"],
                   "01034", ["02", "13", "23", "32", "33", "08"]),
    "28-11-2026": ("01035", ["01", "09", "12", "26", "34", "10"],
                   "01036", ["01", "16", "25", "28", "31", "12"]),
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


def node_text(node):
    return " ".join(node.get_text(" ", strip=True).split())


def numbers(node):
    return re.findall(r"(?<!\d)\d{2}(?!\d)", node_text(node))


def parse_minchinh_blocks(raw):
    soup = BeautifulSoup(raw, "html.parser")
    parsed = {}
    for content in soup.select("div.content_vl"):
        block = content.parent
        title = block.select_one(".title") if block else None
        identity = content.select_one(".ngay")
        result = content.select_one(".box_ketqua")
        if not title or "Lotto 5/35" not in node_text(title):
            continue
        if not identity or not result:
            continue
        identity_text = node_text(identity)
        draw_match = re.search(r"kỳ\s*#?(\d{1,5})", identity_text, re.IGNORECASE)
        date_match = re.search(r"(\d{2}/\d{2}/\d{4})", identity_text)
        time_match = re.search(r"(13:00|21:00)", identity_text)
        tokens = [
            span.get_text(strip=True)
            for span in result.select("span.ball_lotto, span.ball_lotto_2")
        ]
        if not draw_match or not date_match or not time_match:
            continue
        slot = "13h" if time_match.group(1) == "13:00" else "21h"
        parsed[slot] = {
            "sourceDrawId": draw_match.group(1),
            "date": date_match.group(1),
            "numbers": tokens,
            "hasPrizeTable": content.select_one("table.table-lotto") is not None,
        }
    return parsed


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

        for item in manifest["items"]:
            body_file = item.get("bodyFile")
            if body_file and item.get("sha256"):
                raw_body = archive.read(body_file)
                check(len(raw_body) == item.get("bodyBytes"),
                      f"{body_file} manifest byte count")
                check(hashlib.sha256(raw_body).hexdigest() == item["sha256"],
                      f"{body_file} manifest SHA-256")

        for date, (id13, nums13, id21, nums21) in EXPECTED.items():
            expected_date = "/".join((date[:2], date[3:5], date[6:]))
            mn_name = f"minhngoc_lotto_{date}.response"
            mn_raw = archive.read(mn_name)
            check(entries[mn_name]["sha256"] == hashlib.sha256(mn_raw).hexdigest(),
                  f"{date} Minh Ngoc manifest SHA-256")
            mn = BeautifulSoup(mn_raw, "html.parser")
            articles = mn.select("article.vk.vk-niemyet.vkt-lotto")
            check(len(articles) == 2, f"{date} Minh Ngoc exactly two Lotto article blocks")
            found = {}
            for article in articles:
                body = node_text(article)
                slot = "13h" if "13 giờ" in body else ("21h" if "21 giờ" in body else None)
                match = re.search(r"Kỳ vé\s*#?(\d{5})", body, re.IGNORECASE)
                result_node = article.select_one(".vk-so")
                result = numbers(result_node) if result_node else []
                check(slot is not None and match is not None,
                      f"{date} Minh Ngoc slot and draw identity present")
                check(slot not in found, f"{date} Minh Ngoc unique {slot} block")
                found[slot] = (match.group(1), result, expected_date in body)
            check(found.get("13h") == (id13, nums13, True),
                  f"{date} Minh Ngoc 13h draw/result/date binding")
            check(found.get("21h") == (id21, nums21, True),
                  f"{date} Minh Ngoc 21h draw/result/date binding")

            mc_name = f"minhchinh_daily_{date}.response"
            mc_raw = archive.read(mc_name)
            check(entries[mc_name]["sha256"] == hashlib.sha256(mc_raw).hexdigest(),
                  f"{date} Minh Chinh manifest SHA-256")
            mc_blocks = parse_minchinh_blocks(mc_raw)
            check(set(mc_blocks) == {"13h", "21h"},
                  f"{date} Minh Chinh has exactly both Lotto draw blocks")
            for slot, expected_id, expected_numbers in (
                ("13h", id13, nums13), ("21h", id21, nums21)
            ):
                item = mc_blocks.get(slot, {})
                check(item.get("sourceDrawId", "").lstrip("0") == expected_id.lstrip("0"),
                      f"{date} Minh Chinh {slot} source Draw ID")
                check(item.get("date") == expected_date,
                      f"{date} Minh Chinh {slot} date binding")
                check(item.get("numbers") == expected_numbers,
                      f"{date} Minh Chinh {slot} result binding")
                check(item.get("hasPrizeTable") is True,
                      f"{date} Minh Chinh {slot} scoped prize table")

            day, month, year = date.split("-")
            xskt_name = f"xskt_daily_{int(day)}-{int(month)}-{year}.response"
            xskt_raw = archive.read(xskt_name)
            check(entries[xskt_name]["sha256"] == hashlib.sha256(xskt_raw).hexdigest(),
                  f"{date} XSKT manifest SHA-256")
            xskt = BeautifulSoup(xskt_raw, "html.parser")
            blocks = []
            for table in xskt.select("table.result"):
                label_node = table.select_one(".kmt")
                label = node_text(label_node or table)
                if "(13h)" not in label and "(21h)" not in label:
                    continue
                slot = "13h" if "(13h)" in label else "21h"
                draw_match = re.search(r"#(\d{5})", label)
                result_match = re.search(
                    r"Kết quả\s+((?:\d{2}\s+){5}\d{2})",
                    node_text(table),
                    re.IGNORECASE,
                )
                result = result_match.group(1).split() if result_match else []
                blocks.append((slot, draw_match.group(1) if draw_match else None, result))

            got = {slot: (draw_id, result) for slot, draw_id, result in blocks}
            if date == "28-11-2026":
                # The current raw capture returns HTTP 200 for the XSKT daily
                # and dedicated routes but no Lotto result blocks. Treat this
                # as missing evidence for this capture; never reconstruct it
                # from another provider or an older artifact.
                if not blocks:
                    for slot in ("13h", "21h"):
                        check(got.get(slot) is None,
                              f"28/11 XSKT daily {slot} evidence is absent in this capture")
                        direct_name = f"xskt_lotto_{slot}_{date}.response"
                        direct = BeautifulSoup(archive.read(direct_name), "html.parser")
                        direct_blocks = [
                            table for table in direct.select("table.result")
                            if f"({slot})" in node_text(table)
                        ]
                        check(not direct_blocks,
                              f"28/11 XSKT dedicated {slot} has no result block in this capture")
                else:
                    # Partial availability or changed identity is a hard failure.
                    for slot, expected_id, expected_numbers in (
                        ("13h", id13, nums13), ("21h", id21, nums21)
                    ):
                        check(got.get(slot) == (expected_id, expected_numbers),
                              f"28/11 XSKT daily {slot} identity/result binding")
                        direct_name = f"xskt_lotto_{slot}_{date}.response"
                        direct = BeautifulSoup(archive.read(direct_name), "html.parser")
                        direct_blocks = [
                            table for table in direct.select("table.result")
                            if f"({slot})" in node_text(table)
                        ]
                        direct_records = []
                        for table in direct_blocks:
                            label = node_text(table.select_one(".kmt") or table)
                            draw_match = re.search(r"#(\d{5})", label)
                            result_match = re.search(
                                r"Kết quả\s+((?:\d{2}\s+){5}\d{2})",
                                node_text(table), re.IGNORECASE
                            )
                            direct_records.append((
                                draw_match.group(1) if draw_match else None,
                                result_match.group(1).split() if result_match else []
                            ))
                        check(direct_records == [(expected_id, expected_numbers)],
                              f"28/11 XSKT dedicated {slot} identity/result binding")
            elif date == "29-11-2026":
                # The current immutable capture contains both historical slots.
                # Validate exact identity and payload on the daily page and each
                # dedicated slot page; do not treat the earlier missing-status
                # assumption as authoritative.
                check(len(blocks) == 2 and set(got) == {"13h", "21h"},
                      "29/11 XSKT daily page contains exactly both Lotto slots")
                for slot, expected_id, expected_numbers in (
                    ("13h", id13, nums13), ("21h", id21, nums21)
                ):
                    check(got.get(slot) == (expected_id, expected_numbers),
                          f"29/11 XSKT daily {slot} identity/result binding")
                    direct_name = f"xskt_lotto_{slot}_{date}.response"
                    direct = BeautifulSoup(archive.read(direct_name), "html.parser")
                    direct_records = []
                    for table in direct.select("table.result"):
                        label = node_text(table.select_one(".kmt") or table)
                        if f"({slot})" not in label:
                            continue
                        draw_match = re.search(r"#(\d{5})", label)
                        result_match = re.search(
                            r"Kết quả\s+((?:\d{2}\s+){5}\d{2})",
                            node_text(table), re.IGNORECASE
                        )
                        direct_records.append((
                            draw_match.group(1) if draw_match else None,
                            result_match.group(1).split() if result_match else []
                        ))
                    check(direct_records == [(expected_id, expected_numbers)],
                          f"29/11 XSKT dedicated {slot} identity/result binding")
            elif date == "01-12-2026":
                check(got.get("13h") == (id13, nums13),
                      "01/12 XSKT 13h current identity/result binding")
                check(got.get("21h") == (id21, nums21),
                      "01/12 XSKT 21h current identity/result binding")
            else:
                check(got.get("13h") == (id13, nums13),
                      f"{date} XSKT 13h draw/result binding")
                check(got.get("21h") == (id21, nums21),
                      f"{date} XSKT 21h draw/result binding")

        print(f"PASS: {checks} historical Lotto slot contract checks")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Pass the historical capture ZIP path")
    main(Path(sys.argv[1]))
