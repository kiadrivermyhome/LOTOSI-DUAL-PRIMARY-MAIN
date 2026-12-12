# LOTOSI GitHub Device Sync — one-time setup

## What the phone does

- GitHub → phone: first-install bootstrap queries the `data-pool-current` Release through the GitHub REST API, finds the manifest and ZIP by Release asset ID, downloads them with `Accept: application/octet-stream`, verifies the bundle SHA-256, then imports only into an empty local store.
- Phone → GitHub: after a new canonical row is saved, WorkManager exports a full point-in-time SQLite snapshot plus immutable source-evidence metadata/raw bodies and uploads it to the `phone-sync-inbox` Release. One latest full snapshot is kept per device; a newer snapshot is uploaded before the previous asset for that device is removed.
- GitHub Actions merges phone snapshots as an append-only union. An existing canonical identity with different contents is a hard conflict. The data-pool Release is republished only when each of the five product streams has at least 161 consecutive natural Draw IDs and all canonical TRUE rows pass the existing 2-of-3 source-evidence, SHA-256 and metadata checks. LOTTO_5_35 uses one combined ALL_SESSIONS stream of 161 draws; every row retains its DAY_13 or NIGHT_21 identity. The minimum is 805 canonical TRUE rows total.
- If the phone is offline, WorkManager retries. It also resumes periodic sync after an app restart. Identical snapshots are content-addressed and are not uploaded twice.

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

The APK supports both visibility modes without changing the Data Pool address:

- While the repository is Public, the Release API requests may be anonymous. If the phone has already paired with GitHub, it may use its encrypted user access token.
- If the repository is later made Private, the phone must first complete GitHub App Device Flow. The bootstrap worker obtains a current user access token (refreshing it when possible), calls `GET /repos/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/releases/tags/data-pool-current`, resolves `LOTOSI_DATA_POOL_MANIFEST.json` and the versioned ZIP by their uploaded Release asset IDs, then downloads each asset through `GET /repos/{owner}/{repo}/releases/assets/{asset_id}` with `Accept: application/octet-stream`.
- The Bearer token is attached only to `api.github.com`. Redirects are followed manually and restricted to the approved GitHub asset hosts; the Authorization header is never forwarded to a CDN.
- A 401 requires reconnecting LOTOSI to GitHub. A 403 requires checking the GitHub App installation and repository Contents permission. A 404 may mean that the Release is not published or that the account cannot access the Private repository.
- After Device Flow succeeds, LOTOSI immediately replaces any unauthenticated pending bootstrap retry and attempts the download again. Existing local Canonical History is never overwritten.
- For download-only access, the GitHub App needs repository Contents: read. The current phone-to-GitHub inbox upload feature also writes Release assets, so that separate feature needs Contents: write. Do not grant Administration, Actions, Secrets, Workflows or organization permissions.

The repository remains Public at present. Do not switch it to Private until the GitHub App is registered and installed, the Client ID is supplied to the build, and private Release access has been tested successfully on a real phone.

## Automatic upload and server processing

- Inbox Release tag: `phone-sync-inbox`.
- Data Pool Release tag: `data-pool-current`.
- Device snapshots are named using a device-specific identifier and the full archive SHA-256 prefix.
- A repository-dispatch event requests prompt processing; the workflow can also be started manually from GitHub Actions. It does not reprocess an unchanged inbox on a cron schedule.
- The server workflow merges only matching or new immutable canonical identities. Conflicting payload, source metadata, raw-body hash or schema blocks the update.
- The inbox retains one latest full snapshot per device. Old snapshots are removed by the phone only after a newer snapshot for that same device has uploaded successfully.
- If any of the five product streams does not yet have its required 161 consecutive verified draws, snapshots remain in the inbox and no incomplete data pool is published. LOTTO_5_35 is counted once as the combined ALL_SESSIONS stream, not as 161 draws per session.

## Data protection

- The repository is currently **Public**. Release assets in `phone-sync-inbox` and `data-pool-current` are therefore publicly downloadable. The upload package contains lottery history and public-source evidence only, but do not use this sync path for private or personal files. Repository visibility has not been changed.
- Device upload contains only the canonical SQLite database and the immutable-source-evidence folder. It does not include neural checkpoints, model weights, forecasts, personal files or GitHub credentials.
- Local history is never replaced by a cloud snapshot. GitHub merging is append-only and rejects immutable identity conflicts.
- The local bootstrap also skips if any canonical history, evidence or audit rows already exist. Existing phones upload to GitHub; the existing-install automatic pull of newly merged remote records has not yet been implemented (GitHub → phone currently seeds first installs only).
- Disconnecting the GitHub App in Android removes the encrypted local token. The user can also revoke the App authorization from GitHub Settings → Applications.

## CI/build configuration

Set `LOTOSI_GITHUB_APP_CLIENT_ID` as a repository Actions variable. GitHub Actions injects it into Gradle as a BuildConfig public identifier. If the variable is absent, the APK still builds but the GitHub pairing button remains disabled and device upload stays off.

## Current limitation

The repository must have a GitHub App installed and the Client ID variable configured before a phone can authorize. In addition, the first `data-pool-current` Release will not exist until trusted source data has populated all five product streams to 161 consecutive verified draws each (at least 805 canonical TRUE rows total). LOTTO_5_35 uses one combined ALL_SESSIONS stream while preserving DAY_13 and NIGHT_21 on each row. Before that point, an existing phone with local canonical data can upload snapshots to `phone-sync-inbox`; the server keeps them there until a valid complete pool can be published.