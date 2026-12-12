# LOTOSI GitHub Data Pool

## Purpose

GitHub Releases is the dedicated, versioned distribution point for the LOTOSI canonical SQLite history and its immutable raw-source evidence. The app runtime must consume lottery history from this GitHub Data Pool only. The three approved provider websites are upstream evidence inputs; they are not runtime data endpoints for the distributed APK.

## Required five product streams (161 consecutive draws each)

- POWER_6_55::EVENING
- MAX_3D_PRO::EVENING
- MEGA_6_45::EVENING
- MAX_3D::EVENING
- LOTTO_5_35::ALL_SESSIONS

Each product stream must contain at least 161 distinct canonical records with verification_status TRUE, and its latest 161 natural Draw IDs must be consecutive without gaps. Lotto 5/35 counts both daily sessions together; each row retains its actual DAY_13 or NIGHT_21 slot. Do not require 161 per Lotto session. Each canonical record must have at least two independent active-source evidence references and matching SHA-256-addressed raw blobs.

## Long-term history retention vs. training window

Canonical History is the long-term verified history store, not a 161-row cache. Keep every canonical TRUE record that passes the existing identity, schema, exact 2-of-3 evidence, raw SHA-256 and chronology checks. Do not delete or trim older verified records when a new draw arrives.

The 161-draw requirement is a minimum readiness threshold for publishing a stream and the exact size of each training snapshot; it is not a maximum size for Canonical History or the Data Pool bundle. The bundle must preserve all admitted canonical rows and their immutable evidence. Manifest streamCounts report the full retained history count, which may be greater than 161.

For each training or prospective-forecast snapshot, select exactly the latest 161 consecutive natural provider Draw IDs at that snapshot's cutoff. When a new draw is verified and committed, a newly created snapshot slides forward: it includes the new draw and excludes only the oldest draw from that snapshot. The old draw remains in Canonical History and in future audit/backup bundles. LOTTO_5_35 continues to use one combined ALL_SESSIONS sequence, preserving each row's DAY_13 or NIGHT_21 slot.

Only verified TRUE canonical rows with the matching immutable evidence may enter a training snapshot. Pending, conflicting, malformed or evidence-incomplete source captures remain in the evidence/audit layer and do not count toward the 161-draw input. This policy does not automatically enable or start neural training; the existing feature, snapshot, training and approval gates remain in force.

## Package format

The released ZIP deliberately reuses the existing LOTOSI_BACKUP v1 archive layout:

- database/lotosi-canonical-history.db
- app_files/immutable-source-evidence/<record/evidence/raw-blob files>
- backup-manifest.json (per-entry size and SHA-256)

The external LOTOSI_DATA_POOL manifest contains the source commit, SQLite schema version, five product stream counts, evidence counts, bundle byte length, bundle SHA-256 and an allowlisted GitHub Release download URL.

## Scheduled Lotto 5/35 raw-source polling

The separate workflow `.github/workflows/lotto-session-raw-capture.yml` is configured for six Vietnam-time capture attempts each day: 13:10, 13:20, 13:30 and 21:10, 21:20, 21:30 (UTC+7). Its UTC schedules are 06:10/06:20/06:30 and 14:10/14:20/14:30. Each attempt captures the current Vietnam-date Lotto 5/35 session pages from the same three approved providers and stores the raw response bodies with a SHA-256 manifest. The 13:00 and 21:00 sessions remain separate through the `DAY_13` and `NIGHT_21` slot identities.

**This is raw capture only.** HTTP 200 from two providers does not mean their draw results agree. The workflow does not parse or reconcile results, write Canonical History, create a canonical staging artifact, trigger training, or publish a Release. It is enabled by GitHub Actions only after this workflow is present on the repository's default branch; the Draft PR branch does not run scheduled events.

## Package compression

The production Data Pool builder uses ZIP `DEFLATE` level 9 for the SQLite database and plain metadata. Evidence members already stored as `.gz` are re-encoded with gzip level 9 and a fixed timestamp, then stored directly inside ZIP rather than compressed a second time. The decompressed evidence payload bytes remain identical; the builder's backup manifest hashes each packaged member and the validator checks raw/evidence SHA-256 references after decompression. The scheduled raw-capture workflow also uses ZIP `DEFLATE` level 9 and disables a second compression pass when uploading the already-compressed ZIP artifact. Do not switch to LZMA/BZIP2 or alter canonical records; Android restore compatibility and evidence integrity take priority.

## First-install behavior

1. LOTOSI schedules a network-constrained one-time WorkManager job.
2. It downloads LOTOSI_DATA_POOL_MANIFEST.json from the fixed GitHub Release tag data-pool-current.
3. It rejects a manifest that does not list exactly five product streams, at least 161 rows each, with the latest 161 consecutive, the active three-provider set, quorum 2 and SQLite schema version 3.
4. It downloads the versioned ZIP asset and verifies exact byte length and SHA-256.
5. It reuses the existing encrypted-backup restore path by locally wrapping the downloaded public ZIP with a random one-use numeric password. That password is not sent or persisted.
6. The restore path accepts only an empty canonical store and verifies the internal manifest, every file hash, SQLite integrity, schema and foreign keys.
7. Existing local history/evidence causes the bootstrap to skip; it never overwrites or merges with local data.

## APK runtime network boundary — mandatory

The distributed APK must use the GitHub Data Pool as its sole lottery-history source.

- Allowed runtime data host: the LOTOSI repository's GitHub Release manifest and the release-asset hosts reached through GitHub's verified redirects.
- The APK must not request lottery result pages, indexes, APIs or HTML from XSKT.com.vn, Minh Chính or xosominhngoc.net.vn.
- No fallback to a provider website is permitted when GitHub is unavailable, stale, incomplete or fails hash verification. The app must keep its last verified local history and report the GitHub sync failure.
- Manual Refresh and scheduled sync must check the latest GitHub manifest and consume a verified GitHub Data Pool update. They must not use the three provider adapters from the APK.
- Provider acquisition and 2-of-3 reconciliation belong upstream of the Release publication boundary, in a controlled ingestion pipeline. That pipeline must preserve raw responses, source identity, request/final URLs, HTTP status, retrieval time, parser version and SHA-256 evidence.
- Updating the pool must be append-only with respect to admitted history: matching existing records remain unchanged, missing verified records may be appended, and any identity/payload/evidence conflict blocks the update. A new GitHub snapshot must never overwrite a non-empty local history through the first-install restore path.
- Prediction algorithms, model weights, feature definitions and training controls are not changed by this data-distribution boundary.

**Implementation status:** NOT YET ENFORCED in PR #30. The current branch still wires the provider HTTP adapters into ManualRefreshCoordinator and LatestDrawDiscoveryCoordinator; the GitHub bootstrap is currently first-install-only and skips a non-empty local store. Both gaps must be closed and tested before PR #30 can be accepted as the APK's GitHub-only data-source implementation.

## Building and publishing

GitHub Actions workflow: .github/workflows/publish-data-pool.yml

Manual input requires a successful workflow run containing an artifact named LOTOSI-Canonical-Data-Pool-Staging. The artifact must contain exactly one lotosi-canonical-history.db and one immutable-source-evidence/ directory. The builder validates the SQLite database, 2-of-3 evidence, payload schemas, raw blob hashes and latest 161 consecutive records per product before creating any Release asset.

Publication is permitted only when the workflow is dispatched from canonical main. The versioned ZIP is uploaded first; the stable manifest pointer is uploaded last. The release tag is data-pool-current.

## Current publication status — 2026-12-12

**NOT PUBLISHED / BLOCKED.** The GitHub repository has no Release and no data-pool-current tag. A paginated check of all 607 existing Actions artifacts found no LOTOSI-Canonical-Data-Pool-Staging artifact. The 2026-12-12 raw index capture is useful for lookup discovery only; index observations are not canonical results and do not meet the 2-of-3 evidence requirement for 805 canonical TRUE rows. No seed archive is fabricated or published from fixtures, test data, raw index captures or source-search snippets.

## Hard safety rules

- No draw IDs, draw dates or result payloads are synthesized.
- Raw captures and index observations do not count as canonical results.
- The existing 2-of-3 quorum cannot be weakened.
- Any incomplete/conflicting stream blocks publication.
- Database/evidence are immutable after publication; a new release asset is a new data version.
- The APK imports only on an empty local store and never overwrites user data.
- AI algorithm, weights, training configuration and production pipeline are outside this data-distribution change.
