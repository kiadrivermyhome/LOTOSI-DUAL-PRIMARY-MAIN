# LOTOSI GitHub Device Sync — one-time setup and operating contract

## What the phone and GitHub do

- **GitHub → phone, first install:** a network-constrained WorkManager job checks the `data-pool-current` Release, resolves the manifest and ZIP by exact asset identity, verifies manifest fields, byte length and SHA-256, then imports through the existing encrypted restore path into an empty local store.
- **GitHub → phone, existing install:** `GitHubDataPoolBootstrapper.synchronizeLatestFromGitHub` also supports a non-empty local store. When the published archive SHA changes, it verifies the new ZIP and append-merges it into local Canonical History. It never replaces old rows. Matching rows are skipped, new verified rows are appended, and identity/payload/evidence conflicts reject the merge. If the SHA and local inventories already match, it returns `AlreadyCurrent`.
- **Phone → GitHub:** after GitHub Device Flow authorization, `LOTOSIDeviceSyncWorker` first pulls/merges the latest Data Pool, then exports the complete local SQLite/evidence snapshot and uploads it to `phone-sync-inbox`. A content-identical snapshot is not uploaded twice.
- **Server:** the inbox workflow validates and append-merges device snapshots. It only advances the Data Pool when all five streams pass the latest 161-consecutive-TRUE gate and all evidence/schema/integrity checks pass.
- **Offline:** WorkManager retries network-constrained sync. The last verified local history remains available; no failed or unverified response replaces it.

The APK also retains its bounded source-intake workflow: the Update All/automatic draw-sync path uses only the four approved sources and the fixed 2-of-4 admission gate. That path does not query the official Vietlott website. It preserves RAW provenance, polling checkpoints, parser evidence and immutable TRUE receipts. GitHub synchronization and local source intake are separate parts of the same Canonical append-only data flow; neither bypasses the other.

## Approved source and Canonical contract

The four approved independent sources are VietVuDanh GitHub JSONL, XSKT.com.vn, Minh Chính and Xổ Số Minh Ngọc. A Canonical result requires two distinct sources matching exact product, natural Draw ID, date, Lotto session where applicable, and normalized payload. The quorum is fixed at 2-of-4. A TRUE receipt is immutable and is reused without re-fetching/re-comparing the identity solely because another source later appears.

- RAW active processing window: latest 200 natural Draw IDs per product.
- Canonical History: full verified append-only history; not capped at 161 or 200.
- Training/Feature readiness: latest 161 consecutive TRUE natural Draw IDs per stream.
- Lotto 5/35: one `ALL_SESSIONS` stream of 161 combined IDs; every row retains `DAY_13` or `NIGHT_21`. Do not require 161 per session.
- VietVuDanh JSONL does not identify the Lotto session. The exact session must be bound by an independent HTML observation with the same product, Draw ID and date.

## Required one-time GitHub App setup

The Android APK must not contain a Personal Access Token, App private key or client secret. Use a GitHub App Device Flow user token.

1. In the repository owner's GitHub account, open Settings → Developer settings → GitHub Apps → New GitHub App.
2. Give it a name such as `LOTOSI Device Sync`. Webhook can remain disabled.
3. Under user authorization, enable **Device Flow**.
4. Under repository permissions, request **Contents: Read and write**. Leave Metadata at its default read-only permission. Do not grant Administration, Actions, Secrets, Workflows or organization permissions.
5. Install the GitHub App on only `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`.
6. Copy the App's **Client ID** (not App ID and not private key).
7. In repository Settings → Secrets and variables → Actions → Variables, create `LOTOSI_GITHUB_APP_CLIENT_ID` with that Client ID. It is a public identifier, not a secret.
8. Build LOTOSI with the Actions workflow or locally using `-PlotosiGitHubAppClientId=<CLIENT_ID>` / environment variable `LOTOSI_GITHUB_APP_CLIENT_ID`.
9. Install the resulting APK. Open CÀI ĐẶT → LIÊN KẾT ĐIỆN THOẠI VỚI GITHUB, tap MỞ GITHUB and enter the displayed one-time code. Approve the app for the repository.

GitHub App user access tokens are limited by both the app's granted permissions and the signed-in user's repository access. The app requests `offline_access`; access tokens and refresh tokens are stored encrypted with the Android Keystore. The APK does not store a GitHub App private key or client secret.

## Private repository download authentication

The repository is currently Public. The APK supports public Release downloads and the authenticated Release API route:

- While the repository is Public, Release API requests may be anonymous. If the phone has already paired with GitHub, it may use its encrypted user access token.
- If the repository is later made Private, the phone must first complete GitHub App Device Flow. The bootstrap worker obtains a current user access token (refreshing it when possible), calls `GET /repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/tags/data-pool-current`, resolves `LOTOSI_DATA_POOL_MANIFEST.json` and the versioned ZIP by their uploaded Release asset IDs, then downloads each asset through `GET /repos/{owner}/{repo}/releases/assets/{asset_id}` with `Accept: application/octet-stream`.
- The Bearer token is attached only to `api.github.com`. Redirects are followed manually and restricted to the approved GitHub asset hosts; the Authorization header is never forwarded to a CDN.
- A 401 requires reconnecting LOTOSI to GitHub. A 403 requires checking the GitHub App installation and repository Contents permission. A 404 may mean that the Release is not published or that the account cannot access the Private repository.
- After Device Flow succeeds, LOTOSI retries Data Pool bootstrap and starts immediate plus periodic device sync. Existing local Canonical History is never overwritten.
- For download-only access, the GitHub App needs repository Contents: read. Phone-to-GitHub inbox upload writes Release assets, so that feature needs Contents: write. Do not grant Administration, Actions, Secrets, Workflows or organization permissions.

Do not switch repository visibility to Private until the GitHub App is registered and installed, the Client ID is supplied to the build, and private Release access has passed a real-device test.

## Automatic upload and server processing

- Inbox Release tag: `phone-sync-inbox`.
- Data Pool Release tag: `data-pool-current`.
- Device snapshots are named using a device-specific identifier and the full archive SHA-256 prefix.
- A repository-dispatch event requests prompt processing; the workflow can also be started manually from GitHub Actions. It does not reprocess an unchanged inbox on a cron schedule.
- The server merges only matching or new immutable Canonical identities. Conflicting payload, source metadata, raw-body hash or schema blocks the update.
- The inbox retains one latest full snapshot per device. Old snapshots are removed only after a newer snapshot for that device has uploaded successfully.
- If any of the five streams lacks its required latest 161 consecutive verified draws, the snapshot remains in the inbox and no incomplete Data Pool is published. Lotto is counted once as combined `ALL_SESSIONS`, not as 161 draws per session.

## Data protection and boundaries

- The repository is currently **Public**. Release assets in `phone-sync-inbox` and `data-pool-current` are therefore publicly downloadable. The upload package contains lottery history and public-source evidence only; do not use this sync path for private or personal files.
- Device upload contains only the Canonical SQLite database and immutable source-evidence files. It does not include neural checkpoints, model weights, forecasts, personal files or GitHub credentials.
- Local history is never replaced by a cloud snapshot. GitHub merging is append-only and rejects immutable identity conflicts.
- Sync checkpoints, archive SHA-256 and device identity make repeated WorkManager runs idempotent.
- Disconnecting the GitHub App in Android removes the encrypted local token. The user can also revoke the App authorization from GitHub Settings → Applications.

## P0 acceptance on a real device

Do not mark P0 complete until a real `data-pool-current` exists and the exact APK baseline passes:

1. **First install:** empty app storage downloads the release manifest and ZIP, verifies all hashes/schema/evidence and imports exactly five streams.
2. **Existing install:** seed local history, publish a newer valid pool, run sync and verify only missing records/evidence are appended; old records remain unchanged.
3. **Idempotency:** repeat the same sync and verify no duplicate rows, evidence, inbox snapshot or upload.
4. **Conflict/integrity:** corrupt SHA, incompatible schema or immutable identity conflict is rejected; local history remains intact.
5. **Offline:** network failure retains the previous verified local history and WorkManager retries.
6. **Device upload:** after Device Flow, pull-then-push writes a content-addressed snapshot to `phone-sync-inbox`; server-side append merge is verified.
7. **Platform:** Android API 30+; test on a physical device as well as API 35 instrumentation.

## Android settings status and public Data Pool pull

- The Settings card observes the unique WorkManager Data Pool bootstrap job and displays queued/waiting, running, installed, updated (including appended Canonical/evidence counts), already-current, no-published-pool, retry and failure states.
- WorkManager status changes must not rebuild the Archive, Statistics or Reports screen. The renderer only redraws Settings when Settings is visible; otherwise it caches the latest status for the next navigation.
- When the APK has no GitHub App Client ID, the Settings action still requests an anonymous public Release pull. Device Flow pairing and phone-to-GitHub upload remain unavailable until the App Client ID is configured and the APK is rebuilt.
- A status of `ALREADY_CURRENT` does not mean 1,000 rows were newly imported; it means the local archive already matches the published Release SHA. An `UPDATED` status must display the actual appended row/evidence counts.

## Current limitation — 2026-12-25

- A `data-pool-current` Release exists and currently points to the bundle published on 2026-12-21: `LOTOSI_DATA_POOL_41ca542c427444d6.zip` (SHA-256 `41ca542c427444d6bdbe697323af2f51938210374176a17dd3698f8765028c33`).
- Server-side run `51735759690` on 2026-12-25 staged a newer verified Canonical Data Pool with 1,000 rows (200 per stream) and reported `dataPoolReady=true`, but `releasePublished=false`. It is not yet available to phones until the provenance-checked publisher promotes that exact staging artifact.
- PR #51 improves the Settings action, public pull behavior, WorkManager status visibility and RAW source Draw ID diagnostics. CI on commit `4a31084701eb3bf53b3e62d23f52176a63774181` passed Android CI, API 35 SQLite instrumentation, CodeQL and Clean Source Guard. Later commits in this PR still require their own exact-head CI.
- CI/API 35 success is not a physical-device acceptance. First-install import, existing-install append/idempotency, real GitHub Device Flow and ANR reproduction/trace collection remain required before P0 can be marked complete.
- The app's `LOTOSI_GITHUB_APP_CLIENT_ID` was empty in the inspected Android CI environment. Public Release pull can still be anonymous; Device Flow pairing and phone-to-GitHub sync require the configured Repository Variable and a rebuilt APK.
