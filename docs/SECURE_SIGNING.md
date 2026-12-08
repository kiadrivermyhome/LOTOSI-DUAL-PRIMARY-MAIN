# LOTOSI Android signing key rotation

## Scope

This procedure rotates the **Debug** signing key used by the canonical Android CI. It does not create or configure a Release signing key. Never reuse the debug key or its passwords for a release build.

The old debug keystore and password were present in the public repository. Treat the old certificate as compromised. Deleting the old file from the current source tree does not remove it from Git history or old APKs.

## 1. Generate a new debug keystore on the trusted Windows PC

Open PowerShell in a private working folder. Confirm that `keytool` is available (it is included with the JDK bundled by Android Studio).

Generate a new key. Keytool prompts for the keystore password and key password; use new values and do not reuse the old password:

```powershell
keytool -genkeypair -v -keystore .\lotosi-debug-rotated.jks -storetype JKS -alias lotosi-debug -keyalg RSA -keysize 2048 -validity 10000
```

Record the two passwords securely. Do not put them in a script, source file, ZIP shared publicly, or chat.

## 2. Read the new certificate fingerprint

Run:

```powershell
keytool -list -v -keystore .\lotosi-debug-rotated.jks -alias lotosi-debug
```

Enter the keystore password when prompted. Copy the `SHA256` fingerprint exactly as printed. The CI normalizes colon-separated or unseparated hexadecimal fingerprints.

## 3. Convert the keystore to Base64 for GitHub Actions

In the same PowerShell folder:

```powershell
$bytes = [System.IO.File]::ReadAllBytes((Resolve-Path ".\lotosi-debug-rotated.jks"))
[Convert]::ToBase64String($bytes) | Set-Clipboard
```

The Base64 value is now on the clipboard. Paste it directly into the GitHub Actions Secret in the next step. Do not paste it into chat or commit it to the repository. Clear the clipboard after saving:

```powershell
Set-Clipboard -Value ""
```

Keep the local JKS file in a private, backed-up location. Never upload it into the source repository.

## 4. Create five repository Actions Secrets

Open:

`https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/settings/secrets/actions`

Create these **Repository secrets** with exact names:

| Secret name | Value |
|---|---|
| `LOTOSI_DEBUG_KEYSTORE_BASE64` | Base64 value copied from PowerShell |
| `LOTOSI_SIGNING_STORE_PASSWORD` | New keystore password |
| `LOTOSI_SIGNING_KEY_PASSWORD` | New key password |
| `LOTOSI_SIGNING_KEY_ALIAS` | `lotosi-debug` |
| `LOTOSI_DEBUG_CERT_SHA256` | New certificate SHA256 fingerprint |

These secrets belong in `LOTOSI-DUAL-PRIMARY-MAIN`, not in the separate LoteAI PWA repository. GitHub does not display stored secret values after saving.

## 5. CI validation

After the five secrets are saved, the Android CI workflow will:

1. Require all five secrets (a partial configuration fails).
2. Decode the keystore into the ephemeral GitHub runner's temporary directory.
3. Validate the keystore password and alias without printing secret values.
4. Build the Debug APK using the new key.
5. Verify the APK certificate fingerprint against `LOTOSI_DEBUG_CERT_SHA256`.
6. Run the Android API 35 instrumentation tests using the same debug key.

A successful workflow run is required before accepting the security change. Do not mark the rotation complete merely because the secrets exist.

## 6. Device installation consequence

An APK signed with the new debug certificate cannot update an installed APK signed with the old certificate. Export/backup app data first where needed, uninstall the old debug app, then install the newly signed APK. This does not change the app's production data or AI algorithms; it is an Android package-signature constraint.

## Security notes

- Never send the keystore file, Base64 value, passwords, or private key through chat.
- Do not use this debug key for release distribution.
- The old debug certificate remains compromised even after this rotation because copies may exist in Git history, prior clones, caches and artifacts.
