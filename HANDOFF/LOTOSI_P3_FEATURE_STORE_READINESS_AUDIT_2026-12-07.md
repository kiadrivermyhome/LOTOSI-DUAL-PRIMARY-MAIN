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


---

## P3 IMPLEMENTATION UPDATE — 2026-12-07 — CANDIDATE CATALOGS AND DETERMINISTIC CALCULATORS

**Exact application source commit:** `e9c4b8e7d48878f83c33873ae0235c3c355af4d9`  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `main` only

### Implemented scope

P3 now contains a deterministic candidate-feature registry for all five product streams, with separate 3D feature scopes:

| Product/model stream | Feature scope | Fields |
|---|---|---:|
| MEGA_6_45 | NUMBER_CHANNELS | 540 |
| POWER_6_55 | MAIN + SPECIAL channels | 1,320 |
| LOTTO_5_35 | MAIN + BONUS, one ALL_SESSIONS stream | 752 |
| MAX_3D | ALL_PRIZES | 4,000 |
| MAX_3D | SPECIAL_ONLY | 4,000 |
| MAX_3D_PRO | ALL_PRIZES | 4,000 |
| MAX_3D_PRO | SPECIAL_ONLY | 4,000 |
| **Total** | **7 catalog scopes** | **18,612** |

Eight deterministic calculator identities cover Frequency, Density, Heavy/Light and Gap for numeric channels and three-digit tokens.

### Formula contract

- Numeric streams count exact candidate appearances within the field's declared lookback and channel.
- Density counts appearances of the immediately adjacent values in that same channel; channel edges are clipped.
- Numeric Heavy/Light is the signed standardized deviation from the uniform per-draw inclusion baseline, using the channel's draw count and candidate inclusion probability.
- Numeric Gap is the number of prior draws since the latest candidate appearance; an unobserved candidate is explicitly represented as lookback size + 1.
- 3D fields preserve three-character tokens from 000 through 999. ALL_PRIZES uses all 20 validated prize values per prior draw. SPECIAL_ONLY uses only the two SPECIAL values. Each scope has its own schema, catalog and calculator input identity for both MAX_3D and MAX_3D_PRO.
- 3D Heavy/Light is a descriptive observed-count minus within-scope equal-token mean delta; it is not represented as a significance test or predictive advantage.

### Lookback and scope rules

- Mega 6/45 and Power 6/55: 3-, 6- and 9-month candidate windows.
- Lotto 5/35: 15-, 30-, 60- and 90-day candidate windows on one chronological ALL_SESSIONS feature stream. DAY_13 and NIGHT_21 remain distinct draw identities only.
- Max 3D and Max 3D Pro remain separate products/pools. Within each product, ALL_PRIZES and SPECIAL_ONLY remain independent feature scopes.

### Implementation and storage controls

- Catalog format v2 adds an explicit expanding-prior-history lookback for the two 3D scopes; legacy catalog v1 decoding remains supported.
- The builder memoizes immutable calculation contexts per distinct lookback and unions the exact source-draw lineage for each target sample.
- Feature dataset and artifact payload limits are aligned at 64 MiB.
- Inventory can resolve registered schemas without relying on an existing feature artifact.
- Standard catalogs are created and appended idempotently only when the user invokes P3 inventory. Catalog generation and file writes no longer run in Application startup; the operation executes on Dispatchers.IO.
- Bootstrap accepts DRAFT metadata only. It rejects attempted self-approval and reports catalog persistence conflicts. The inventory remains read-only after bootstrap.
- The validated artifact writer/reader and exact snapshot lineage gates remain the only feature artifact path.

### CI evidence on the exact application commit

- Clean Source Guard run **#47732788418**: **SUCCESS** on `e9c4b8e7d48878f83c33873ae0235c3c355af4d9`.
- Android CI run **#47732788448**: same exact source SHA. Android API 30+ gate, Kotlin compilation, unit-test step, Debug APK build, stable signing-certificate check and KVM setup are **PASS**. Android API 35 SQLite instrumentation is **IN PROGRESS** and artifact upload is pending at the time of this audit update. Do not report full Android CI acceptance until the run concludes and its XML/artifact is inspected.

### P3 disposition

**P3 implementation is complete at deterministic candidate-feature / DRAFT / SHADOW readiness. Production feature building remains fail-closed because the seven catalogs have no owner/reviewer approval reference, reviewer identity and approval timestamp.** The eight calculators are implemented and registered for deterministic testing/replay, but their presence does not promote any DRAFT definition to APPROVED or BUILD-READY.

No predictor formula or weights, canonical historical data, training labels, lottery schedule, active source roster, 2-of-3 quorum, neural training runtime, checkpoint resume or model promotion was changed or enabled. No feature dataset or AI training job is created by catalog bootstrap.

---

## P3.3 CATALOG LOCATION / END-TO-END CONNECTION — 2026-12-07

**Catalog source:** `StandardFeatureModelCatalogRegistry.kt` in production source.

**Runtime storage:** Android app-private `context.filesDir/feature-catalog/{catalogId SHA-256}.catalog`, written by `FileFeatureSemanticCatalogRepository`. The files are created on the first explicit Archive action **KIỂM TRA FEATURE STORE (P3)**; they are not static files in the GitHub source tree.

**Contents:** 7 schema-bound catalog scopes / 18,612 definitions; all are currently DRAFT. The inventory resolves schemas from the registered standard registry and displays the seven catalogs independently from generated Feature Artifacts.

**P3.3 wired path:** `CreateDatasetSnapshotUseCase → CreateSnapshotAndBuildFeatureDatasetUseCase → BuildPersistFeatureDatasetUseCase → DeterministicFeatureDatasetBuilder → CreateValidatedFeatureArtifactUseCase → FileFeatureArtifactRepository → ReadValidatedFeatureDatasetUseCase`.

The P3.3 orchestration now has a direct end-to-end test with an isolated test-approved catalog. It verifies deterministic replay, typed artifact persistence and validated read-back. A separate seed test verifies all seven catalog files, 18,612 definitions, read-back and idempotency.

P3.3 connection readiness is distinct from catalog approval: a 7/7 readable catalog inventory, 8 unique calculators, zero unresolved schemas, zero duplicate calculator identities and zero invalid artifacts can be shown as **P3.3 CONNECTION PASS**. Production BUILD-READY remains blocked while the standard catalog definitions are DRAFT; no approval evidence is fabricated.
