# LOTOSI — Mandatory 365-Day Training History Window

**Effective date:** 2026-12-07 (Asia/Ho_Chi_Minh)
**Canonical repository:** kiadrivermyhome/LOTOSI-DUAL-PRIMARY-MAIN
**Canonical branch:** main after PR acceptance
**Platform:** Android 11 / API 30+
**Product boundary:** LOTOSI products only; no Vietlott integration.

## Mandatory rule

A dataset may be persisted as a training Feature Artifact, and a neural training run may be invoked, only when its immutable Dataset Snapshot contains verified canonical result history spanning at least **365 full calendar days** back from the snapshot cutoff date in Asia/Ho_Chi_Minh.

The threshold is evaluated per product training stream and per required draw slot. For products with one draw slot, that slot must span the full period. LOTTO_5_35 uses one ALL_SESSIONS snapshot, but DAY_13 and NIGHT_21 must each independently span at least 365 days; one session cannot compensate for missing history in the other.
- MEGA_6_45
- POWER_6_55
- LOTTO_5_35 (one ALL_SESSIONS training stream; DAY_13 and NIGHT_21 remain distinct draw identities)
- MAX_3D
- MAX_3D_PRO

The oldest included draw date must be on or before cutoffDate minus 365 days. A 364-day span is rejected. Exactly 365 days passes the date-span gate.

## Required integrity

The 365-day calculation is performed only after the snapshot passes DatasetSnapshotCodec.validate. Rows counted toward the window must therefore retain canonical product/pool/scope, validated result schema, strict cutoff, immutable evidence references and canonical TRUE verification requirements. The existing independent 2-of-3 source quorum remains unchanged.

The same policy is enforced at all three boundaries:
1. CreateDatasetSnapshotUseCase: reject before DatasetSnapshotStore.save, so a short training snapshot is never persisted.
2. BuildPersistFeatureDatasetUseCase: re-check before Feature Artifact creation, including snapshots written through a lower-level path.
3. AdmittedNeuralTrainingPipeline: re-check the exact referenced snapshot before invoking any trainer, including when a previously persisted Feature Artifact is supplied.

The Archive history-coverage audit reports each product/slot's observed history span and whether it reaches the 365-day minimum.

## Interpretation and limitations

- This is a minimum date-span requirement, not a claim that history is gap-free or complete.
- A schedule-derived gap remains only a candidate. Historical schedule changes, holidays and cancellations must be verified against independent source evidence before backfill.
- Data after the snapshot cutoff is never admitted. Existing cutoff and future-data-leakage checks remain unchanged.
- UNKNOWN, FALSE, unverified, malformed or non-quorum records do not count toward the 365-day requirement.
- Do not auto-backfill, rewrite canonical history, alter predictor formulas/weights, approve DRAFT feature catalogs, resume checkpoints, activate neural training, select Champion or promote a model as part of this rule.

## Acceptance tests

- Exactly 365 days: eligible.
- 364 days: rejected.
- Missing history: rejected.
- A short feature snapshot writes no Feature Artifact.
- A short neural snapshot never calls the trainer and writes no Training Receipt.
- Archive audit displays each product/slot's span against the 365-day threshold.
- Android API 30+ CI, CodeQL and Clean Source Guard pass on the exact PR head and exact post-merge main commit.
