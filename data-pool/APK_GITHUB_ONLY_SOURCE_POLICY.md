# LOTOSI — GitHub Data Pool and APK source boundary

**Status:** Required architecture; enforcement is still pending in PR #30.  
**Canonical code repository:** kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
**Canonical code branch:** main  
**Data distribution endpoint:** GitHub Release tag data-pool-current

## Source roles

| Layer | Allowed responsibility |
|---|---|
| XSKT.com.vn | Upstream raw result evidence |
| Minh Chính | Independent upstream raw result evidence |
| Xổ Số Minh Ngọc (xosominhngoc.net.vn) | Independent upstream raw result evidence |
| GitHub Data Pool | Sole runtime distribution source for the APK |
| LOTOSI APK | Download, verify, store and read the GitHub-published canonical pool; no direct provider scraping |

The approved set remains exactly the three sources above. A canonical result requires two independent sources to agree on product, natural draw identity, draw date/session and normalized payload. The third source remains an auditable comparison. Do not alter provider membership, source priority, parser semantics or the quorum.

## Data Pool contract

The pool consists of the canonical SQLite history and all matching immutable raw evidence. It contains five product streams:

1. POWER_6_55::EVENING
2. MAX_3D_PRO::EVENING
3. MEGA_6_45::EVENING
4. MAX_3D::EVENING
5. LOTTO_5_35::ALL_SESSIONS

The latest 161 natural Draw IDs in each stream must be consecutive. Every row must be canonical TRUE, with at least two independent active-source evidence references and corresponding SHA-256-verified raw blobs. The minimum readiness threshold is 805 canonical rows across the five streams. All older verified history is retained; 161 is not a retention cap.

LOTTO 5/35 is one combined 161-draw stream across both sessions. Every row retains its concrete DAY_13 or NIGHT_21 slot. Do not require 161 draws per session.

## APK runtime rules

1. The APK resolves the fixed `data-pool-current` Release through the GitHub REST API, finds the manifest and versioned ZIP by exact asset name/ID, and downloads each through the Release asset API. Public repositories may be read anonymously; Private repositories require a GitHub App user access token obtained through Device Flow.
2. The APK must verify source commit format, SQLite schema, exact five-stream set, 2-of-3 policy, required counts, archive byte length and SHA-256 before import.
3. The APK must not issue HTTP requests to XSKT.com.vn, Minh Chính or xosominhngoc.net.vn for indexes, draw pages, APIs or HTML.
4. There is no provider-site fallback. A failed GitHub request or invalid bundle must leave the current verified local history untouched.
5. Manual Refresh and scheduled update must refresh from GitHub only.
6. A non-empty local store must never be overwritten by the first-install restore operation. Incremental update/merge needs a separate validated, append-only path with conflict detection and transactional rollback.
7. No draw history is created from fixtures, screenshots, OCR, search snippets, index-only observations or synthesized IDs/payloads.

## GitHub Private Release authentication

- Repository visibility is currently Public and must remain unchanged until an authenticated real-device test is completed.
- A paired APK obtains its current GitHub App user access token from the encrypted Android Keystore-backed token store, refreshing when possible.
- Release metadata is requested from `api.github.com/repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/tags/data-pool-current`.
- Manifest and ZIP assets are downloaded by asset ID through `api.github.com/repos/{owner}/{repo}/releases/assets/{asset_id}` using `Accept: application/octet-stream`.
- The Bearer token is attached only to `api.github.com`. Redirects are manually followed with an HTTPS/host allowlist; the Authorization header is never forwarded to release asset CDN hosts.
- Missing authorization for a Private repository fails closed with a reconnect instruction. There is no provider website fallback and no embedded PAT, App private key or client secret.
- Download-only GitHub App access requires repository Contents: read. The current device-to-GitHub Release inbox upload feature also requires Contents: write; do not grant unrelated permissions.

## Scheduled raw acquisition windows

The Lotto 5/35 raw-capture workflow is configured for 13:10, 13:20, 13:30 and 21:10, 21:20, 21:30 Asia/Ho_Chi_Minh (UTC+7). It preserves `DAY_13` and `NIGHT_21` as distinct session identities and captures only from the three already-approved providers. The workflow is intentionally raw-only: it does not establish 2-of-3 result agreement, mutate Canonical History, or publish the Data Pool. Scheduled GitHub Actions runs become active only when the workflow is on the repository default branch.

## Upstream ingestion and publication

The three providers are used only before publication. The upstream ingestion pipeline must preserve, per capture:

- provider identity and product;
- natural draw ID, draw date and concrete session;
- requested URL and final source URL;
- HTTP status and retrieval timestamp;
- raw response bytes and SHA-256;
- parser version and normalized payload;
- verification decision, agreeing/dissenting/unusable source set and audit reference.

The canonical SQLite snapshot and immutable evidence directory are supplied to the GitHub Actions staging artifact LOTOSI-Canonical-Data-Pool-Staging. The builder must validate the complete artifact before publishing the ZIP and manifest to Release tag data-pool-current. Publication from a draft PR or a test branch is prohibited.

## Current verified blockers (2026-12-12)

- PR #30 is still Draft and unmerged.
- The PR currently instantiates the three provider HTTP adapters inside the APK's AppContainer, then passes them to live discovery and manual refresh. Therefore the APK does not yet satisfy the GitHub-only runtime boundary.
- The present GitHub downloader is first-install-only; it skips when local history/evidence already exists. A tested append-only GitHub update path is not yet in place.
- The repository currently has no Release and no data-pool-current tag.
- Across all 607 Actions artifacts checked, no LOTOSI-Canonical-Data-Pool-Staging artifact exists.
- Existing raw provider index observations are not 805 canonical TRUE records and cannot be promoted directly.

## Acceptance gates

Do not merge PR #30 as complete until all of these are independently verified:

- [ ] APK runtime cannot contact any of the three provider domains.
- [ ] Manual Refresh and scheduled update read from GitHub Data Pool only.
- [ ] Existing local history is preserved; verified new pool rows append transactionally, and conflicts fail closed.
- [ ] Server-side/upstream acquisition obtains raw evidence from the approved three-provider set without changing provider definitions or payload data.
- [ ] The full five-stream/161-consecutive-draw/805-TRUE-row/2-of-3 evidence gate passes using real data.
- [ ] GitHub Release data-pool-current contains the versioned database/evidence ZIP and SHA-256 manifest.
- [ ] Android 11+ unit, instrumentation, source-policy and Release CI pass on the exact final commit.

**Important:** passing source code CI or fixture tests does not mean the real Data Pool has been populated or published.
