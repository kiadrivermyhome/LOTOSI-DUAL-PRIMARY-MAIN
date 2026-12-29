# LOTOSI Official Draw ID Contract — 2026-12-27

## 1. Official identity

The Draw ID is the official lottery issue number (Vietnamese: mã kỳ) published by the provider.

The official key is product-scoped:

`officialDrawKey = productId + "#" + canonicalDrawCode`

Examples:
- `MEGA_6_45#01604`
- `POWER_6_55#01437`
- `LOTTO_5_35#01041`

The `#` prefix is a display/label convention only. Persisted Draw ID values contain ASCII digits only.

## 2. Canonical code format

- Accept a positive natural-number code from the provider.
- Canonicalize its numeric value to at least five digits, preserving the official numeric identity: `1437` becomes `01437`.
- The display label is `#01437`.
- Never derive a Draw ID from the draw date, weekday, time, session name, result numbers, source URL, or local database row ID.
- Never invent a missing Draw ID or renumber a draw.
- Keep the original provider response and its SHA-256 evidence unchanged. Canonicalization applies to the parsed identity field, not the raw evidence.

## 3. Dates and sessions are metadata

Date, draw time and session are not components of the official Draw ID and must not split one natural Draw ID into multiple IDs.

They remain mandatory metadata for Canonical admission:
- Validate the date against the specific product's actual draw schedule.
- Validate the slot/session independently where a product has multiple draws per day.
- Reconcile conflicting date/session metadata across approved providers separately from result and Draw ID reconciliation.
- Date/session metadata must independently agree across at least two approved sources before Canonical admission; result quorum does not substitute for metadata quorum.
- A source that publishes no session (for example, a date/ID-only JSONL source) may vote on the Draw ID and result, but must not vote on a session it does not publish. For Lotto 5/35, VietVuDanh is result-only for metadata quorum.
- For Lotto 5/35, DAY_13 and NIGHT_21 are separate draws because they have different official mã kỳ values; the session is metadata attached to each mã kỳ.

If the Draw ID/result reaches quorum but date/session metadata does not, retain the ID and evidence in RAW/audit, mark metadata pending, and do not create a Canonical TRUE row until metadata is independently resolved.

## 4. Sequence and eligibility

- Sequence continuity is checked by numeric official Draw ID within each product, not by calendar-day gaps.
- The RAW reservoir target is exactly the latest 200 distinct natural Draw IDs per product stream, consecutive backward from the newest observed ID. If fewer than 200 are available or the latest sequence has a gap, report RAW as PARTIAL; never report bootstrap complete.
- Replay all already-persisted discovery captures before requesting provider pages again. Do not re-fetch a stored capture merely to repeat parsing.
- Training input is exactly the latest 161 consecutive Canonical TRUE Draw IDs with valid product-specific result payloads, after independent result and date/session quorum, provenance, schema and integrity checks pass.
- Lotto 5/35 uses one ALL_SESSIONS training stream; DAY_13 and NIGHT_21 retain their own row metadata and distinct official Draw IDs.
- Multiple providers' padding differences (e.g. `1437` and `01437`) represent the same official mã kỳ, not two draws.
- Duplicate observations for the same product-scoped official Draw ID must not be counted as additional draws.

## 5. Safety and audit

- Never mutate immutable raw evidence to make IDs match.
- Never let a conflicting date/session create a second official Draw ID.
- Never let a source with internally conflicting result payloads vote in the 2-of-4 quorum.
- Log both the canonical code (e.g. `01437`) and operator-facing label (e.g. `#01437`) in diagnostics where useful.
- No forecast algorithm, model weights, training parameters or historical results are changed by this identity contract.
