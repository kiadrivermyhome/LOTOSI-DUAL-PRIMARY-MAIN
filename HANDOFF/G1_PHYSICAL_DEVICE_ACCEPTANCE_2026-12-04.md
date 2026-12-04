# LOTOSI G1 — PHYSICAL ANDROID DEVICE ACCEPTANCE

**Status:** NOT RUN — this checklist is a procedure, not evidence of execution.
**APK to test:** CI-tested code commit `1bac8e144fe55c477a031d3183ca54aa09841375`.
**Minimum platform:** Android 11 / API 30.
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`, branch `main`.

## A. Device and build identity

- [ ] Record device manufacturer/model.
- [ ] Record Android version and API level (must be API 30+).
- [ ] Record app version/build identifier and APK SHA-256: `5f9a6a9b46c230013c68f5a45e6a040b43efe7eb25d30b0509b67c5af261c29d` (6,543,124 bytes; CI artifact ID `15863917487`).
- [ ] Confirm fresh install or record whether app data was retained. Do not clear production user data without approval.
- [ ] Record local timezone is `Asia/Ho_Chi_Minh` and capture device date/time.

## B. Dashboard — five products and six draw slots

| Product | Slot | Display present | Discover tapped | Status/date recorded |
|---|---|---|---|---|
| Power 6/55 | EVENING | [ ] | [ ] |  |
| Max 3D Pro | EVENING | [ ] | [ ] |  |
| Mega 6/45 | EVENING | [ ] | [ ] |  |
| Max 3D | EVENING | [ ] | [ ] |  |
| Lotto 5/35 | DAY_13 | [ ] | [ ] |  |
| Lotto 5/35 | NIGHT_21 | [ ] | [ ] |  |

Confirm Lotto 13:00 and 21:00 are independent rows and never share a draw identity.

## C. Live discovery and refresh evidence

For each published product/date/slot, record:

- Product ID, source-confirmed draw ID, local draw date, published draw time and slot.
- Result payload exactly as published; keep 3D tokens as three-character strings with leading zeroes.
- For each of the three approved providers (XSKT, Minh Chính, Xổ Số Minh Ngọc): requested URL, final URL, HTTP status, retrieved-at timestamp, `Age`, `Date`, `ETag`, `Last-Modified` where present, parser version, raw response SHA-256 and normalized parsed result.
- Mark unavailable/not-published/invalid separately. Missing adapter or network failure is never `NOT_PUBLISHED`.
- Exact two-source matching pair, any third-source disagreement, and final discovery status.
- Only tap Manual Refresh when discovery returns one exact `QUORUM_TRUE` candidate. Confirm it re-fetches sources and re-evaluates evidence/chronology/admission.
- Record canonical history row count before and after. Verify no duplicate row, no overwrite and exact identity preservation.

## D. Required negative tests

| Scenario | Expected result | Canonical history mutation |
|---|---|---|
| Two valid independent sources match; third unavailable | `TRUE` / eligible for separate Admission | Exactly one insert only after re-fetch and Admission pass |
| Two valid sources match; third dissents | `TRUE` plus dissent audit | One insert only for agreeing pair after Admission |
| Only one valid source | `PENDING` | None |
| Three sources all disagree / no matching pair | `CONFLICT` or pending per report | None |
| Malformed or duplicate `Age` header | That source invalid and excluded from quorum/evidence | None from that source |
| Missing `Age` header | Record metadata as missing; do not invent zero | No age-only rejection; require other gates |
| Valid large `Age` value | Preserve exact numeric text; do not invent threshold | Follow approved policy only; no unspecified cutoff |
| Wrong product/draw ID/date/slot | Invalid or pending | None |
| Chronology/Admission rejected | `ADMISSION_REJECTED` | None |
| Duplicate refresh / existing identity | Idempotent or storage conflict as defined | No duplicate or overwrite |
| Evidence/audit persistence failure | `STORAGE_REJECTED` | None |

## E. Final evidence pack

- [ ] Screenshot of dashboard with all six rows.
- [ ] Screenshot/export of each tested source outcome and exact draw identity.
- [ ] App log/export containing redacted provider metadata and SHA-256; never include cookies, authorization headers or private credentials.
- [ ] Before/after canonical history counts and exact stored identity keys.
- [ ] Immutable evidence record IDs and successful read-back/integrity verification for admitted captures.
- [ ] Audit IDs for rejected/conflicting attempts and proof canonical history did not change.
- [ ] Device/API details and tester timestamp.

## F. Release gates

- Emulator CI on commit `1bac8e1…`, run [#47380365343](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47380365343): **195/195 PASS** (180 Unit + 15 API 35 instrumentation); APK SHA-256 above. Artifact ZIP SHA-256: `396691d33dcecdd984ae90a434f67c85f36c866adf681e17886e426d5c4a1169`.
- Source Guard for tested code commit [#47380365352](https://github.com/kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN/actions/runs/47380365352): **PASS**. Prior checklist commit `e0e1b52cea0c36005d4924e0243c6a4739d1abe3` also passed Source Guard #47378436974. The current checklist was updated after CI verification; its documentation commit is subject to the newly triggered Source Guard run.
- Physical-device live-provider Manual Refresh: **NOT RUN until this checklist is executed**.
- Maximum HTTP `Age` threshold: **NOT APPROVED**. No numeric cutoff may be inferred.
- Branch protection: **not effective** while GitHub warns rules will not be enforced for this Private repository under the current plan.
- No research capture may be promoted to canonical history without the live Manual Refresh acceptance path. No Training Receipt, AI training or model promotion until separate owner approval.
- Do not change source roster, 2-of-3 invariant, schedules, algorithm, AI weights or historical training inputs during this acceptance.