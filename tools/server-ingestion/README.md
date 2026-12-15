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
