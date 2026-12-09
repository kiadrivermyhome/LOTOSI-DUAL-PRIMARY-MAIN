# LOTOSI — LOTTO 5/35 SHADOW Runtime Wiring Audit

**Date:** 2026-12-09 (Asia/Ho_Chi_Minh)  
**Repository:** \`kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN\`  
**Working branch:** \`work/ui-security-final\`  
**Scope:** Wire the existing online-logistic SHADOW method to LOTTO 5/35 without changing the MEGA/POWER implementation.

## 1. Result

LOTTO 5/35 now has a product-specific SHADOW scorer and an executable application route. It uses the existing online-logistic replay method and keeps MAIN and BONUS channels independent.

- MAIN: five distinct numbers in 1..35.
- BONUS: one number in 1..12.
- Input: one verified canonical \`LOTTO_POOL\` snapshot with \`ALL_SESSIONS\`.
- Target: one exact \`DAY_13\` or \`NIGHT_21\` draw, locked before calculation.
- Forecast: five-number MAIN ticket plus its independently selected BONUS.
- Persistence: shared immutable Forecast Receipt journal.
- Evaluation: shared exact-target Forecast Evaluation journal.
- OOS: shared rolling OOS path accepts both LOTTO slots in one model track and reports MAIN hit rate plus independently measured BONUS hit rate and the uniform 1/12 reference.

## 2. Reused method — no MEGA/POWER changes

The LOTTO scorer mirrors \`SixNumberOnlineLogisticShadowEngine\`:

- Initial coefficient vector: \`[-1.4, 0.25, 0.15, 0.10]\`.
- Learning rate: \`0.035\`.
- L2 term: \`0.0005\`.
- Replay cap: latest 500 chronological draws.
- Features: full-window frequency, recent-20 frequency, and gap; sigmoid clamp and deterministic score tie-break are retained.
- MAIN runs 35 independent candidate scores against five positive labels per draw.
- BONUS runs a separate 12-candidate score channel against one positive label per draw.
- MAIN and BONUS retain different learned weight vectors. Their scores are not blended.

The six-number scorer, selector, forecast path, weights and output are unchanged.

## 3. Runtime wiring

New domain components:

- \`LottoFiveThirtyFiveOnlineLogisticShadowEngine\`
- \`LottoFiveThirtyFiveWeightedTicketSelector\`
- \`RunLottoFiveThirtyFiveShadowDiagnosticUseCase\`
- \`LottoFiveThirtyFiveShadowForecastTargetResolver\`
- \`FreezeLottoFiveThirtyFiveShadowForecastUseCase\`

Application wiring now exposes the diagnostic and freeze use cases through \`AppContainer\`, \`DashboardViewModel\`, \`DashboardViewModelFactory\`, and the Dashboard screen. The UI offers separate requests for DAY_13 and NIGHT_21 and shows MAIN and BONUS rankings separately.

The Model Registry now records two SHADOW predictor scopes under \`AI_LOTTO\`:

- \`MAIN_NUMBER_5_OF_35\`
- \`BONUS_NUMBER_1_OF_12\`

The stream status is \`SHADOW_FORECAST_EVALUATION_CONNECTED\`. Champion, candidate selection, Training and Promotion flags remain false.

## 4. History and identity invariants

- The training/input snapshot is always \`ALL_SESSIONS\`.
- Source rows preserve their exact draw slot and chronology.
- The forecast target remains exactly \`DAY_13\` or \`NIGHT_21\`; it is never replaced by the later session if processing crosses the target time.
- Existing verified canonical history and immutable evidence are reused. No second history store, new source, new source quorum, schedule change or canonical write path is introduced.
- The shared Forecast Freeze boundary validates snapshot lineage and ensures every draw is strictly before the target.
- LOTTO forecast candidates are rejected unless each contains exactly five valid MAIN values and one BONUS value.

## 5. Evaluation and OOS

The existing evaluator already compares MAIN hits and BONUS exact-match separately for each ticket. The rolling OOS summary now also exposes:

- \`averageBonusHitRate\`: observed proportion of ticket BONUS values matching the actual Bonus.
- \`averageBonusBaselineHitRate\`: uniform one-of-twelve reference (\`1/12\`).

The two-session OOS test verifies exact target-slot matching and these separate metrics.

## 6. Explicit limitations — not claimed as complete

This runtime is the same SHADOW online-logistic replay approach already used by MEGA/POWER. It recomputes its weights from the bounded historical snapshot for each run; it does not persist a continuing online-model checkpoint.

The separate P7 Neural Training executor in \`AppContainer\` remains a deliberate stub. The LOTTO semantic Feature Catalog also remains DRAFT and is not used as an approval bypass. Therefore:

- Neural checkpoint training/resume is still disabled.
- Champion selection and Promotion remain disabled.
- No model is declared statistically certified or guaranteed to predict a winning ticket.

## 7. Validation status

New tests cover:

- MAIN 1..35 and BONUS 1..12 candidate domains.
- Bonus changes do not alter MAIN weights or MAIN scores.
- ALL_SESSIONS snapshot enforcement.
- deterministic five-number ticket generation and separate Bonus selection.
- exact target-slot preservation and Forecast Receipt freezing.
- separate LOTTO BONUS OOS accuracy and 1/12 reference.

GitHub Actions results must be attached to the exact resulting commit before any merge decision. No merge is authorized by this change.
