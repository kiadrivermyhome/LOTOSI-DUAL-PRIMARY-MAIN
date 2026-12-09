# LOTOSI — LOTTO 5/35 Predictor Registration Audit

**Date:** 2026-12-09 (Asia/Ho_Chi_Minh)  
**Repository:** `kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN`  
**Branch:** `work/ui-security-final`  
**Scope:** LOTTO_5_35 model registration, predictor source readiness and runtime connection.  
**Product boundary:** Five LOTOSI US-style lottery products only. No Vietlott source, code, fixtures or admission path.

## 1. Finding

The product and model stream are already routed correctly:
- Product: `LOTTO_5_35`
- Pool: `LOTTO_POOL`
- Model: `AI_LOTTO`
- Manager: `LOTTO_5_35_MANAGER`
- Draw slots: `DAY_13`, `NIGHT_21`
- Training input scope: one chronological `ALL_SESSIONS` stream.

The missing component is the actual Lotto 5/35 Predictor implementation and its executable runtime registration. The dashboard warning was produced from the code-defined `LOTOSIModelRegistry`, whose Lotto descriptor previously had `NO_PREDICTOR_REGISTERED` and an empty predictor entry list. The separate history-coverage gate requires 365 full calendar dates with exactly one DAY_13 and one NIGHT_21 record per date; that gate does not create or substitute for a Predictor runtime.

The management supervisor and dataset snapshot routing do not create or select a predictor. The model inventory was code-defined metadata only; it is not a durable runtime Model Registry.

## 2. Current source evidence

### 2.1 Engines that cannot be reused as a Lotto predictor

- `SixNumberOnlineLogisticShadowEngine` and `RunSixNumberShadowDiagnosticUseCase` explicitly support only `MEGA_6_45` and `POWER_6_55`. The diagnostic use case rejects other products.
- Existing 3D SHADOW engines support `MAX_3D` and `MAX_3D_PRO` with their own product/pool and token contracts.
- No current production-source LOTTO_5_35 main-number predictor runtime was identified in the canonical repository.

Do not register an incompatible engine by changing only product IDs or output counts.

### 2.2 Historical source candidate is not accepted as a Lotto model

The earlier P4 audit of old repository archive `kiadrivermyhome/LOTOSI-Android-Test`, commit `4783aa74ab4e476d1e68a264eba6c6948adf2aa4`, recorded:
- An isolated six-number online-logistic scorer for Mega/Power, with source parity and product-adapter requirements still outstanding at audit time.
- A separate historical `predictSpecialFromHistory` frequency/gap path for a 1..12 special-number channel. The old registry classified the general special route as UNKNOWN / research review, not production-approved.
- No accepted five-main-number 5/35 predictor source, no complete golden-output parity suite for a 5/35 engine, and no established source license/ownership evidence in that archive.

Therefore neither the six-number scorer nor the historical Bonus baseline is authorization to create or activate an AI_LOTTO predictor. The historical archive also contains prohibited legacy source/admission references and must not be imported wholesale.

### 2.3 Existing LOTTO Feature Catalog is not a Predictor

`StandardFeatureModelCatalogRegistry` defines four descriptive feature families (frequency, adjacent density, heavy/light baseline deviation and gap) for MAIN and BONUS channels with 15/30/60/90-day windows. Those definitions are DRAFT. A calculator or feature catalog does not, by itself, define a candidate ranking policy, model weights, validated predictor or training runtime.

No unreviewed score blend, arbitrary weights, guessed ranking directions or copied Mega/Power formula may be introduced to make the registry display green.

### 2.4 Training is independently disabled

`AppContainer` wires `AdmittedNeuralTrainingPipeline` to a deliberate executor stub that returns `completed=false` with “No production trainer is wired; execution remains disabled.” Checkpoint and receipt storage do not prove model training exists. Training, resume and promotion must remain disabled.

## 3. Registration contract now recorded

The current branch adds a product-specific typed contract for the pending LOTTO_5_35 predictor:
- Main channel: exactly 5 unique numbers in 1..35.
- Bonus channel: exactly 1 number in 1..12.
- Bonus is ranked/scored separately from main numbers.
- One model stream and one chronological `ALL_SESSIONS` history combining both draw slots.
- Forecast and Evaluation identities still retain the exact target slot (`DAY_13` or `NIGHT_21`).
- No Champion, candidate selection, Training or Promotion is enabled.

The Model Registry status is now explicit: `PREDICTOR_SOURCE_PENDING`. This means the model stream and output contract are registered but no executable, source-approved Predictor is registered. It must not be described as a working predictor.

The dashboard shows the 5+Bonus contract and the missing runtime condition rather than the ambiguous generic “NO PREDICTOR REGISTERED” warning.

## 4. Remaining work before a runnable SHADOW predictor

1. Obtain an accepted LOTTO_5_35 main-number predictor source or explicit approval for a newly specified experimental baseline. Preserve source provenance and licensing.
2. Define a separate Bonus 1..12 method; do not append Bonus into the five-main-number ranking.
3. Create a pure typed adapter from validated LOTTO_5_35 `DatasetSnapshot` with exact `ALL_SESSIONS` scope. Preserve chronological ordering and both source slots.
4. Add exact deterministic golden tests for complete MAIN and BONUS ranking, tie-breaks, numeric ranges, duplicate rejection and repeatability.
5. Add cutoff/no-future-leakage tests, slot identity tests, input coverage tests and a source-isolation guard. A DAY_13 target must not be evaluated against NIGHT_21 actual, or vice versa.
6. Register the accepted predictor ID/version in the runtime registry; connect it through AppContainer and the explicit SHADOW forecast workflow to immutable Forecast Receipt and Evaluation Receipt.
7. Compare it against a predeclared uniform/hypergeometric baseline using the same target draws and ticket budget.
8. Keep it SHADOW-only through rolling-origin/OOS. No Champion selection, training, checkpoint resume or promotion until separate acceptance.

## 5. Acceptance boundary

This change records and displays the model's correct product-specific output contract and its source/runtime blocker. It does **not** claim a Lotto 5/35 prediction engine is implemented, runnable, trained or forecast-ready. No predictor formula, weight, training dataset, canonical history, source roster, quorum, forecast output or production route was changed.

The Lotto history window is 365 full calendar dates in one pooled `ALL_SESSIONS` stream. Every date must contain exactly one verified `DAY_13` and one verified `NIGHT_21` draw (365 records per slot, 730 total). The slots remain separate draw identities for evaluation but do not become separate model, feature-state, weights or checkpoint streams. This history-coverage rule is separate from predictor registration.
