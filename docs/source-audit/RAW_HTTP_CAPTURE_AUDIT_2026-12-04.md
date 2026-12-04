# LOTOSI Raw HTTP Capture Audit — 2026-12-04

## Capture execution

- Workflow: `.github/workflows/source-raw-capture.yml`
- Run: [47258186563](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47258186563)
- Result: **SUCCESS**
- Captured responses: **7/7**
- Artifact: `LOTOSI-Approved-Provider-Raw-Capture`
- Artifact ID: `15805391902`
- Artifact archive SHA-256: `897b573b0f5f64b371a8958b9dc61dcf49b6ec159116ccb4fe0bb6217b120a00`
- Artifact retention: 7 days from 2026-12-04
- Capture commit: `0769e1e6fb1006706d820b0285509252ed973d7f`

The downloaded archive was inspected. Each response body's SHA-256 was recomputed and matched the corresponding manifest value. All seven HTTP responses returned status 200 and HTML content types.

## Captured response inventory

| Provider | Capture | Bytes | SHA-256 |
|---|---|---:|---|
| XSKT | `xskt_aggregate.response` | 42,863 | `53ab510c326503c08417868e37f500135c76711acc64dcb6aacd52d4134a754a` |
| Minh Chính | `minhchinh_daily.response` | 251,149 | `37fcd4b75f164546ccf1b086f51d897c6e999836179dc88e038f558c56a61b87` |
| Minh Ngọc | `minhngoc_lotto535.response` | 123,382 | `a532b99763921272363c7ccc41098dddbb1551d8ea5de0b74f8254ed7d5d74d8` |
| Minh Ngọc | `minhngoc_mega.response` | 119,231 | `5220ee8e8d8135d4bda0d269236df60499ab3d4ead9e8c2c63af7bbe4aa271ff` |
| Minh Ngọc | `minhngoc_power.response` | 126,243 | `1c0778b53e48e1932ed46aec71485c432de6990d8d2ab3c0324b41e61d9f210b` |
| Minh Ngọc | `minhngoc_max3d.response` | 112,904 | `e6387532784e631b07c4a7ba244388a5711503e3faa2ce2b65acca604dbbf75b` |
| Minh Ngọc | `minhngoc_max3dpro.response` | 112,576 | `c7bd48ea2c6f0f1c5dd9ce798beabb6ff45e013f4c840b5e24871f65e4f9e166` |

## Initial raw-body observations

- XSKT aggregate response is an HTML document and exposes multiple product sections, including 3D results. It requires section-scoped parsing; a page-wide number scan is unsafe.
- Minh Chính daily response contains two separate Lotto 5/35 draw sections on the captured date, with explicit 13:00 and 21:00 labels and distinct draw identifiers. The parser must preserve both sessions independently.
- Minh Ngọc Lotto 5/35 response is a dedicated product page. The captured visible result includes a draw date/time and a six-token result sequence; the parser must still validate the exact five-main-plus-special structure and draw identity.
- Minh Ngọc Mega, Power, Max3D and Max3D PRO responses are separate product routes. Product-specific DOM inspection is still required before defining selectors and result extraction.
- The Minh Chính body contains a nonstandard `data-arp-injected` attribute on the root HTML element. Treat this as an environment/browser-injected marker until its origin is established; do not use it as a parser signal.

## Acceptance limitations

These are genuine HTTP response bodies, not rendered search extracts. However, this first capture is **discovery evidence only**:

1. The seven files are retained in a short-lived GitHub Actions artifact, not committed as fixtures.
2. The captured pages are a single time snapshot. They do not yet prove stable selectors, historical pagination, or all draw variants.
3. The current capture set has only one Minh Chính aggregate daily page and one XSKT aggregate page. Product-specific extraction and cross-provider identity matching remain unproven.
4. No sanitized fixture review, parser contract tests, or 2-of-3 reconciliation tests have passed from these captured bodies.
5. Raw capture does not make any result eligible for canonical history or AI training.

Do not enable production adapters, INTERNET permission, canonical ingestion, or AI Training from this audit alone. Next gate: inspect DOM structure by product and provider, establish exact product/draw selectors and 3D prize-group mappings, then create reviewed sanitized fixtures and parser tests. Keep provider attribution, exact URL, retrieval time, parser version and raw-body SHA-256 bound to every observation.

## Source boundary

The capture workflow uses only the three approved third-party provider domains: `xskt.com.vn`, `minhchinh.com`, and `xosominhngoc.net.vn`. It does not fetch from the official Vietlott domain. Product labels appearing on provider pages do not change provider identity.
