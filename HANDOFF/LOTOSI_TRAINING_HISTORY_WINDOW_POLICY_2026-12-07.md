> **SUPERSEDED — 2026-12-11:** This file records the historical 365-calendar-day policy only. It is not the current training or forecast input rule. The authoritative policy is now exactly 161 consecutive natural provider Draw IDs per product; LOTTO 5/35 uses one pooled 161-draw `ALL_SESSIONS` stream across `DAY_13` and `NIGHT_21`. See [LOTOSI_FIXED_161_DRAW_INPUT_WINDOW_POLICY_2026-12-11.md](LOTOSI_FIXED_161_DRAW_INPUT_WINDOW_POLICY_2026-12-11.md). Do not use the 365-day thresholds below for current implementation or acceptance.

---

# LOTOSI — Product-Specific Training History Window Policy

**Updated:** 2026-12-09 (Asia/Ho_Chi_Minh)  
**Canonical repository:** kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN  
**Working branch:** `work/ui-security-final`  
**Platform:** Android 11 / API 30+  
**Product boundary:** LOTOSI products only; no Vietlott integration.

## 1. Mandatory product-specific date spans

Training history windows are based on the model's actual training stream and draw frequency. The same number of calendar days must not be applied mechanically to products with materially different draw rates.

| Product stream | Minimum history span | Training stream |
|---|---:|---|
| MEGA_6_45 | 365 full calendar days | Product + configured draw slot |
| POWER_6_55 | 365 full calendar days | Product + configured draw slot |
| LOTTO_5_35 | **365 full calendar days; 365 DAY_13 + 365 NIGHT_21 draws** | **One ALL_SESSIONS stream with both slots covered every date** |
| MAX_3D | 365 full calendar days | Product + configured draw slot |
| MAX_3D_PRO | 365 full calendar days | Product + configured draw slot |

For Lotto 5/35, DAY_13 and NIGHT_21 are combined chronologically into one model/training stream (`ALL_SESSIONS`). The same 365-calendar-date window must contain exactly one verified DAY_13 draw and one verified NIGHT_21 draw on every date: 365 records per slot, 730 draw records in total. They remain distinct canonical draw identities for verification and evaluation, but are not separate model, feature-state, weights or checkpoint streams.

Because Lotto 5/35 has two scheduled sessions per day, a complete 365-day period represents 730 expected draw opportunities. The actual number of admitted canonical records must still be inspected; a calendar span alone does not prove that all 730 verified draws are present.

## 2. Eligibility and integrity

The date-span calculation is performed only after the immutable Dataset Snapshot passes `DatasetSnapshotCodec.validate`. Rows counted toward eligibility must retain canonical product/pool/scope, validated result schema, strict cutoff, immutable evidence references and canonical TRUE verification requirements. The independent 2-of-3 source quorum remains unchanged.

LOTTO_5_35 must use exactly one `ALL_SESSIONS` snapshot/model stream. It must not be split into separate DAY_13 and NIGHT_21 model, feature-state, weights or checkpoint streams. Forecast receipts and outcome evaluation still bind to the correct original session.

The same product-specific date-span policy is enforced at:
1. `CreateDatasetSnapshotUseCase`: reject before snapshot persistence when the required span is short.
2. `BuildPersistFeatureDatasetUseCase`: re-check before Feature Artifact creation.
3. `AdmittedNeuralTrainingPipeline`: re-check the exact referenced snapshot before any trainer can be invoked.

## 3. Coverage is not the same as sample completeness

The 365-day Lotto rule establishes both a pooled date span and complete per-date session coverage. Every date in the required window must contain exactly one DAY_13 and one NIGHT_21 record; the snapshot must therefore contain 730 verified session records. Duplicate or missing sessions fail closed.

The canonical history coverage audit must be used to inspect expected sessions, covered sessions and gaps. Missing results must not be fabricated, backfilled from schedule assumptions, or counted as verified draws. Any stronger minimum-record-count or gap-completeness gate must be specified and tested explicitly before the application claims that a particular device dataset contains the expected sample volume.

For other products, the 365-day minimum is also a date-span requirement, not a claim that history is gap-free or complete.

## 4. Cutoff and evidence rules

- Data after the snapshot cutoff is never admitted.
- UNKNOWN, FALSE, unverified, malformed or non-quorum records do not count.
- Historical schedule changes, holidays and cancellations require source evidence; a schedule-derived gap is only a candidate.
- No auto-backfill, canonical-history rewrite, predictor formula/weight change, DRAFT catalog approval, checkpoint resume, training activation, Champion selection or promotion is implied by this policy.

## 5. Acceptance tests

- Non-Lotto products: exactly 365 calendar days pass; 364 days reject.
- Lotto: a 365-calendar-date ALL_SESSIONS history passes only with exactly 365 DAY_13 and 365 NIGHT_21 records; 364 dates reject.
- Lotto DAY_13 and NIGHT_21 remain in one chronological model stream, while each slot must be present exactly once on every date.
- Missing sessions or draw gaps remain visible in history coverage and are not silently inferred as verified draws.
- A short feature snapshot writes no Feature Artifact.
- A short neural snapshot never calls the trainer and writes no Training Receipt.
- Android API 30+ CI, CodeQL and Clean Source Guard pass on the exact PR head and exact post-merge main commit.
