# LOTOSI Primary Source Readiness — 2026-12-04

## Scope
This assessment covers only the five approved XỔ SỐ KIỂU MỸ products:
- Power 6/55
- Max 3D Pro
- Mega 6/45
- Max 3D
- Lotto 5/35 (13:00 and 21:00 are separate draws)

The fixed primary trio remains XSKT.com.vn, Minh Chính and XoSo.xyz. This assessment does not promote or substitute any source.

## Public page inspection

### XSKT.com.vn
- Observed page: https://xskt.com.vn/kqxs-vietlott
- Page title identifies Vietlott results and lists Mega 6/45, Power 6/55, Max 3D, Max 3D Pro, Lotto 13h and Lotto 21h.
- Retrieved content includes draw identifiers and results for multiple product types, and separately labels Lotto 13h and Lotto 21h.
- This is sufficient to define a candidate page boundary for parser research, not sufficient by itself to certify a production adapter.
- Inspection reference: web search result for https://xskt.com.vn/kqxs-vietlott, accessed 2026-12-04.

### Minh Chính
- Observed dated page pattern: https://www.minhchinh.com/xo-so-dien-toan/01-12-2026.html
- Retrieved content shows dated draw results with draw IDs for Power 6/55 and Max 3D Pro; other inspected dates show Lotto 5/35 with an explicit 13:00 session, Mega 6/45 and Max 3D.
- Candidate page boundary is the dated xo-so-dien-toan page. The 21:00 Lotto session and all five products must be separately confirmed across representative dates before parser acceptance.
- Inspection references:
  - https://www.minhchinh.com/xo-so-dien-toan/01-12-2026.html
  - https://www.minhchinh.com/xo-so-dien-toan/11-09-2026.html
  - https://www.minhchinh.com/xo-so-dien-toan/15-09-2026.html

### XoSo.xyz
- Observed product pages:
  - https://xoso.xyz/ket-qua-xo-so-mega-645-kqxs-mega
  - https://xoso.xyz/ket-qua-xo-so-power-655-kqxs-power
  - https://xoso.xyz/ket-qua-xo-so-max3d-kqxs-max3d
  - https://xoso.xyz/ket-qua-xo-so-max3d-pro-kqxs-max3dpro
  - https://xoso.xyz/ket-qua-xo-so-lotto-535-kqxs-lotto535
- The accessible Mega and Max3D Pro pages exposed historical entries from 2025 in the inspected extraction. The homepage extraction showed a Lotto 5/35 13:00 draw but did not establish fresh results for every approved product or the distinct 21:00 Lotto session.
- Freshness and complete five-product coverage are NOT established. Treat XoSo.xyz as configured primary identity but its observation as unavailable/insufficient until live, current, same-draw content is verified. Do not lower the 2-of-3 threshold or silently replace this source.

## Acceptance gate before production ingestion
For each of the five products, capture the exact same draw identity from all three sources, including:
- product;
- draw number/ID;
- local draw date;
- draw slot (Lotto 13:00 versus 21:00);
- full winning result, preserving leading zeroes and special/bonus number distinction;
- source URL, retrieval timestamp, parser version and SHA-256 of raw evidence.

Create sanitized, immutable fixtures only after the same draw has been independently inspected on each site. Parser tests must include leading-zero cases, bonus-number separation, partial/unpublished results, wrong product/date/session, duplicate/conflicting source observations and stale pages.

No source adapter is production-ready based on page discovery alone. No result may enter canonical history, Feature Store or AI Training until exact-identity 2-of-3 verification returns TRUE and provenance/schema/chronology checks pass.

## Current decision
- XSKT.com.vn: candidate page identified; parser validation pending.
- Minh Chính: dated page pattern identified; per-product/session parser validation pending.
- XoSo.xyz: freshness/coverage not established; fail closed for any draw lacking current same-draw evidence.
- Production adapters: NOT IMPLEMENTED.
- AI-training admission: unchanged; strict 2-of-3 primary-source quorum.
