# LOTOSI — Canonical Source and Data Admission Policy

## Immutable project rules

1. **ONE CANONICAL SOURCE TREE.** The only accepted application source tree is this repository's `main` branch and its accepted Master Baseline. Do not create parallel source trees, duplicate ZIP baselines, or unnecessary branches.
2. **FOUR ACTIVE APPROVED DATA SOURCES.** The fixed source set is VietVuDanh GitHub JSONL, XSKT.com.vn, Minh Chính, and Xổ Số Minh Ngọc (`xosominhngoc.net.vn`).
3. **LOCKED 2-OF-4 VERIFICATION — NON-NEGOTIABLE.** Exactly two matching independent sources out of the four approved providers are sufficient for verification `TRUE`. Any pair may establish quorum; three-of-four and four-of-four are never required. VietVuDanh is the GitHub JSONL base dataset, and each of the other three providers is an independent corroborating source. If VietVuDanh is unavailable for a draw, any matching pair among XSKT, Minh Chính and Minh Ngọc remains sufficient. The implementation constant is permanently fixed at `MINIMUM_PRIMARY_QUORUM = 2`; this value must not be raised, lowered, made configurable, or overridden by product, source, slot, UI, workflow, build variant or runtime settings. The CI Source Guard rejects any code change that alters this literal or bypasses its use in Verification and Training Admission. Changing this invariant is prohibited. `TRUE` means quorum verification only; AI Training Admission still separately requires valid schema, exact raw evidence/provenance, SHA-256 and chronology. A third- or fourth-source disagreement is retained as an audit discrepancy and does not veto an otherwise valid matching pair.
4. **SOURCE ROLE.** VietVuDanh GitHub is the base result dataset; the other three approved providers are independent corroborating sources. All four count equally toward the fixed two-source quorum. No other source may be silently added or promoted.
5. **NO DIRECT OFFICIAL-OPERATOR INGESTION.** The official Vietlott website, domain, API, feed or endpoint must not be used to acquire draw data. This restriction governs ingestion provenance only: it does not exclude Vietlott product results collected from the four approved sources, including the VietVuDanh GitHub dataset. No other excluded legacy provider or endpoint may enter runtime, Canonical History, Feature Store, backtest/OOS, forecasting or AI training.


## Four-source reconciliation contract — 2026-12-20

- The active source set is fixed at four: VietVuDanh GitHub JSONL, XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc.
- VietVuDanh is the base dataset. Its JSONL files provide product, natural Draw ID, date and result payload; the dataset is retrieved from the five fixed product paths in the approved `vietvudanh/vietlott-data` repository.
- Each draw is marked `TRUE` when any two distinct approved sources match the exact product, natural Draw ID, source-confirmed date, Lotto session where applicable, and normalized result. A third or fourth source is optional and cannot veto a matching pair.
- When VietVuDanh has no observation for a draw, two matching HTML providers among XSKT, Minh Chính and Minh Ngọc may establish `TRUE`. When VietVuDanh is present, one matching HTML provider is sufficient to form the pair.
- VietVuDanh JSONL does not publish the Lotto 5/35 session. The parser must bind its Lotto row to `DAY_13` or `NIGHT_21` only when an independent HTML observation has the same product, Draw ID and date. No slot may be inferred from line order or assumed from a date.
- A `TRUE` receipt is immutable and reused. Existing `TRUE` identities are not re-downloaded or re-compared merely because another provider later becomes available. A `PENDING` receipt may be revisited only when new source evidence arrives; no matching pair remains `PENDING` or `CONFLICT` as appropriate.
- A `PENDING`/`CONFLICT` date-session alias for a natural Draw ID remains in the reconciliation audit layer and cannot veto a unique exact-identity `TRUE` established by two independent sources. Canonical admission selects that single TRUE variant and retains the unverified alias only as an audit attempt. If two different date/session variants for the same product and natural Draw ID independently reach `TRUE`, Canonical admission fails closed as genuinely ambiguous.
- The RAW intake limit remains the latest 200 natural Draw IDs per product. Canonical History remains full verified append-only history, and the latest 161 consecutive `TRUE` IDs per stream remain the Training/Feature readiness gate.

## Source-provider boundary — clarification 2026-12-04

LOTOSI's data scope is the draw results of the five Vietlott lottery products listed below. Vietlott identifies the game/operator scope; it is not an ingestion provider for this project. The approved ingestion providers are the VietVuDanh GitHub JSONL repository, XSKT.com.vn, Minh Chính, and Xổ Số Minh Ngọc. Keep these identities separate: (1) product/operator identity — which Vietlott game the draw belongs to; and (2) ingestion-provider identity — the third-party website from which the response bytes were actually retrieved. An approved provider page may display the Vietlott name or logo without changing its provider identity. Every source/provenance field must name the actual approved provider and exact requested/final URL. The Vietlott label may be used as product/operator metadata, but never as a substitute for source provenance.

LOTOSI must fetch and retain evidence only from these four approved providers:
- `raw.githubusercontent.com/vietvudanh/vietlott-data` (five product JSONL files)
- `xskt.com.vn`
- `minhchinh.com` (including its `www` host)
- `xosominhngoc.net.vn`

Do not call, scrape, or use an API/feed hosted by the official Vietlott domain as an ingestion source. Do not mislabel third-party page evidence as official Vietlott evidence. A result displayed by an approved provider remains third-party evidence for a Vietlott product. Each observation and immutable evidence record must identify the actual provider domain and exact page URL; keep the product ID and draw payload tied to the matching Vietlott game without changing or inventing values. This provider rule does not authorize unrelated products or categories.

## Canonical product scope — Vietlott products (XỔ SỐ KIỂU MỸ)

LOTOSI covers these five Vietlott draw products only. Their results may be acquired only from the four approved providers above; do not model them as provincial/station-based regional lottery draws:

| Product ID | Display name | Source-history scan anchor | Canonical slot(s) | Time metadata |
|---|---|---:|---|---|
| POWER_6_55 | Power 6/55 | 2017-08-01 | EVENING | 18:00–18:30 reference window |
| MAX_3D_PRO | Max 3D Pro | 2021-09-14 | EVENING | 18:00–18:30 reference window |
| MEGA_6_45 | Mega 6/45 | 2016-07-20 | EVENING | 18:00–18:30 reference window |
| MAX_3D | Max 3D / Max 3D+ | 2019-04-22 | EVENING | 18:00–18:30 reference window |
| LOTTO_5_35 | Lotto 5/35 | 2025-06-29 | DAY_13, NIGHT_21 | 13:00 and 21:00 source-page sessions |

**LOTOSI has no weekday draw schedule in its product model.** The source-history scan anchor is only the earliest date from which a provider page may be queried; it does not assert that a draw occurred on that date or any later date. Time windows are source-query/identity metadata only, never expected-draw or missing-draw rules. A result must contain a positive natural-number draw ID obtained from approved provider evidence. LOTTO_5_35 DAY_13 and NIGHT_21 remain distinct canonical record slots.

Canonical draw identity must include:
- product ID;
- a positive natural-number draw ID supplied by the provider (missing or non-numeric IDs are invalid; never synthesize an ID from a date);
- source-confirmed local draw date and a timestamp/slot anchor for chronology where available;
- explicit draw slot/session (especially LOTTO_5_35 DAY_13 versus NIGHT_21).

Do not use province, region, station, or regional draw identity as a LOTOSI product key. Adapters must extract only these five approved products from the four approved sources and must reject unrelated lottery categories/pages. For VietVuDanh Lotto 5/35 records, bind the actual session only from an independent HTML observation with the same product, Draw ID and date; never infer 13:00/21:00 from JSONL order. Do not infer a product result from a schedule entry alone.

## Draw-ID sequence is the sole history-completeness rule — 2026-12-11

**Canonical history completeness, missing-draw detection, Coverage and the history-admission gate use only the provider-issued draw IDs. Weekdays, calendar gaps, holidays, publication windows and elapsed time must never generate an expected draw or a missing-draw finding.**

1. Every product has its own independent draw-ID sequence. A valid draw ID is a positive natural number represented by ASCII decimal digits. Normalize numerically for comparison and retain a minimum five-digit, zero-padded display form.
2. Within each product, sort and compare canonical records by numeric draw ID only. The next expected item is the next natural number. Report a missing draw only when an integer between observed IDs is absent; detect duplicate numeric IDs, invalid/non-natural IDs and ID regressions. Timestamps and dates never determine the sequence order.
3. The first provider-confirmed ID is the starting boundary of the collected evidence window; do not invent IDs below it. The largest provider-confirmed ID is the latest frontier. To expand the window, move backward by natural ID, using provider evidence to resolve each requested ID.
4. LOTTO_5_35 DAY_13 and NIGHT_21 remain distinct draw-slot identities and timestamps in canonical records, but their draw IDs form one continuous LOTTO_5_35 product-wide sequence. Do not restart the sequence at a session boundary.
5. Dates and slots remain necessary identity/provenance fields and may be used to construct dated source-page URLs, validate the returned page date, preserve source-provided date/time as provenance only and distinguish the Lotto sessions. They are not a draw-expectation calendar and cannot be used to infer that a result should exist on a date.
6. Source discovery and backfill may inspect calendar dates as provider-page locators. They must not skip weekends or holidays based on any weekday or holiday rule. A structurally valid exact-date page that confirms no result may be recorded as `NOT_PUBLISHED`; a timeout, parse failure, redirect ambiguity or malformed page remains `UNAVAILABLE`/`INVALID`, never a fabricated no-draw result. Only all three dated HTML providers explicitly returning `NOT_PUBLISHED` permit a negative-date checkpoint; the VietVuDanh JSONL dataset is not a negative-publication authority.
6A. A confirmed no-result page checkpoint is a retry optimization only: it expires after 30 days and is then revalidated from all three dated HTML providers. The current local date is never permanently checkpointed as no-draw because a result may appear later on the same day. This expiry policy does not classify a missing draw ID; only the product-wide numeric sequence does that.
7. The exact-draw 2-of-4 rule applies. Provider captures must agree on product, numeric draw ID, source-confirmed date, Lotto slot where applicable and normalized payload. A source disagreement or unavailable provider remains subject to the existing fail-closed quorum rules.
8. The slot/time metadata above is reference and source-query information only. It must not be used by source discovery, sync planning, history coverage, sequence auditing or training history admission to generate expected draws.
9. Do not synthesize draw IDs from dates, weekdays, counters generated locally or missing-number assumptions. Only IDs extracted from approved provider evidence can enter canonical history.

## Result discovery method — direct result-page search — 2026-12-16

- Production backfill searches result pages directly by product and date. It must not crawl HTML anchors, previous-draw links, Draw-ID links, pagination links, or page-to-page navigation.
- Date values are lookup parameters for a provider-published dated result page only. They do not create an expected draw, a missing-draw record, a Draw ID, a session, or a result payload.
- Search every calendar date in the active product's source-history range without using weekday or holiday assumptions. A page with no complete result card is simply a searched page with no parsed result; it is not automatically a `NOT_PUBLISHED` identity.
- Parse every complete, product-matching result card present in the response, including visible history/result-list cards rendered in the same HTML (for Minh Ngọc, `a.vlitem`). For these cards, read only visible Draw ID, date/time and result payload; never open or follow the card `href`. A single page may contain several results and multiple Lotto 5/35 sessions; each card retains its own source-issued Draw ID, date, slot and complete payload.
- Each of the 15 source × product combinations has its own direct result-page search and checkpoint. Minh Chính is not queried through one generic multi-product URL.
- XSKT and Minh Ngọc dated pages remain scoped to their exact product; XSKT Lotto 5/35 13h and 21h queries remain separate requests and separate result slots. The observed XSKT route families are `/xsmega645/ngay-D-M-YYYY`, `/xspower/ngay-D-M-YYYY`, `/xsmax3d/ngay-D-M-YYYY`, `/xsmax3dpro/ngay-D-M-YYYY`, `/xslotto-13h/ngay-D-M-YYYY` and `/xslotto-21h/ngay-D-M-YYYY`. Minh Ngọc uses `/kqxs-{product}-ngay-DD-MM-YYYY`.
- Minh Chính uses a separate dated result URL for each product, following the observed routes: `/xs-mega-645-ket-qua-mega-645-ngay-DD-MM-YYYY.html`, `/xs-power-655-ket-qua-power-655-ngay-DD-MM-YYYY.html`, `/xs-max-3d-ket-qua-max-3d-ngay-DD-MM-YYYY.html`, `/xs-max3d-pro-ket-qua-max3d-pro-ngay-DD-MM-YYYY.html`, and `/xs-lotto-535-ket-qua-lotto-535-ngay-DD-MM-YYYY.html`. A dated Minh Chính Lotto page may contain two result cards for 13:00 and 21:00; parse both from the same immutable raw response with distinct Draw IDs and slots.
- Raw response bytes, requested/final URL, HTTP status, retrieval time, response headers and SHA-256 are appended before the parser result is used for depth calculations.
- A source × product depth count includes only a positive natural Draw ID extracted from a complete result card that passes product schema, date/slot identity and retrieval chronology checks. Link text, anchor labels, DOM link counts, number of pages, and HTTP 200 counts never contribute.
- Target depth is 199–200 consecutive parser-confirmed natural Draw IDs per source × product. This is source-specific parsed result depth, not Canonical TRUE depth. The separate locked 2-of-4 and 161-consecutive-TRUE gates remain unchanged.
- The old link-following history crawler is not a production depth mechanism. Historical link-label metadata may be retained for audit but must not anchor source depth, source quorum readiness, Canonical readiness or AI Training.

## Reconciliation rules

- **LOCKED INVARIANT:** `MINIMUM_PRIMARY_QUORUM = 2` is immutable. Any two distinct active sources out of the four matching the same canonical draw identity and normalized result produce `TRUE`. Manual Refresh may use two unique configured adapters; a third response is optional and cannot veto the matching pair.
- A source with no configured adapter is recorded as `UNAVAILABLE: adapter not configured`, never `NOT_PUBLISHED`. It cannot be counted as a negative publication response or authorize fallback to an older draw.
- Reconcile only records sharing the same product and canonical draw identity, including exact draw date/time and slot.
- A source that is unavailable or has not published a draw is not, by itself, a conflict.
- If at least two approved sources match, set verification `TRUE` and preserve all available source evidence. Training Admission remains a separate gate and is not implied by `TRUE` alone.
- If fewer than two approved sources match, do not mark `TRUE`; keep the record pending/unverified and exclude it from training.
- If a third or fourth source disagrees while two approved sources match, retain the disagreement as an audit discrepancy; do not silently delete the evidence. The 2-of-4 decision remains the admission rule.
- If there is no matching pair, mark pending/conflict as appropriate and exclude from training.
- Every capture must retain source identity, canonical draw identity, retrieved-at time, parser version and SHA-256 evidence. Keep an auditable verification receipt.

## ZIP and baseline handling

`LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip` is a confirmation/reference attachment only. It is not an application source tree and must never be extracted by CI, built from, repackaged, or pushed back to `main`. A future Master package must be generated from the clean, reviewed canonical repository source after all gates pass.

## Platform and engineering constraints

- Android API 30 (Android 11) minimum; do not target Android 10 or earlier.
- Preserve prediction algorithms, AI weights, production pipeline and historical training inputs except the minimal changes required to implement this policy and provenance isolation.
- Preserve no-future-leakage safeguards in backtest/OOS.
- Preserve neural checkpoints and training receipts, including traceability from pipeline execution to training evidence.
- Do not claim an app build, tests or ingestion integration are complete unless actual application source is present and relevant CI evidence passes.

## Repository acceptance gates

- Runtime, test, fixture, configuration, workflow and bundled-data scans must reject prohibited legacy operational identifiers/endpoints/provenance.
- The clean-source scan must not scan its own rule text or historical handoff/report files as runtime code. It must scan every executable, test and data-admission path.
- CI must never populate source from the confirmation ZIP.
- Implement adapters for the three named HTML providers and the VietVuDanh JSONL dataset only after validating their real response formats and parsing contracts.
- Verify 2-of-4 reconciliation with VietVuDanh paired to each HTML provider, two-HTML fallback when VietVuDanh is absent, negative, missing-source and disagreement tests.
- Trace verification/provenance through canonical history, receipts, Feature Store, training, forecasts and backtest/OOS.
- Record actual CI run links, commit SHA, file counts, Kotlin source/test counts and archive SHA-256/CRC in each accepted handoff.


## Primary-source replacement — 2026-12-04

Historical provider-boundary change (2026-12-04): Xổ Số Minh Ngọc, canonical host `xosominhngoc.net.vn`, replaced XoSo.xyz as the third HTML provider. The current four-source quorum is defined above. Confirmed product page paths:
- Lotto 5/35: https://xosominhngoc.net.vn/lotto535
- Mega 6/45: https://xosominhngoc.net.vn/mega
- Power 6/55: https://xosominhngoc.net.vn/power
- Max 3D: https://xosominhngoc.net.vn/max3d
- Max 3D Pro: https://xosominhngoc.net.vn/max3dpro

The old XoSo.xyz enum identity is retained only to decode historical immutable evidence; it is excluded from the active approved-source set and cannot contribute to 2-of-4 verification or training admission. Do not treat old XoSo.xyz evidence as Minh Ngoc evidence. The Minh Ngoc production adapter and live parser fixtures remain pending direct HTTP payload capture and validation.

## Adapter discovery notes — 2026-12-04

The following public page routes and presentation shapes have been observed during source reconnaissance. These are discovery references, not validated production parser contracts or raw-response fixtures.

| Provider | Observed page route | Observed content |
|---|---|---|
| XSKT.com.vn | `https://xskt.com.vn/ngay/3-12-2026` | Aggregate page with Mega 6/45, Power 6/55, Max 3D, Max 3D Pro, Lotto 13h and Lotto 21h sections. Results include draw numbers/IDs and prize data. |
| Minh Chính | `https://www.minhchinh.com/xo-so-dien-toan.html` and dated `/xo-so-dien-toan/DD-MM-YYYY.html` pages | Daily page presents Lotto 5/35, Mega 6/45, Power 6/55, Max 3D and Max3D Pro results; Lotto includes an explicit 13:00/21:00 session. |
| Xổ Số Minh Ngọc | `https://xosominhngoc.net.vn/lotto535` and product routes `/lotto535`, `/mega`, `/power`, `/max3d`, `/max3dpro` | Product pages expose draw IDs, date/time, number tokens and prize-group tables. |

### Parser invariants established from observed pages

- Mega 6/45: exactly six main-number tokens; no special number.
- Power 6/55: six main-number tokens plus one distinct special-number token.
- Lotto 5/35: five main-number tokens plus one distinct special-number token; 13:00 and 21:00 are separate draw slots and identities.
- Max 3D and Max 3D Pro: retain prize-group names and every exact three-character token as strings; never parse these tokens as integers or drop leading zeroes.
- A parser must bind a result to the requested product and draw identity, not merely extract the first six or seven numbers on a page.
- A page that lacks the requested draw, product label, draw ID/date, or required number structure must return an unusable/invalid result; it must not guess from nearby page content.
- Store the exact fetched URL, retrieval timestamp, parser version and SHA-256 of the raw response. The same raw response must be the evidence hashed and stored for admission.

### Remaining gate before production adapter implementation

Historical pre-production gate note (2026-12-04): search-indexed page text and rendered browser extracts were not accepted as raw HTTP fixtures. The current production workflow now retains the three HTML providers' raw responses and five VietVuDanh JSONL datasets with SHA-256 provenance; this historical note does not disable ingestion. Continue adding immutable parser fixtures for changed DOM/JSONL contracts, both Lotto slots, leading-zero 3D cases and anti-bot responses. Training admission remains governed by the current 2-of-4 evidence, schema and chronology checks.

## Cross-provider page-shape validation — 2026-12-04

Additional rendered-page observations (not raw HTTP fixtures):

- XSKT aggregate route exposes distinct links/sections for Mega 6/45, Power 6/55, Max 3D, Max 3D Pro, Lotto 13h and Lotto 21h. Its displayed Lotto result includes six tokens in the order five main values followed by the special value, and the draw identifier includes the session label.
- Xổ Số Minh Ngọc's live results page exposes Lotto 5/35, Mega 6/45, Power 6/55, Max3D and Max3D PRO in separate sections. The observed Lotto section labels the draw number and exact draw timestamp; the displayed six tokens are followed by prize-tier details. Its Max3D section groups tokens by named prize tier.
- Minh Chính dated result pages use a daily page containing multiple product sections. The observed Max 3D result uses prize groups and includes three-character values with leading zeroes (for example, `003`, `090`, and `006` in published result text). This confirms that 3D values must remain strings, not integers.
- Minh Chính dated pages also expose Mega draw ID/date and six result tokens. A dated daily page is not by itself sufficient to identify every product's draw slot; each product section must be independently located and matched to the requested draw identity.

These observations strengthen the normalization contract but do not prove stable HTML selectors or API response schemas. No parser may be promoted to production on the basis of rendered search extracts alone.

## HTTP Age metadata validation — 2026-12-04

- Treat an absent `Age` response header as **metadata missing**, never as `Age: 0` or proof of freshness.
- A present `Age` value must be exactly one non-negative ASCII decimal delta-seconds value after trimming HTTP optional whitespace. Duplicate, comma-combined, signed, fractional, textual, non-ASCII digit or otherwise malformed values are invalid.
- A malformed `Age` response is unusable for source reconciliation: it must not count toward the locked 2-of-4 quorum and must not be appended to immutable evidence. Reconciliation may continue only with other independently valid source captures; fewer than two matching valid sources remains pending and cannot write canonical history.
- A syntactically valid `Age` value is preserved in raw response metadata and immutable evidence exactly as received (apart from the existing header capture normalization); parsing must not overflow or clamp a large numeric value.
- **No maximum acceptable Age/freshness threshold is currently approved.** Do not invent a numeric cutoff or reject a syntactically valid Age solely because it is large. A separate project-owner policy decision must define any future maximum, its source, units, treatment of missing Age, and exception handling before code implements age-based rejection.
- `Cache-Control: no-cache`, `Pragma: no-cache` and `useCaches=false` request revalidation but do not prove the origin generated new content. Capture the actual returned `Age`, `Date`, `ETag`, `Last-Modified` and retrieval time as separate facts where available. Retrieval time alone is not source-content freshness proof.
- Training Admission and canonical history must remain blocked on malformed Age or a missing valid 2-of-4 pair. A quorum `TRUE` by itself is not Training Admission.

## G1 physical-device acceptance boundary — 2026-12-04

- Android Emulator/API 35 tests establish deterministic fixture and SQLite integration only. They do not establish physical-device networking, provider TLS/redirect behavior, or a successful live Manual Refresh.
- G1 live acceptance requires the Debug APK installed on an actual Android 11+ device; one observed run for all five products and six draw slots; the exact identity, date, slot, each source outcome, raw-body SHA-256, retrieval time and response `Age`/cache metadata; and before/after canonical-history counts.
- Test positive cases (two valid matching independent approved sources; third source unavailable; third source dissent) and negative cases (no matching pair; malformed Age; identity/product/slot mismatch; chronology rejection; duplicate refresh; existing-row conflict; provider unavailable). Rejected cases may create an audit record, but must not create or overwrite canonical history.
- Research capture manifests and fixture results are audit/research only. They are not canonical history and must not create a Training Receipt, start AI training, or promote a model.
- The operator must retain screenshots/log export and device/API details for acceptance; no emulator result may be relabelled as physical-device evidence.

## Android signing material security — 2026-12-08

- Do not commit JKS/PKCS12 keystores, Base64-encoded signing files, private signing keys, or signing passwords to the canonical repository.
- The previously committed shared LOTOSI debug keystore and its hard-coded password are compromised because they were present in a public repository. Never use that certificate for new builds or as a release certificate.
- The current debug signing key must be supplied to CI only through repository-scoped GitHub Actions Secrets: `LOTOSI_DEBUG_KEYSTORE_BASE64`, `LOTOSI_SIGNING_STORE_PASSWORD`, `LOTOSI_SIGNING_KEY_PASSWORD`, `LOTOSI_SIGNING_KEY_ALIAS`, and `LOTOSI_DEBUG_CERT_SHA256`.
- CI must reject a partial signing configuration, validate that the keystore and alias can be opened, sign the Debug APK with the supplied key, and compare the resulting APK certificate fingerprint against the separately configured SHA-256 value.
- Local developer builds may use Android's local debug key when no shared debug-signing environment is configured. CI must always require the rotated shared debug-signing secrets.
- Release signing is a separate security boundary. Do not reuse the debug keystore, passwords, alias or certificate for a release build.
- Deleting the old keystore from the current tree does not erase it from earlier Git commits, clones, caches or downloaded artifacts. Treat it as permanently exposed; rotate the key rather than relying on file deletion or history cleanup.


## Vietnam local-time contract — 2026-12-11

- LOTOSI's only business timezone is Asia/Ho_Chi_Minh (ICT, UTC+07:00). Every user-entered date/time, lottery slot, source-page date, target-session date, local cutoff decision, dashboard timestamp and operational handoff timestamp must be interpreted or displayed in this timezone.
- Production code must use the shared LOTOSITime domain contract for local clock/date conversion. Do not rely on the Android device's default timezone or the runner's timezone.
- Persist absolute event instants as Instant / UTC epoch milliseconds. Do not add seven hours to stored epoch values. Convert local calendar date + local slot time to an instant exactly once through the shared timezone contract; convert instants back to local time only for business-date validation and display.
- LOTTO 5/35 slots are local Vietnam time: DAY_13 at 13:00 ICT and NIGHT_21 at 21:00 ICT. The configured result-availability metadata (13:10 and 21:10) is also local ICT.
- Other products' 18:00–18:30 values are publication/draw reference-window metadata in ICT. They are not proof of an exact provider broadcast timestamp and must not be used to synthesize a draw date, expected draw, or missing Draw ID.
- Raw HTTP retrievedAtEpoch, SQLite epoch values and immutable evidence timestamps remain absolute UTC instants. Logs and user-facing reports must render them in ICT and include the timezone where ambiguity is possible.
- Tests must cover 13:00, 21:00 and 18:00 ICT conversions plus a UTC-to-ICT date-boundary case. Any mismatch in product, local date or LOTTO slot fails closed.
