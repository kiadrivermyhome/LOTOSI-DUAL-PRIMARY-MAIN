# LOTOSI — Fixed Password-Protected Backup/Restore

**Effective:** 2026-12-07  
**Canonical branch:** `main`  
**Minimum platform:** Android 11 / API 30+

## One fixed phone file

- `Download/LOTOSI/LOTOSI_BACKUP.lotosi`
- Never create timestamped files or numbered backup copies.
- Each new backup is fully encrypted in app cache first, then published under the one final name. Older duplicate rows are removed only after the new entry is published.
- Restore reads exactly one matching fixed file. Missing or duplicate matches fail closed.

## Numeric-only password

- Password must consist only of digits `0–9`.
- Minimum length: **8 digits**. UI and encryption core enforce the same rule.
- Backup requires entering the password twice and matching both entries.
- Restore requires the same password used during backup.
- No default password is embedded. The password is never stored in files, preferences, logs, or source.
- The in-memory password character array is cleared after the operation.
- Users must securely retain their password; LOTOSI cannot recover it.

## Encryption and restore integrity

- Entire ZIP archive encrypted with AES-256-GCM.
- Key derivation: PBKDF2-HMAC-SHA-256 with 310,000 iterations and fresh random 16-byte salt.
- Fresh random 12-byte GCM nonce; 128-bit authentication tag.
- Wrong passwords, modified ciphertext and truncated files are rejected before restore writes.
- After successful decryption, existing manifest, per-file SHA-256, path safety, SQLite integrity and foreign-key checks remain active.
- Restore remains blocked when canonical history is non-empty; files are not overwritten unless identical.

## CI acceptance

- Unit tests cover round-trip encryption, wrong password, tampering, fewer than 8 digits and non-digit rejection.
- Android instrumentation test verifies repeated backups leave one MediaStore row at the fixed path.
- Android API 30+ CI, Clean Source Guard and CodeQL must pass on the exact commit.
