# LOTOSI Server-Side RAW Evidence Lake — Phase 1

## Current production method — direct result search (2026-12-16)

The production workflow searches dated result pages directly for the five approved
Vietlott products on the three HTML providers and retrieves five fixed VietVuDanh
GitHub JSONL datasets. It does not follow HTML anchors, previous-draw navigation,
Draw-ID links or pagination links.

- XSKT: product/date result pages; Lotto 5/35 uses separate 13h and 21h result pages.
- Minh Ngọc: product/date result pages; the parser reads the current result article and all visible `a.vlitem` history-result cards in the same response. It reads card text only and never requests the card `href`.
- Minh Chính: one dated result page per product; the Lotto 5/35 page can contain two result cards (13:00 and 21:00), which are parsed as separate draw identities.
- Calendar dates are page-query locators only. A date with no result card is not a missing draw and does not create an expected Draw ID.
- Only complete parsed result cards contribute to per-source/product depth. Link text, link counts, page counts and HTTP 200 responses never contribute.
- Search continues backwards until each source/product has at least 199 consecutive parser-confirmed natural Draw IDs or its documented scan anchor is reached.
- The existing exact-identity 2-of-4 verifier and 161-consecutive-TRUE Canonical/Data Pool gate remain unchanged.

The former `lotosi_history_crawl.py` link-following experiment is superseded and
is not part of the production ingestion workflow. Link-derived Draw ID labels
must not anchor depth, quorum readiness or Canonical readiness.


This collector runs on GitHub Actions (Ubuntu) and persists a versioned,
append-only raw archive in the GitHub Release **`raw-evidence-lake-current`**.
It is deliberately independent from Android, APK UI and WorkManager.

## Product/operator identity versus ingestion-provider identity

LOTOSI stores draw results for the five Vietlott products in the canonical product
scope. **Vietlott is the game/operator identity, not an ingestion provider.**
The actual evidence providers are VietVuDanh GitHub JSONL, XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc.
A third-party page may display the Vietlott name or logo; its evidence provenance
must still identify the provider host that served the captured bytes. The
collector's exact HTTPS host allowlist rejects direct official-operator URLs.
This distinction does not change product IDs, result payloads, the provider roster
or the existing 2-of-4 verification rule.

## Approved source boundary

Exactly 15 previously observed HTML discovery-index URLs are configured: five
products each from XSKT, Xổ Số Minh Ngọc and Minh Chính. Five additional fixed
VietVuDanh JSONL dataset URLs provide the base product history. The three HTML
hosts are used for direct dated result-page queries, using fixed provider/product
route patterns observed in source pages and verified historical captures. HTTPS
hosts and every redirect are allowlisted. No HTML href is followed or treated as
a query target.

## Persisted evidence

Each changed response is retained as original bytes with source, product,
capture role, requested/final URL, HTTP status, retrieval time, allowlisted
response headers, byte count and SHA-256. Duplicate detection is scoped to
source + product + role + body SHA-256; equal bytes from two different providers
remain two provenance records. ETag and Last-Modified support conditional GET.
HTTP 304 reuses the previous raw body. 403, 429, 5xx and transport errors remain
unparsed and activate a cooldown. Cookie and authorization response headers are
not stored.

The workflow reads and verifies the existing archive before append. It uploads a
content-addressed ZIP first, then advances the stable manifest pointer. This is
durable GitHub Release storage, not a short-lived Actions artifact.

## Explicit non-goals in Phase 1

- No inference of Draw IDs or result payloads from dates, schedules, counters or links.
- No HTML-link traversal or pagination crawling.
- No Canonical TRUE decision in the RAW collector itself; 2-of-4 reconciliation remains downstream.
- No Canonical SQLite rows, no `data-pool-current` release, no APK or AI changes.

Every capture carries `parserStatus=NOT_APPLIED`,
`quorumStatus=NOT_EVALUATED` and `canonicalAdmission=false`. The raw release
must never be imported by APK or AI Training. The next phase must integrate the
existing provider-specific parser and exact-identity 2-of-4 verifier before a
real Canonical database can be built. The existing Data Pool builder's
161-consecutive-TRUE-per-stream gate remains unchanged.

## Offline tests

```bash
python -m compileall -q tools/server-ingestion
python -m unittest discover -s tools/server-ingestion -p 'test_*.py' -v
```


## Legacy Phase 2 — Link-following experiment (superseded 2026-12-16)

Historical design record only: this link-following experiment has been removed from the production workflow. The current workflow runs `lotosi_result_search.py` and does not follow anchors or use link labels for depth. The following bullets describe the retired prototype only; they are not current behavior, acceptance criteria or a depth source.

Provider-specific behavior:

- **XSKT:** each 200-day index already exposes 200 issue/result links for the product. The crawler records the linked Draw ID/date/slot labels and the 200-ID contiguous candidate count from that raw index; it does not issue 200 redundant detail requests.
- **Minh Ngọc:** follows the product result links and the provider's visible previous-draw navigation. The Draw ID parser stops before an adjacent displayed date so a label such as `Kỳ #0160011/12/2026` is not treated as one oversized ID.
- **Minh Chính:** follows the daily result-page URLs listed in the mini-history table. A date URL can represent both Lotto 5/35 sessions; the date table's 13h/21h labels are retained separately, while the result-card link title supplies its exact date/session alongside the provider-issued Draw ID.

The crawler validates HTTPS source identity and product-specific route shape, but does not manufacture date routes, query parameters, pagination cursors or IDs. Per source/product stream it fetches at most four detail URLs per scheduled run and persists the remaining exact URLs in `historyCrawl.pendingUrls`. Cooldown and retry state is stored per observed URL. HTTP 200 anti-bot/challenge pages are retained as `UNPARSED_HTTP_RESPONSE`, placed on cooldown and kept pending for a later attempt; they do not count as Draw IDs.

Every extracted ID/date/session is explicitly labelled `UNVERIFIED_PROVIDER_LINK_LABELS`. These are link-label candidates, not parsed result records and not Canonical identities. Raw pages retain their own URL, HTTP status, timestamp, response headers, byte count and SHA-256. This phase creates zero Canonical rows, performs no 2-of-4 quorum decision, publishes no `data-pool-current` and cannot start AI training.

The 199–200 contiguous-ID target is reported only as a *linked candidate depth* diagnostic. Passing it is not proof that 199–200 valid result pages or 161 verified Canonical draws exist. The existing Data Pool builder remains the sole publication gate: at least 161 consecutive TRUE canonical records per required stream, each with at least two independent active-source evidence references and matching immutable raw blobs.

New regression coverage includes XSKT 200-link extraction, Minh Ngọc adjacent ID/date labels, Minh Chính two-session date links and ID/title metadata, provider/product URL rejection, HTTP 200 challenge retention/retry, and checkpoint continuation.

Manual test commands:

```bash
python -m compileall -q tools/server-ingestion
python -m unittest discover -s tools/server-ingestion -p 'test_*.py' -v
```


## Phase 3 — GitHub-side DOM parsing and exact 2-of-4 reconciliation

The ingestion workflow now persists the RAW Evidence Lake first, then runs
`lotosi_server_parser.py` over the same SHA-256-verified archive. Parser logic
is implemented independently in Python on GitHub, but it follows the existing
Android provider DOM contracts and the existing two-of-four verifier rules:

- The three HTML adapters are XSKT, Minh Chính and Minh Ngọc; VietVuDanh is the fourth JSONL source and base dataset.
- Identity is Product ID + provider-issued natural Draw ID + Hanoi local draw
  date + exact session slot. Lotto 5/35 DAY_13 and NIGHT_21 are separate
  identities in the same combined product stream.
- Result payload validation is identical to the LOTOSI product schema:
  Mega 6/45 = six unique mains; Power 6/55 = six unique mains plus a distinct
  special; Lotto 5/35 = five unique mains plus independent 1–12 special; Max
  3D/Max 3D Pro = exact 2/4/6/8 groups of three-digit strings. Three-digit
  leading zeroes and repeated prize lots are preserved.
- A result becomes source-quorum TRUE when any two distinct active providers
  agree on the full normalized result for the exact same identity. VietVuDanh
  may pair with any one HTML source; when its row is absent, two HTML sources
  may pair with each other.
  One dissenting source is retained. Conflicting duplicate observations from
  one source make that source unusable. No matching pair is CONFLICT; fewer
  than two usable agreeing providers is PENDING.
- Every admitted source observation is encoded with the production
  `FileImmutableEvidenceRepository` V4 binary format. Metadata record IDs and
  raw-body IDs are SHA-256 content-addressed and read-back validated by the
  existing Data Pool builder.

The output is deliberately a separate source-reconciliation staging package
under GitHub Release **`source-reconciliation-current`**. It contains V4
evidence records, content-addressed raw blobs and a reconciliation report.
It does **not** contain `database/lotosi-canonical-history.db`. Its manifest
hard-codes `canonicalRowsCreated=0`, `canonicalDatabaseReady=false` and
`dataPoolReady=false`. The production `data-pool-current` Release is not
modified by this phase, and the APK/AI Training have no access to this staging
package.

### First live-index parser baseline (offline, source-captured fixture)

The 15 SHA-256-verified production-UA index pages currently used by Android CI
were parsed as an offline contract baseline:

- 1,009 provider observations from the captured index DOM.
- 999 distinct Product ID / Draw ID / local date / slot identities.
- 5 identities reached 3-of-3 TRUE (one latest observed identity per product).
- 994 identities are PENDING; 0 CONFLICT were observed in that fixture.
- One XSKT Lotto candidate (#00964) was explicitly rejected because its result
  cell contained seven tokens instead of the required five main numbers plus
  one special number. The token list was not guessed, truncated or rewritten.

This is **not** a 161-draw readiness result and is not a production RAW-Lake run.
The index capture is only a parser baseline. Full deep-history pages must still
be fetched, parsed and reconciled to establish at least 161 consecutive TRUE
Draw IDs in each of the five required streams. The existing Data Pool builder
then separately validates the complete evidence references, raw-body hashes,
SQLite schema and chronology before a Canonical Data Pool may be published.

Offline parser tests:

```bash
python -m compileall -q tools/server-ingestion
LOTOSI_LIVE_INDEX_FIXTURE=/path/to/LOTOSI_Live_Discovery_Index_Fixtures.bin \
  python -m unittest discover -s tools/server-ingestion -p 'test_lotosi_server_parser.py' -v
python tools/server-ingestion/lotosi_server_parser.py \
  --live-index-fixtures /path/to/LOTOSI_Live_Discovery_Index_Fixtures.bin
```


## Latest-TRUE window anchor

The 161-consecutive-TRUE diagnostic is anchored at the **highest provider-observed natural Draw ID**, not at the highest TRUE row. The anchor set includes parsed identities, rejected result-card IDs, and Draw ID labels already observed by the RAW history crawler. The latter two are unverified labels and can only block readiness; they can never create a TRUE vote.

This prevents a stale run of 161 older TRUE draws from passing while a newer observed Draw ID is still PENDING, CONFLICT, incomplete, or rejected. The report exposes both `latestObservedDrawId` and `latestTrueDrawId`; `latestContiguousTrueDrawCount` counts down from the former. A source-quorum window becomes ready only when all 161 natural IDs beginning at the latest observed ID are TRUE without a gap.

This is still only a source-quorum coverage diagnostic. Canonical SQLite, Data Pool publication, APK synchronization and AI training remain blocked until the separate canonical evidence/provenance gate has been implemented and passed.


## Phase 3 — Canonical SQLite v3 builder (strictly gated)

`lotosi_canonical_sqlite_builder.py` builds the single database file consumed by the Android canonical-history repository. It uses the production schema unchanged:

- `canonical_draws`
- `canonical_draw_evidence`
- `source_reconciliation_audits`
- `source_reconciliation_source_audits`

The schema remains SQLite `user_version=3`. Product routing uses the existing LOTOSI pool IDs; Lotto 5/35 remains one natural-ID stream across DAY_13 and NIGHT_21. The database stores only TRUE rows, with evidence references for the exact agreeing pair/trio. PENDING and CONFLICT identities and their source outcomes remain in the two append-only reconciliation audit tables. Dissenting/unusable observations remain in evidence staging and source audit; they are not inserted into canonical evidence links.

Before the first SQLite write, the builder requires all five stream windows to contain 161 consecutive TRUE natural Draw IDs beginning exactly at the latest provider-observed ID. A stale older TRUE run cannot pass if a newer observed, rejected, PENDING or CONFLICT ID exists. Duplicate natural Draw IDs mapped to more than one date/session block the whole build.

The server builder also mirrors the relevant Kotlin `EvaluateStoredTrainingAdmissionUseCase` / `TrainingAdmissionPolicy` checks for every TRUE identity: recompute the source decision, exactly one selected observation for each agreeing source, exact normalized payload match, non-empty raw body, SHA-256 and byte-count match, HTTP 200 HTML, HTTPS provider provenance, parser-version presence and retrieval chronology. Duplicate same-source observations among the agreeing pair are rejected rather than silently discarded. The resulting audit still records `training_eligible=0`; this is historical Canonical admission, not AI training authorization.

After SQLite creation, the builder packages the DB and V4 metadata/raw blobs into a temporary validation backup and runs the existing production `tools/data-pool/build_data_pool.py` validator. Only if that validator returns `READY` does the job upload `LOTOSI-Canonical-Data-Pool-Staging`. The existing `publish-data-pool.yml` remains a separate main-only manual Release publisher; the ingestion job never publishes `data-pool-current` automatically.

Offline regression tests create a synthetic 161-row window for each of the five streams, verify the exact SQLite v3 tables and audit behavior, and pass the same production Data Pool validator. These synthetic draws are test fixtures only and are never inputs to the live RAW Lake or any Release.

Commands:

```bash
python -m compileall -q tools/server-ingestion
python -m unittest discover -s tools/server-ingestion -p 'test_*.py' -v
```

## Phase 4 — Direct dated result search (current production backfill)

`lotosi_result_search.py` queries fixed provider result-page routes by calendar
date. It never parses or follows HTML anchor destinations. The date is a lookup
parameter only; the returned card's own Draw ID, date, session and full payload
are the only record identity evidence.

- XSKT and Minh Ngọc are queried by product and date. XSKT Lotto 5/35 uses
  separate DAY_13 and NIGHT_21 result pages.
- Minh Chính uses a product-specific dated result URL for each of the five
  products. Its Lotto 5/35 dated page can expose both session cards in the same
  response; both are parsed independently with their own Draw ID and slot.
- The Production workflow searches up to 20 calendar dates per source/product each scheduled run (the PR-only validator uses the same 20-day window). The collector supports a maximum of 31 dates per stream per run; verified RAW captures and search cursors persist in the GitHub RAW Lake between Production runs.
- Search cursors advance backwards through calendar dates. A provider failure,
  HTTP challenge, non-HTML response or ambiguous page leaves the current date
  pending for retry; it is not silently skipped.
- Every raw response is appended with its requested/final URL, HTTP status,
  retrieval timestamp, response headers, byte count and SHA-256 before its
  parsed cards contribute to the depth counters.
- Per-source/product depth is computed from parser-confirmed result-card Draw
  IDs, with chronology and product-payload validation. Link labels, page counts
  and HTTP 200 counts do not contribute.
- The reconciliation report also lists same product/date/session/payload observations carrying different source Draw IDs. These are diagnostic only: source IDs are preserved, no automatic remapping occurs, and exact-identity 2-of-4 quorum remains unchanged.
- The 199–200 source-depth target is separate from the 161 consecutive TRUE
  quorum gate. No Canonical SQLite rows or AI Training records are created by
  the result-search collector.



## Current four-source ingestion contract

The production RAW collector retains the 15 approved HTML index/result streams and five fixed VietVuDanh JSONL product datasets. JSONL snapshots use ETag/Last-Modified validators and are reused on HTTP 304; previous raw response bytes remain append-only. The parser reads the latest successful JSONL snapshot for each product and reconciles its observations with the three HTML providers using the exact 2-of-4 identity/payload rule. Each JSONL snapshot also has a cache bound to its raw SHA-256. Prior snapshots remain in the append-only RAW Lake so immutable TRUE receipts can recover their exact original evidence IDs; only the latest snapshot votes for new identities. Lotto's latest-snapshot cache is invalidated when the independently observed HTML session bindings change.

VietVuDanh JSONL contains no Lotto 5/35 session field. A Lotto JSONL row is not emitted as a vote until an independent HTML observation supplies the exact session for the same Draw ID and date. The source's line ordering is never used to infer 13:00 or 21:00.
