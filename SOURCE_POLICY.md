# LOTOSI — Clean Source Workspace

This repository is the canonical LOTOSI project workspace.

## Source policy (hard gate)
- The canonical application source must be authored and maintained in this repository.
- The uploaded `LOTOSI_MAIN_UPLOAD_PACKAGE_2026-12-03.zip` is a temporary confirmation/reference package only. It is not an authorized source-of-truth and must not be extracted, built, republished, or used to populate application code.
- Vietlott is prohibited everywhere in executable code, tests, fixtures, workflows, configuration, resources, and source provenance.
- Intended primary sources: XSKT.com.vn and Minh Chính. A draw is eligible only when both independently verify the same draw. Missing evidence or disagreement means UNVERIFIED/REJECTED (fail closed).
- Do not invent Minh Chính endpoints or parser contracts. Source integration remains blocked until domain identity, endpoints, formats, draw identity, cadence, and capture evidence are independently verified.
- Preserve algorithm, model weights, training data, and production pipeline except minimal source-policy enforcement.
- Android minimum API: 30 (Android 11+).

## Workspace status
This commit establishes only repository policy and CI guardrails. It does not claim that the Android application source has been migrated or that dual-primary ingestion is implemented.

## Required acceptance
Before application source is added:
1. Repository-wide case-insensitive scan returns zero Vietlott traces in all tracked runtime/test/config/workflow files.
2. Add negative tests rejecting prohibited source IDs, hostnames, URLs, legacy provenance labels, and imported records.
3. Verify XSKT and Minh Chính independently with retained source captures, hashes, parser versions, retrieval timestamps, draw identifiers, and chronology checks.
4. Agreement is mandatory before canonical history, receipt issuance, learning admission, Feature Store, training, backtest/OOS, or prospective forecast.
5. Run Android 11+ compile, unit, and instrumentation tests; publish evidence and artifact hashes.

The ZIP confirmation package is deliberately excluded from the source workflow.
