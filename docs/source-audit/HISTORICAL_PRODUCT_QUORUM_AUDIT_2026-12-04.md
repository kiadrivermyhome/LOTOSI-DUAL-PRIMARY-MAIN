# LOTOSI — HISTORICAL PRODUCT QUORUM AUDIT (04/12/2026)

## Phạm vi và nguồn bằng chứng

Historical raw capture được chạy từ workflow GitHub Actions trên canonical `main`:

- Workflow run: [47292014971](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47292014971)
- Capture artifact ID: `15820540586`
- Artifact: `LOTOSI-Approved-Provider-Historical-Capture`
- ZIP SHA-256: `42f38224c51e221d338ebd8bea541ad4728abd11877664496849596cbc9d381e`
- 48 ZIP members: manifest + 47 response bodies.
- Capture range: 27/11–03/12/2026.
- All 47 raw responses returned HTTP 200. Manifest byte counts and SHA-256 values were validated.

Inventory:
- XSKT: 7 daily aggregate pages + 14 dedicated Lotto slot pages = 21 responses.
- Minh Chính: 7 daily pages.
- Xổ Số Minh Ngọc: 7 dated Lotto pages + 12 scheduled product pages (Mega, Power, Max 3D and Max 3D Pro) = 19 responses.

This is an offline research audit of captured raw response bytes. It does not write to canonical history, create Training Receipts, or authorize Production Ingestion / AI Training.

## Lotto 5/35 — daily sessions 13:00 and 21:00

**244/244 historical slot contract checks PASS.**

Across 27/11–03/12:
- Minh Chính and Minh Ngọc expose both sessions and agree on draw identity, date, main numbers and special number for 14/14 slots.
- XSKT has matching evidence for 12/14 slots.
- For 29/11/2026, the captured XSKT daily and dedicated pages contain no Lotto result block. Both XSKT observations remain explicitly missing; they are not filled from another provider.
- The two 29/11 slots therefore retain a valid 2/3 match from Minh Chính + Minh Ngọc.
- No payload disagreement was observed across the 14 slots.

## Mega, Power, Max 3D and Max 3D Pro — 12 scheduled product draws

**12/12 product draw identities reached exact 2-of-3 payload quorum TRUE.** Eleven identities have 3/3 agreeing sources. One identity has a 2/3 match because XSKT evidence is missing.

| Product | Draw ID | Date | Agreeing sources | Result |
|---|---:|---|---|---|
| Mega 6/45 | 01594 | 27/11/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Mega 6/45 | 01595 | 29/11/2026 | Minh Chính + Minh Ngọc | TRUE; XSKT missing |
| Mega 6/45 | 01596 | 02/12/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Power 6/55 | 01430 | 28/11/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Power 6/55 | 01431 | 01/12/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Power 6/55 | 01432 | 03/12/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Max 3D | 01164 | 27/11/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Max 3D | 01165 | 30/11/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Max 3D | 01166 | 02/12/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Max 3D Pro | 00811 | 28/11/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Max 3D Pro | 00812 | 01/12/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |
| Max 3D Pro | 00813 | 03/12/2026 | XSKT + Minh Chính + Minh Ngọc | TRUE |

Identity comparison uses Product ID, canonical draw ID (minimum five-digit representation), draw date and the product's scheduled draw. The result payload comparison includes all normalized values and preserves every 3D token as a string.

### Max 3D prize-group mapping

The XSKT Max 3D group-label mapping was initially marked provisional in the one-day snapshot audit. This historical capture now validates the same mapping on three distinct draws (#01164, #01165 and #01166), with exact normalized payload agreement across all three active providers on each date.

The parser excludes derived prize-condition rows such as Max 3D+ award conditions, supplementary award conditions and “Trùng …” count rows. Those values are not draw-result groups and must never be included in the 3D payload. Leading-zero tokens remain strings.

This multi-date evidence removes the previous research-only `CANDIDATE` classification for the Max 3D #01166 snapshot identity. It does not, by itself, certify production HTTP adapters or selector stability for every date.

## CI result and interpretation

- Historical capture and validation workflow: **PASS**.
- Lotto historical slot contracts: **244/244 PASS**.
- Historical product quorum: **12/12 TRUE**.
- XSKT missing evidence for Mega #01595 and the two Lotto slots on 29/11 remains explicitly missing; no replacement evidence was used.
- No canonical history writes, dataset snapshots, admission receipts, training runs, or model checkpoints were created by this audit.

## Remaining production gate

- `PrimarySourceAdapter` remains an interface; concrete production HTTP adapters are not yet connected.
- The historical parser checks are research/audit tooling against bounded captured pages, not a production-ready network adapter contract for every product and future date.
- `ManualRefreshCoordinator` is not wired to three live adapters in `AppContainer`; Manual Update remains disabled.
- AI Training remains disabled behind the current non-production executor.

Next: promote reviewed sanitized raw fixtures into parser contract tests, implement and validate the concrete adapters, then wire Manual Refresh behind the unchanged 2/3 + evidence + admission gates. Keep one canonical `main`; do not create another branch or baseline.
