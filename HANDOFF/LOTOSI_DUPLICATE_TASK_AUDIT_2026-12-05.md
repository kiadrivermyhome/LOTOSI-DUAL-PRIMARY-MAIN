# LOTOSI — DUPLICATE TASK / WORKFLOW AUDIT

Date: 2026-12-05 (Asia/Ho_Chi_Minh)
Repository: kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
Canonical branch: main
Baseline HEAD: 637ffa0487790d83e92e4d3fb80cac22d2af31a3

## Executive result

One true duplicate execution was found and removed. Several pairs of files or classes initially looked similar but were confirmed to have distinct responsibilities and were retained. No historical task evidence was deleted.

## Confirmed duplicate removed

### Scanner regression tests were executed twice

Before cleanup:
- .github/workflows/source-policy.yml ran tools/source-audit/test_scan_operational_sources.py.
- .github/workflows/main.yml ran the same test file again.

Action:
- Keep the six scanner regression tests in Clean Source Guard only.
- Remove the duplicate test-only path trigger and test step from Android CI.
- Keep the Android CI archive-aware scan against the actual SHA-256-verified extracted provider DOM fixture.
- Keep the scanner implementation path trigger in Android CI because the implementation itself is used by that fixture scan.

This removes one repeated test execution without weakening either repository-wide Source Guard coverage or the Android fixture-integration check.

## Lookalike tasks that are NOT duplicates

| Items | Finding | Action |
|---|---|---|
| CreateFeatureArtifactUseCase vs CreateValidatedFeatureArtifactUseCase | Former is Deprecated and always REJECTED; latter is the one active schema-bound writer | Keep disabled compatibility stub; do not add another writer |
| P0.2/P3 Feature Flow Audit vs Main Connection Audit | First audits snapshot/catalog/builder/read-back; second audits app-wide caller/repository/UI connections | Keep both; label distinct scope |
| Forecast Receipt Freeze vs exact-target Evaluation | Freeze immutable pre-draw candidate; evaluator scores against a later TRUE canonical actual | Keep both |
| Rolling OOS vs paired Champion–Challenger | Single-track comparison to a null baseline vs exact paired model tracks on identical targets | Keep both |
| 3D V3.2 model helper vs online learner orchestration | Pure scoring/ranking primitives vs chronological replay/feedback/state construction | Keep separate; do not merge |
| Max 3D vs Max 3D Pro | Same 3-digit value domain, different product/pool identity | Keep independent model and state tracks |
| Historical Task Log records | Different baselines and acceptance results over time | Append new records; do not delete history |

## G1 project status

G1 is marked DONE by explicit owner acceptance on 2026-12-05. Older PARTIAL / NOT RUN descriptions remain historical records only and are not active prerequisites.

## G2/G3 work boundary

- G2: six-number SHADOW candidate for Mega 6/45 and Power 6/55.
- G3: 3D SHADOW candidate for Max 3D and Max 3D Pro, separate model/state.
- Lotto 5/35 remains one separate game manager and one LOTTO_POOL. DAY_13 and NIGHT_21 remain distinct draw identities for ingestion, source verification and exact forecast evaluation, but they feed **one shared AI_LOTTO training/model stream**; no per-session training state or checkpoint is allowed.
- No extra game/product. No production forecast integration. No trainer, checkpoint-resume or promotion activation.
- Formula/weights are immutable during source intake. Candidate outputs must cite exact input snapshot ID and history fingerprint, and must be tested for temporal leakage.

## File scope of this cleanup

- .github/workflows/main.yml: one duplicate scanner test invocation and test-only trigger removed.
- HANDOFF/LOTOSI_TASK_LOG_2026-12-04.md: task record appended.
- HANDOFF/LOTOSI_MASTER_STATUS_2026-12-05.md: current status addendum appended; P4 row no longer names G1 as a blocker.
- HANDOFF/G1_PHYSICAL_DEVICE_ACCEPTANCE_2026-12-04.md: owner acceptance override appended.
- HANDOFF/LOTOSI_P4_OLD_SOURCE_CANDIDATE_AUDIT_PRELIM_2026-12-05.md: intake sequence corrected for G1 DONE.
- This report added as the single detailed duplicate-classification record.

No application Kotlin, schemas, algorithms, AI weights, provider roster, 2-of-3 quorum, canonical history, training input or production pipeline was changed by this cleanup.


## Post-cleanup CI acceptance — exact cleanup commit fe7e740afc35a983a3bb0bcd2c9ca1d09c4578e9

- Clean Source Guard #47543058552: SUCCESS.
- Android CI #47543058550: SUCCESS on the same commit.
- 318 Unit Tests + 23 Android API 35 instrumentation tests = 341/341 PASS; failures=0, errors=0, skipped=0.
- CI artifact #15942900729, ZIP SHA-256 4eaec68ea8dffc93062d2bcc149ebce75b404900aafc86574d0cb0e72c8e6984, CRC PASS.
- APK: 7,224,032 bytes; SHA-256 264fc8a7ba25f572eea2d9316b2c5410d4359277b52341fbe1cc7a7ab20636c6.


## Feedback-learning task deduplication and priority — 2026-12-06

This addendum is based on a full read of all 26 Markdown files in `HANDOFF/` on canonical `main`, plus the owner-supplied 2026-12-04 handoff.

| Work item | Relationship | Decision |
|---|---|---|
| Forecast Freeze → exact-target Evaluation → feedback/diagnostics → rolling OOS → controlled SHADOW learning | Sequential stages of one loop, not duplicate tasks | Keep one ordered pipeline and one canonical record per semantic event |
| Forecast Evaluation contract vs Feedback Learning / Champion–Challenger plan | Evaluation creates verified outcomes; feedback evaluates methods over many outcomes | Keep both responsibilities; do not create parallel evaluators |
| General 3D ticket Forecast Receipt vs prospective Top-10 SPECIAL/V3.2 ranking receipt | Different prediction payload semantics | A typed G3 receipt may be added; do not force Top-10 into a 20-code/four-prize ticket schema |
| V3.2 all-prize pooled vs prospective SPECIAL-only | Different target sets, rankers and scoring scopes | Keep separate evaluators/model tracks; never cross-feed |
| Max 3D vs Max 3D Pro | Separate product/pool identities | Keep separate state and ledgers |
| Legacy positional 0.85/0.15 learner vs new feature-attribution / candidate-bank design | Competing approaches to learning from forecast errors, not two required concurrent production learners | New design is primary; positional method is optional SHADOW challenger only |
| Legacy Top-15/two-code selector vs evidence-controlled rotation | Competing selection policies | Do not port old selector as default; design/accept rotation from OOS evidence |
| Monte Carlo random-control vs feedback learner | Null/random baseline diagnostic vs learning from a frozen scored forecast | Keep the control; never treat its random hits as training labels |
| Rolling OOS diagnostics vs paired Champion–Challenger comparator | Null-baseline single-track diagnostics vs paired same-target comparison | Keep both; distinct statistical questions |
| P6 pairwise comparison vs Champion Registry/Promotion | Comparator calculates evidence; registry/approval chooses and persists a qualified model | Keep separate; comparator is not a model selector |

### Single-record rule
For each frozen forecast target there must be one immutable evaluation/diagnostic outcome record keyed by forecast run + exact actual draw identity + metric/evaluation version. It should contain or deterministically derive hits, false positives, missed actuals, feature attribution, rank/score breakdown and baseline delta. The downstream learner may derive a product/scope-specific training view from that record, but must not append a second journal containing duplicate outcome labels. The pre-draw forecast receipt remains a separate immutable record because it is created before the actual result exists.

A specialized Top-10 receipt/evaluator is allowed only where the general ticket-payload contract cannot represent the prospective ranking without inventing a four-prize/20-code ticket. Its evaluation store still has one authoritative result for that target/scope.

### Priority
The 2026-12-05 system-level feedback plan is primary. The 2026-12-06 G3 positional-feedback/rotation document is supplemental design only. No production learner, automatic weight update or rotation implementation is accepted by this audit.
