# LOTOSI — Canonical Clean-Source Policy

This repository is the canonical LOTOSI project workspace. The only accepted source tree is maintained directly on `main`.

## Three-source policy (latest user decision)

The three intended result sources are:
1. **XSKT.com.vn**
2. **Minh Chính**
3. **XoSo.xyz**

`TRI_SOURCE_INTERCHANGEABLE=true`: these sources may substitute for one another when a source is unavailable or has missing data. All three are not required for every draw. Normalize accepted records to the canonical schema and retain independent provenance and SHA-256 capture evidence for every source used.

- A disagreement between sources for the same draw identity is `CONFLICT`; never silently select one result.
- A source being unavailable or not yet publishing a draw is not, by itself, a conflict.
- The exact independent-source quorum required for `VERIFIED` and `learningEligible` must be explicitly specified and tested before enabling admission. Do not invent a quorum. Until defined, fail closed: no unverified record enters canonical history or model inputs.
- Do not add a fourth source without an explicit user decision.
- Vietlott is prohibited as a source in all ingestion, adapters, parsers, endpoints, schedules, manual refresh, reconciliation, provenance, receipt issuance, learning admission, Feature Store, training, backtest/OOS, forecasting, tests, fixtures, configuration, resources, workflows, and imported records. Legacy records with prohibited provenance must be quarantined/excluded from canonical history and model inputs; preserve audit evidence where appropriate.

## ZIP handling

`LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip` is a temporary confirmation/reference package only. It is not the source of truth. Do not extract, build, republish, or populate application source from it. Replace it only after a clean source tree has been implemented and validated directly in this repository.

## Engineering constraints

- Preserve prediction algorithms, AI weights, production pipeline, and training data except minimum changes needed for source-policy enforcement and provenance isolation.
- Android minimum API 30 (Android 11+) only.
- Preserve chronology/future-leakage safeguards, source evidence, provenance, persistent neural checkpoints, and training receipts.
- Keep one canonical source tree and one accepted Master Baseline. Avoid parallel branches and duplicate packages.

## Required source evidence

Before implementing each adapter, verify source identity/ownership, real endpoint and page/API format, product coverage, draw IDs, dates/times, update cadence, and stable result references. Never invent endpoints or parser contracts. Retain raw capture hashes, parser versions, retrieval timestamps, source identity, draw identity, and chronology guards.

## Admission and reconciliation

Normalize each source independently. Reconcile by canonical product + draw identity (including distinct Lotto 5/35 13:00 and 21:00 slots). Any disagreement is `CONFLICT`. Missing or unavailable evidence remains pending/unverified as appropriate. Only records meeting the documented and tested independent-source quorum may be marked `VERIFIED` or `learningEligible`.

## Workspace status

The current repository contains policy/documentation scaffolding and legacy workflow/package files; it does not yet contain a completed clean Android application source tree. Do not claim tri-source ingestion, Android compilation, tests, or APK build as complete until observed and evidenced.

## Acceptance gates

1. Repository-wide source scan across Kotlin/Java, tests, manifests, Gradle, workflows, resources, assets, SQL/migrations, bundled datasets, caches, backups, checkpoint metadata, and docs.
2. Negative tests reject prohibited source IDs, hostnames, URLs, legacy provenance labels, and imported records.
3. Independent XSKT.com.vn, Minh Chính, and XoSo.xyz adapters and deterministic reconciliation are verified with retained evidence.
4. Provenance is traced through canonical history, receipt issuance, learning admission, Feature Store, training, backtest/OOS, and prospective forecast.
5. Android API 30+ platform check, Kotlin compile, unit tests, instrumentation tests where available, APK build, and secret scan.
6. Only after clean scans and test evidence, replace the temporary ZIP with a newly generated clean Master package and record SHA-256, ZIP CRC, file counts, Kotlin source/test counts, commit SHA, and CI evidence.
