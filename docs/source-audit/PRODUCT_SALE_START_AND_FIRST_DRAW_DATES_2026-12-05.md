# LOTOSI product sale-start and first-draw date baseline

**Recorded:** 2026-12-05  
**Evidence basis:** two reference screenshots supplied by the project owner in this conversation.  
**Scope:** historical product metadata only; not a result-history dataset and not independent source verification.

| LOTOSI catalog product | Sale start / release | First draw date | Weekday of first draw |
|---|---:|---:|---|
| Mega 6/45 | 18/07/2016 | 20/07/2016 | Wednesday |
| Power 6/55 | 01/08/2017 | 01/08/2017 | Tuesday |
| Max 3D | 20/04/2019 | 22/04/2019 | Monday |
| Max 3D Pro | 13/09/2021 | 14/09/2021 | Tuesday |
| Lotto 5/35 | 29/06/2025 | 29/06/2025 | Sunday |

## Interpretation limits

- The supplied reference presents “Max 3D (và Max 3D+)” as one row. LOTOSI continues to keep Max 3D as one catalog product; this reference does not authorize adding a sixth product named Max 3D+.
- The Lotto 5/35 row establishes a first-draw date only. The visible screenshot does not establish which session(s) were drawn on that date; no 13:00/21:00 session is inferred from this image.
- These dates are not exact broadcast times, draw IDs, or result values.
- They do not authorize synthesizing missing historical results or admitting unverified records into canonical history or AI Training.
- Existing weekly schedules and the two independent Lotto 5/35 slots remain unchanged.

The date metadata is stored in `LotteryProduct.saleStartDate` and `LotteryProduct.firstDrawDate`. Unit tests assert all five values, enforce `saleStartDate <= firstDrawDate`, and require each first-draw weekday to belong to the product's configured schedule.
