# LOTOSI GitHub Data Pool

## Purpose

GitHub Releases is the immutable distribution point for a versioned SQLite canonical-history snapshot plus its immutable source-evidence files. A first-install APK requests the Release manifest and bundle from GitHub only; the bootstrap worker itself never calls XSKT, Minh Chính, or Minh Ngọc.

## Required five product streams (161 consecutive draws each)

- POWER_6_55::EVENING
- MAX_3D_PRO::EVENING
- MEGA_6_45::EVENING
- MAX_3D::EVENING
- LOTTO_5_35::ALL_SESSIONS

Each product stream must contain at least 161 distinct canonical records with verification_status TRUE, and its latest 161 natural Draw IDs must be consecutive without gaps. Lotto 5/35 counts both daily sessions together; each row retains its actual DAY_13 or NIGHT_21 slot. Do not require 161 per Lotto session. Each canonical record must have at least two independent active-source evidence references and matching SHA-256-addressed raw blobs.

## Package format

The released ZIP deliberately reuses the existing LOTOSI_BACKUP v1 archive layout:

- database/lotosi-canonical-history.db
- app_files/immutable-source-evidence/<record/evidence/raw-blob files>
- backup-manifest.json (per-entry size and SHA-256)

The external LOTOSI_DATA_POOL manifest contains the source commit, SQLite schema version, five product stream counts, evidence counts, bundle byte length, bundle SHA-256 and an allowlisted GitHub Release download URL.

## First-install behavior

1. LOTOSI schedules a network-constrained one-time WorkManager job.
2. It downloads LOTOSI_DATA_POOL_MANIFEST.json from the fixed GitHub Release tag data-pool-current.
3. It rejects a manifest that does not list exactly five product streams, at least 161 rows each, with the latest 161 consecutive, the active three-provider set, quorum 2 and SQLite schema version 3.
4. It downloads the versioned ZIP asset and verifies exact byte length and SHA-256.
5. It reuses the existing encrypted-backup restore path by locally wrapping the downloaded public ZIP with a random one-use numeric password. That password is not sent or persisted.
6. The restore path accepts only an empty canonical store and verifies the internal manifest, every file hash, SQLite integrity, schema and foreign keys.
7. Existing local history/evidence causes the bootstrap to skip; it never overwrites or merges with local data.

Subsequent manual refresh and scheduled sync retain the existing source-verification policy. This first-install bootstrap is specifically the route for seeding history from GitHub rather than making the APK fetch historical pages from provider websites.

## Building and publishing

GitHub Actions workflow: .github/workflows/publish-data-pool.yml

Manual input requires a successful workflow run containing an artifact named LOTOSI-Canonical-Data-Pool-Staging. The artifact must contain exactly one `lotosi-canonical-history.db` and one `immutable-source-evidence/` directory. The builder validates the SQLite database, 2-of-3 evidence, payload schemas, raw blob hashes and latest 161 consecutive records per product before creating any Release asset.

Publication is permitted only when the workflow is dispatched from canonical main. The versioned ZIP is uploaded first; the stable manifest pointer is uploaded last. The release tag is data-pool-current.

## Current publication status

NOT PUBLISHED. The last reviewed handoff reported only five canonical records and did not demonstrate at least 161 canonical records and a gap-free latest 161 for each of the five products. No seed archive is fabricated or published from fixtures, test data, or raw captures alone. The GitHub Release remains absent until a complete, verified staging artifact is available.

## Hard safety rules

- No draw IDs, draw dates or result payloads are synthesized.
- Raw captures and index observations do not count as canonical results.
- The existing 2-of-3 quorum cannot be weakened.
- Any incomplete/conflicting stream blocks publication.
- Database/evidence are immutable after publication; a new release asset is a new data version.
- The APK imports only on an empty local store and never overwrites user data.
- AI algorithm, weights, training configuration and production pipeline are outside this data-distribution change.