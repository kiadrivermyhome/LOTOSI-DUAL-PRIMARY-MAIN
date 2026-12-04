# LOTOSI Offline Provider DOM Contract Harness — 2026-12-04

## Result

The offline audit harness was executed against the exact raw capture archive from Actions artifact `15805391902`. A local rerun in this session confirmed the committed harness logic against the archive.

- Result: **29/29 structural checks PASS**
- Negative mutation suite: **6/6 tests PASS** (missing draw ID, wrong product root, missing leading-zero token, tampered SHA-256, missing Lotto slot, missing Minh Chính Lotto table)
- Archive: `LOTOSI-Approved-Provider-Raw-Capture.zip`
- Archive SHA-256: `897b573b0f5f64b371a8958b9dc61dcf49b6ec159116ccb4fe0bb6217b120a00`
- Capture run: [47258186563](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47258186563)
- Harness: `tools/source-audit/run_dom_contract.py`
- Dependency: Python 3 and BeautifulSoup 4

Run locally after downloading and extracting the Actions artifact:

```bash
python -m pip install beautifulsoup4
python tools/source-audit/run_dom_contract.py LOTOSI-Approved-Provider-Raw-Capture.zip
```

## Checks covered

- One unique product-scoped article root for each of the five Minh Ngọc routes.
- Captured draw IDs match the audited capture.
- Mega has six tokens; Power and Lotto have seven/six tokens respectively, with the special-number label present.
- Max 3D and Max 3D Pro each expose at least twenty three-character tokens in the observed group table.
- Max 3D leading-zero token `082` remains a string in the extracted DOM text.
- Required 3D prize-group labels are present.
- Each Minh Ngọc raw body SHA-256 matches its capture manifest entry.
- XSKT contains separate Lotto 13h and 21h identities, a Power special-number row, and two distinct 3D tables.
- Minh Chính contains two Lotto prize tables on the captured daily page.

## Scope and limitations

This is a structural contract smoke test against one raw snapshot, not a production parser test. It does not prove stable CSS selectors, full draw identity association for Minh Chính, historical pagination, all date variants, or correctness across future captures.

The Minh Chính Lotto tables are prize summaries; the result-number block and draw heading are outside those tables. The harness deliberately does not claim a safe result selector for Minh Chính. XSKT product binding also still requires heading-to-table ancestor relationship tests and broader capture coverage.

The harness reads the archive only. It makes no network calls, canonical-history writes, adapter activation, Android INTERNET permission changes, or AI Training admissions. Raw response bodies remain in the short-lived Actions artifact and are not committed as fixtures.

## Negative mutation tests

The companion test file `tools/source-audit/test_dom_contract.py` creates temporary mutated copies of the raw capture archive and asserts that the contract harness rejects each corrupted case. It never modifies the original archive. Run it with:

```bash
python tools/source-audit/test_dom_contract.py LOTOSI-Approved-Provider-Raw-Capture.zip
```

## Next gate

Expand captures to representative dates and all required draw variants, then validate heading/result/prize-table relationships and negative cases. Only after those checks pass may sanitized fixtures and parser contract tests be promoted for production adapter design.
