# LOTOSI Server-Side RAW Evidence Lake — Phase 1

This collector runs on GitHub Actions (Ubuntu) and persists a versioned,
append-only raw archive in the GitHub Release **`raw-evidence-lake-current`**.
It is deliberately independent from Android, APK UI and WorkManager.

## Approved source boundary

Exactly 15 previously observed discovery-index URLs are configured: five
products each from XSKT, Xổ Số Minh Ngọc and Minh Chính. HTTPS hosts and every
redirect are allowlisted. The request User-Agent matches the current Android
provider request profile. No date route or pagination URL is guessed.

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

- No HTML parsing into natural Draw IDs; no claim of 199–200 continuous IDs.
- No dated result-page fetches or synthesized URLs.
- No TRUE / PENDING / CONFLICT classification and no 2-of-3 quorum.
- No Canonical SQLite rows, no `data-pool-current` release, no APK or AI changes.

Every capture carries `parserStatus=NOT_APPLIED`,
`quorumStatus=NOT_EVALUATED` and `canonicalAdmission=false`. The raw release
must never be imported by APK or AI Training. The next phase must integrate the
existing provider-specific parser and exact-identity 2-of-3 verifier before a
real Canonical database can be built. The existing Data Pool builder's
161-consecutive-TRUE-per-stream gate remains unchanged.

## Offline tests

```bash
python -m compileall -q tools/server-ingestion
python -m unittest discover -s tools/server-ingestion -p 'test_*.py' -v
```


## Phase 2 — Deep history by provider-observed links

The same GitHub Actions job now runs `lotosi_history_crawl.py` after the 15 discovery-index captures. It reads the exact raw index bytes from the preceding archive and follows only links actually present in those captured HTML documents.

Provider-specific behavior:

- **XSKT:** each 200-day index already exposes 200 issue/result links for the product. The crawler records the linked Draw ID/date/slot labels and the 200-ID contiguous candidate count from that raw index; it does not issue 200 redundant detail requests.
- **Minh Ngọc:** follows the product result links and the provider's visible previous-draw navigation. The Draw ID parser stops before an adjacent displayed date so a label such as `Kỳ #0160011/12/2026` is not treated as one oversized ID.
- **Minh Chính:** follows the daily result-page URLs listed in the mini-history table. A date URL can represent both Lotto 5/35 sessions; the date table's 13h/21h labels are retained separately, while the result-card link title supplies its exact date/session alongside the provider-issued Draw ID.

The crawler validates HTTPS source identity and product-specific route shape, but does not manufacture date routes, query parameters, pagination cursors or IDs. Per source/product stream it fetches at most four detail URLs per scheduled run and persists the remaining exact URLs in `historyCrawl.pendingUrls`. Cooldown and retry state is stored per observed URL. HTTP 200 anti-bot/challenge pages are retained as `UNPARSED_HTTP_RESPONSE`, placed on cooldown and kept pending for a later attempt; they do not count as Draw IDs.

Every extracted ID/date/session is explicitly labelled `UNVERIFIED_PROVIDER_LINK_LABELS`. These are link-label candidates, not parsed result records and not Canonical identities. Raw pages retain their own URL, HTTP status, timestamp, response headers, byte count and SHA-256. This phase creates zero Canonical rows, performs no 2-of-3 quorum decision, publishes no `data-pool-current` and cannot start AI training.

The 199–200 contiguous-ID target is reported only as a *linked candidate depth* diagnostic. Passing it is not proof that 199–200 valid result pages or 161 verified Canonical draws exist. The existing Data Pool builder remains the sole publication gate: at least 161 consecutive TRUE canonical records per required stream, each with at least two independent active-source evidence references and matching immutable raw blobs.

New regression coverage includes XSKT 200-link extraction, Minh Ngọc adjacent ID/date labels, Minh Chính two-session date links and ID/title metadata, provider/product URL rejection, HTTP 200 challenge retention/retry, and checkpoint continuation.

Manual test commands:

```bash
python -m compileall -q tools/server-ingestion
python -m unittest discover -s tools/server-ingestion -p 'test_*.py' -v
```
