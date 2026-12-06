# LOTOSI P3 — Feature Store Readiness Audit

**Date:** 2026-12-07 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `main` only  
**Audited application commit:** `617a4193bbd627058a29c3b0fefae6e0bae90da6`

## 1. Disposition

**P3 data contracts and build orchestration exist. Production feature build remains blocked by the absence of approved production semantic definitions and calculators.**

This change adds a read-only P3 inventory entry point to Archive. It does not invent or approve formulas and it does not run the builder.

## 2. Connected caller path

`Archive button → DashboardUiEvent.AuditFeatureStore → DashboardViewModel.auditFeatureStore() → InspectFeatureStoreInventoryUseCase`.

AppContainer supplies:
- `FileFeatureSemanticCatalogRepository`;
- `FileFeatureArtifactRepository`;
- `FileDatasetSnapshotRepository`;
- the existing `ReadValidatedFeatureDatasetUseCase`;
- an intentionally empty `approvedProductionFeatureCalculators` registry.

The inventory is executed on `Dispatchers.IO`; the renderer receives only immutable UI state. No storage writes occur.

## 3. What is verified

### Feature Artifacts

For each artifact ID the inventory checks:
1. repository read and content-addressed artifact identity;
2. decoding of the embedded canonical `FeatureDataset`;
3. exact read through `ReadValidatedFeatureDatasetUseCase`;
4. source snapshot existence and exact snapshot ID, history fingerprint, product, pool, draw slot and cutoff;
5. equality of the validated dataset identity to the decoded artifact payload.

Corrupt, absent, undecodable or mismatched artifacts are counted invalid with a surfaced reason.

### Semantic Catalogs

A catalog must be decoded against its exact `FeatureSchemaDefinition`. Because the current catalog store does not persist an independent schema registry, the inventory discovers schemas only from already validated FeatureDataset artifacts.

Catalog files without a discoverable matching schema are classified as **unresolved**. The inventory does not infer their product/schema, count them as approved, or rewrite them.

### Calculator mapping

A catalog is build-ready only when:
- every definition has explicit APPROVED evidence;
- every distinct `formulaId + formulaVersion` has exactly one matching calculator;
- there are no duplicate calculator identities in the supplied registry.

A complete catalog without its calculator remains non-build-ready.

## 4. Current production blocker

The AppContainer deliberately registers:

`approvedProductionFeatureCalculators = emptyList()`

No production semantic definition/formula set is currently approved in the checked-in source. Therefore:
- no catalog is promoted from DRAFT by this audit;
- no feature formula is supplied from a field name or historical intuition;
- no production Feature Dataset/Artifact is built;
- no training pipeline is called.

Test-only catalog definitions and calculators in unit tests remain isolated fixtures and are not imported into production.

## 5. Read-only Dashboard output

Archive displays:
- catalog files, readable catalogs and unresolved catalogs;
- fully approved catalogs and build-ready catalogs;
- artifact file, valid and invalid counts;
- registered/duplicate calculator counts;
- each readable catalog's product/slot/version, approved fields and missing calculator count;
- up to five invalid artifact details.

This inventory proves only persisted structure, approval metadata and lineage. It does not prove that feature formulas are predictive or that any model has been trained.

## 6. Tests added

- empty stores report zero records and no build readiness;
- approved catalog + valid artifact remain blocked without a matching calculator;
- the same approved catalog becomes build-ready when the exact formula calculator is supplied in an isolated test;
- DRAFT catalog remains blocked even when a calculator exists;
- catalog without a discoverable schema is unresolved;
- artifact without its exact source snapshot is invalid;
- Dashboard reducer preserves inventory, approval, calculator and failure states.

## 7. Acceptance boundary

- One repository, one `main` branch.
- Android 11 / API 30+ only.
- No change to lottery products/schedules, source roster, 2-of-3 quorum, canonical history, predictor formulas, weights or training inputs.
- No test-only formula/approval is registered in production.
- No AI training, checkpoint resume or promotion is activated.

**Next P3 gate:** the owner/reviewer must approve the real feature specification per product/model track — field identity, formula expression/version, unit, source policy, lookback, cutoff policy, missing-value policy, value bounds and approval reference — before production calculators can be registered.
