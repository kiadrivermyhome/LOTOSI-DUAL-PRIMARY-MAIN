# LOTOSI GitHub Data Pool

## Purpose and source contract

GitHub Releases is LOTOSI's shared, versioned distribution and synchronization point for verified Canonical SQLite history and immutable source evidence. Each APK keeps its own local Canonical History; verified local additions are append-only and can be synchronized to GitHub through the authenticated device inbox.

The four approved independent sources are:

1. VietVuDanh GitHub JSONL — base dataset.
2. XSKT.com.vn — HTML corroboration.
3. Minh Chính — HTML corroboration.
4. Xổ Số Minh Ngọc — HTML corroboration.

A result becomes Canonical TRUE when **any two distinct approved sources** match the exact product, natural Draw ID, source-confirmed date, Lotto session where applicable, and normalized result payload. The fixed quorum is **2-of-4**. A third or fourth source may add audit evidence or show dissent, but it is not an additional mandatory vote. TRUE receipts are immutable and reused; they are not re-compared merely because another source later becomes available.

- A `PENDING`/`CONFLICT` date-session alias for a natural Draw ID remains in the reconciliation audit layer and cannot veto a unique exact-identity `TRUE` established by two independent sources. Canonical admission selects that single TRUE variant and retains the unverified alias only as an audit attempt. If two different date/session variants for the same product and natural Draw ID independently reach `TRUE`, Canonical admission fails closed as genuinely ambiguous.

VietVuDanh's JSONL does not identify the Lotto 5/35 session. A JSONL Lotto observation can vote only after an independent HTML observation binds the exact same product, Draw ID and date to `DAY_13` or `NIGHT_21`. The parser must never infer a session from JSONL row order or calendar schedule.

## Required five product streams

- `POWER_6_55::EVENING`
- `MAX_3D_PRO::EVENING`
- `MEGA_6_45::EVENING`
- `MAX_3D::EVENING`
- `LOTTO_5_35::ALL_SESSIONS`

Each stream must have at least 161 distinct Canonical TRUE natural Draw IDs and its latest 161 IDs must be consecutive. LOTTO 5/35 is one combined `ALL_SESSIONS` stream; each row retains its actual `DAY_13` or `NIGHT_21` slot. Do not require 161 per session.

## RAW window, Canonical retention and Training window

These are three different limits and must not be conflated:

- **RAW intake:** latest 200 natural Draw IDs per product in the active processing window. Collect new observations incrementally; reuse persisted raw bodies, ETags/Last-Modified, parser caches and immutable TRUE receipts. Do not repeatedly fetch or re-verify an identity already marked TRUE.
- **Canonical History:** full verified, append-only history. It is not capped at 161 or 200. Keep previously verified rows and their immutable evidence.
- **Training/Feature input:** exactly the latest 161 consecutive TRUE natural Draw IDs per product stream. A missing ID, invalid ID, duplicate identity, or non-TRUE latest observed draw blocks readiness. Do not pad or synthesize rows.

Only Canonical TRUE rows with matching immutable source evidence may enter a training snapshot. Pending, conflicting, malformed or evidence-incomplete captures remain in the evidence/audit layer. Passing the 161-draw gate does not itself approve Feature Catalogs or enable Neural Training.

## Package format

The released ZIP reuses the existing LOTOSI_BACKUP v1 archive layout:

- `database/lotosi-canonical-history.db`
- `app_files/immutable-source-evidence/<record/evidence/raw-blob files>`
- `backup-manifest.json` with per-entry size and SHA-256

The external `LOTOSI_DATA_POOL` manifest records the source commit, SQLite schema version, five full-history stream counts, evidence counts, bundle byte length, bundle SHA-256 and an allowlisted GitHub Release download URL. The active source list must contain exactly the four approved source IDs and `requiredQuorum=2`.

## Server-side collection and publication

1. The server workflow resumes the durable append-only RAW Evidence Lake and source-specific checkpoints.
2. It collects only the approved HTML index/result evidence and the five fixed VietVuDanh JSONL datasets. Existing TRUE receipts and identical RAW bodies are reused. HTTP 304 reuses the prior body; a failed or challenged response is retained as unparsed evidence and is not a draw.
3. The parser validates exact identity and product payload, binds Lotto sessions only from matching HTML evidence, and evaluates the 2-of-4 quorum.
4. The Canonical builder admits only TRUE rows with at least two distinct evidence references and valid SHA-256/provenance/chronology. It checks the latest 161 consecutive TRUE IDs for all five streams before producing a Canonical SQLite staging artifact.
5. Source-reconciliation artifacts and RAW Evidence Lake releases are evidence-stage outputs only. They are **not** Canonical Data Pool releases and are not valid APK bootstrap assets.
6. The Data Pool publisher validates the staging report, SQLite schema/integrity, evidence references and all five stream windows. Only after those gates pass may it publish the versioned archive and advance the `data-pool-current` manifest pointer.

Never fabricate a draw, Canonical record, evidence reference or 161-row window from index links, test fixtures or an unverified capture.

## APK bootstrap and synchronization

The APK has a local SQLite Canonical History and uses GitHub as the shared pool:

- **First install:** WorkManager checks `data-pool-current`. A published manifest and ZIP must pass exact stream/source/quorum/schema/size/SHA-256 checks before import into an empty local Canonical store.
- **Existing install:** `synchronizeLatestFromGitHub` checks the current manifest and, when the archive SHA changes, downloads and append-merges the verified pool into the existing local Canonical History. It does not replace local history. Matching existing rows are skipped; immutable identity/payload/evidence conflicts fail closed. An unchanged, fully applied archive returns `AlreadyCurrent`.
- **Phone to GitHub:** after GitHub Device Flow authorization, WorkManager pulls the latest pool, exports the full local Canonical/evidence snapshot and uploads it to `phone-sync-inbox`. The server merges only new or identical immutable identities and rejects conflicts. The same snapshot is not uploaded repeatedly.
- **Background refresh:** the automatic draw-sync worker checks GitHub first, then runs the APK's bounded intake through the same four approved source adapters and 2-of-4 admission gate. If GitHub is unavailable, the APK retains its last verified local history; no unverified data is admitted. Provider polling gates, raw evidence reuse and immutable TRUE receipts prevent unnecessary repeat requests.
- **Manual Update:** the app's Update All action uses the approved four-source intake and its per-source/per-draw gates. It does not query the official Vietlott website or bypass canonical admission. Authorized device sync subsequently uploads the complete local snapshot to GitHub.

The repository and Release assets are currently Public. Never embed a PAT, GitHub App private key or client secret in the APK. Private-repository access requires Device Flow and the GitHub App Client ID to be configured and tested on a real device first.

## Lotto 5/35 raw-session capture

The separate `.github/workflows/lotto-session-raw-capture.yml` captures the two daily session windows from the three approved HTML providers. This workflow is RAW capture only: HTTP 200 or index/link presence does not establish a result, quorum or Canonical TRUE. The JSONL base dataset does not provide the session identity. Keep `DAY_13` and `NIGHT_21` distinct in every Canonical row and combine them only in the shared `ALL_SESSIONS` stream.

## Package compression and integrity

The Data Pool builder uses ZIP DEFLATE level 9. Evidence members already stored as `.gz` are packaged without a second compression pass; decompressed payload bytes must remain identical. The internal backup manifest hashes every packaged member. The validator checks the archive SHA-256, byte length, SQLite integrity, schema, foreign keys and raw/evidence SHA-256 references. Do not change compression format or canonical records without a separate compatibility review.

## P0 acceptance checklist

P0 is complete only when all of the following are evidenced on the exact accepted source commit:

1. A current RAW Evidence Lake contains the latest bounded 200-ID processing window per product and preserves append-only bodies, parser caches, source checkpoints and immutable TRUE receipts.
2. The parser and receipt verifier operate on the exact four-source roster with the fixed 2-of-4 rule.
3. All five streams have 161 latest consecutive Canonical TRUE natural Draw IDs, with Lotto counted as one combined `ALL_SESSIONS` stream.
4. A real Canonical SQLite staging artifact is built; ZIP CRC, manifest/asset SHA-256, SQLite integrity/schema/foreign keys, source evidence and append-only merge are independently verified.
5. The `data-pool-current` Release is published from canonical `main` only after all checks pass. RAW and source-reconciliation releases are never substituted for it.
6. On Android API 30+, a real-device test verifies first-install bootstrap, existing-install append update, idempotent no-change sync, conflict/hash failure behavior, offline retention and authorized phone-to-GitHub snapshot sync.
7. No prediction algorithm, AI weights, training algorithm, model state or canonical history is changed to manufacture readiness.

## Current verified status — 2026-12-20

- The repository has `raw-evidence-lake-current` and `source-reconciliation-current`; these are not `data-pool-current`.
- No `data-pool-current` Release/tag is present.
- The latest inspected main-branch ingestion run (run `50583417349`) reported `BLOCKED_SOURCE_QUORUM_WINDOW`: POWER 6/55 = 58 consecutive TRUE, MAX 3D PRO = 58, MEGA 6/45 = 55, and MAX 3D = 57; LOTTO 5/35 `ALL_SESSIONS` had 200 TRUE rows and passed its latest-161 consecutive gate. The four numeric streams remain blocked, so `canonicalRowsCreated=0` and no Canonical staging artifact was uploaded.
- PR #41 adds the VietVuDanh JSONL fourth source and 2-of-4 server reconciliation. Its exact-head Android CI, Data Pool Validation, server-side offline validation, CodeQL and Clean Source Guard were PASS, but its live collection job was skipped by the pull-request boundary. A new live main run is still required after integration to prove real 161-draw readiness.

## Hard safety rules

- Never synthesize Draw IDs, dates, results, source evidence or missing history.
- Index observations and unparsed RAW captures do not count as Canonical results.
- Keep the fixed four-source roster and 2-of-4 quorum; no extra source or hidden source priority.
- Any incomplete or conflicting stream blocks Data Pool publication.
- Canonical history and evidence are append-only; never truncate old verified records to fit the RAW or Training window.
- Never overwrite a non-empty phone database with a cloud snapshot.
- Keep Lotto `ALL_SESSIONS` combined for Training while preserving exact session identity per draw.
- Do not change prediction algorithms, AI weights, training algorithms or production training gates in P0.
