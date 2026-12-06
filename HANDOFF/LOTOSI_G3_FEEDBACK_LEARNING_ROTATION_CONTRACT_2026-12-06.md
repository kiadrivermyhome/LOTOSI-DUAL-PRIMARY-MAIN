# LOTOSI — G3 Forecast Feedback, Explanation and Rotation Contract

Date: 2026-12-06 (Asia/Ho_Chi_Minh)
Status: SECONDARY / OPTIONAL G3 SHADOW EXPERIMENT SPECIFICATION; not the primary feedback-learning strategy and not production authorization.

Priority: `LOTOSI_FORECAST_FEEDBACK_LEARNING_AND_CHAMPION_SELECTION_2026-12-05.md` is the primary system-level design. This document records a possible G3 positional-feedback/rotation comparison path only. Do not implement the historical 0.85/0.15 equation or old Top-15/two-code selector as the default learner.

## 1. Required learning loop
For each product-specific forecast cycle:
1. Freeze the exact pre-draw input snapshot and forecast receipt before the target draw.
2. Wait for the target draw to become canonical `TRUE` using the active 2-of-3 independent source quorum.
3. Match product, pool, slot, local draw date, target draw ID and scheduled draw instant exactly.
4. Evaluate the frozen prediction against the correct result scope.
5. Append an immutable feedback receipt linked to the frozen forecast hash, input snapshot/fingerprint and verified actual evidence references.
6. During a later chronological replay, consume only feedback whose target draw time is strictly before the model's current target time.
7. Run the updated model in SHADOW and compare it with the unchanged source-matched model and the existing random-control baseline.
8. Do not promote or replace any production predictor automatically.

## 2. Two different 3D scopes must never be cross-fed

### A. V3.2 — all-prize pooled forecast
- Prediction domain: all valid three-character tokens across SPECIAL/FIRST/SECOND/THIRD, deduplicated within the draw exactly as the source V3.2 learner does.
- Evaluation actual set: the same all-prize pooled, distinct set for that exact product and target draw.
- Position actual-digit sets: derive from those same pooled actual tokens.
- The historical position-feedback learner uses only the `ADAPTIVE` method's position feedback once per target, not four duplicate method events.

### B. Prospective SPECIAL — special-prize forecast
- Prediction domain: only the canonical `SPECIAL` prize group.
- Evaluation actual set: only the exact target draw's `SPECIAL` group; never compare a SPECIAL-only Top-10 to all 20 prize tokens.
- Position actual-digit sets: derive only from the SPECIAL codes.
- Its feedback/model track must be keyed separately from V3.2 pooled learning.

Max 3D and Max 3D Pro are also separate tracks with distinct product ID, pool ID, snapshot, feedback ledger and model state.

## 3. Explain why a code was predicted correctly or incorrectly
Every frozen forecast must preserve:
- all four method IDs and the exact Top-10 code order;
- scores and tie-break inputs for every selected code;
- source snapshot ID, history fingerprint, cutoff, product, pool, slot and target identity;
- adaptive weights used at forecast time.

After a verified result arrives, the evaluator must explain the union of predicted and actual codes by recomputing from the exact frozen pre-draw snapshot:
- overall occurrence count/rate;
- trailing-100 occurrence count/rate;
- 60/40 blend score;
- adaptive score and each weighted component contribution;
- full 000–999 pre-draw rank (so a missed actual code can be explained even if it was outside Top-10).

The explanation must not use the target or later history to recompute the original pre-draw score. Actual results may identify which codes to inspect, but may not affect the recorded pre-draw score/rank.

Classifications:
- True positive: frozen predicted code also exists in the correct actual set.
- False positive: frozen predicted code is absent from the correct actual set.
- False negative / missed actual: actual code was outside frozen Top-10; record its exact pre-draw rank and component scores.
- Position hit: a distinct predicted digit at one position also appears at that same position in the actual code set. Do not award cross-position matches.

“Why” is a score-attribution explanation, not proof of causality. A feature is only considered a repeatable contributor after it shows stable value across multiple chronological out-of-sample targets.

## 4. Historical position-feedback formula — research comparator only
From the historical `LoteThreeDigitOnlineLearningEngine.kt`. This formula is retained only to reproduce a legacy comparator; it is not approved as LOTOSI's primary learning update:
- Three independent positions: hundreds, tens, units.
- History rate: `0.60 * overall digit rate + 0.40 * recent-100 digit rate`.
- Smoothed feedback rate: `(correctDigitCount + 1.0) / (feedbackTrials + 10.0)`.
- Combined position score: `0.85 * historyRate + 0.15 * feedbackRate`.
- One `ADAPTIVE` feedback event per target; count a trial when predictedDigits and actualDigits are both present, even when correctDigits is empty.
- In chronological replay, consume only events with `feedbackTargetTime < currentTargetTime`. A current-target event is not available to its own forecast.
- The legacy V3.2 position history is all-prize pooled, so do not reuse these same counters for the SPECIAL-only track without an explicit separately validated adaptation.

## 5. Historical rotation behavior — optional challenger, not default policy
The historical position-based selector used digit rankings independently for hundreds/tens/units, a six-month history window, confirmed feedback, excluded a Top-15 list, then selected two codes. This is a source behavior description only. It is not accepted as the LOTOSI rotation policy and is not evidence that the old forecasts performed well. Keep it as an optional SHADOW challenger only; the primary rotation design must be selected from multi-draw OOS evidence and fixed-budget candidate comparisons.

LOTOSI must restore this behavior only within a product-specific typed track:
- filter the six-month history by exact product ID and slot;
- read only feedback receipts for the same product, pool and forecast scope;
- deduplicate feedback keys and target draw identities;
- rank digits independently by position using the source-defined frequency/feedback ordering;
- generate two distinct zero-padded String codes; exclude only the source-defined same-track Top-15 list;
- if fewer than two remain, report insufficient eligible combinations; do not silently relax exclusions or randomize.
- Keep the baseline Top-10 forecast separate from the two rotation candidates. Report each one's hits independently.

No feedback receipt from Max 3D Pro may enter Max 3D, or vice versa. SPECIAL-only feedback may not enter V3.2 all-prize pooled learning, and vice versa.

## 6. Training and promotion gates
- No pending, conflict, unverified, mismatched or future actual result can create a usable feedback event.
- Receipt storage is append-only, content-hashed, idempotent and read-back verified.
- Duplicate feedback for the same product/scope/slot/target is rejected; it cannot increase a learning count twice.
- Every replay reports consumed feedback keys and target timestamps.
- Walk-forward evaluation compares baseline vs feedback-enabled SHADOW on identical target draws and strict-prior data.
- A single hit or one short window cannot change weights or promote a model.
- AI Training, checkpoint resume and Promotion remain disabled until separate owner acceptance.

## 7. Required test matrix before acceptance
1. True-positive / false-positive / missed-actual explanations match exact frozen pre-draw ranks and factor contributions.
2. SPECIAL-only actual comparison excludes FIRST/SECOND/THIRD codes.
3. V3.2 pooled comparison includes all four prize groups and deduplicates per draw.
4. Hundreds/tens/units intersections are position-specific and preserve leading zeroes.
5. TRUE two-source evidence only; PENDING/CONFLICT/unknown source rejects.
6. Product, pool, slot, date, target ID and target instant mismatch rejects.
7. Feedback target cannot train itself; later target can consume it.
8. Duplicate receipt, duplicate target, tampered receipt, changed snapshot and cross-product feedback all reject.
9. Persistent forecast and feedback journal append/read-back/round-trip are idempotent and tamper-detecting.
10. Rotation emits two unique product-specific String codes outside the correct same-track Top-15 or fails closed.
11. Baseline and feedback learner are replayed on identical OOS targets; method-level hit rate, exact code hits, position top-1/top-3 and random-control deltas are reported.

## 8. Explicit exclusions
- No change to existing V3.2 or SPECIAL predictor scoring weights/formulas.
- No use of feedback generated from unverified results or future targets.
- No merging the four-method SPECIAL model with the all-prize V3.2 model.
- No invented four-prize payload, 20-code candidate ticket or cross-product digit ledger.
- No production caller, automatic AI training, neural checkpoint persistence/resume or Promotion in this integration phase.


## 9. Priority and deduplication ruling — 2026-12-06

- This G3 document supplements, and does not replace, the system-level feedback / error-analysis / Champion–Challenger plan dated 2026-12-05.
- Do not build a second independent learning pipeline for the old positional formula. The primary pipeline produces one verified evaluation/diagnostic event per frozen forecast target; learning consumers should derive their input from that canonical event.
- A specialized G3 Top-10 forecast/evaluation schema is justified only because it has different semantics from the generic 3D prize-payload ticket schema. It must not duplicate the same evaluation outcome in a second feedback journal.
- V3.2 all-prize pooled and prospective SPECIAL-only are different forecast scopes and therefore require separate evaluation semantics; Max 3D and Max 3D Pro remain separate product tracks.
- This specification does not authorize direct port of old formulas, automatic per-draw weight changes, production training, checkpoint resume or Promotion.
