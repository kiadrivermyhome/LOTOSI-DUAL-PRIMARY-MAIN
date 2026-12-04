# LOTOSI Provider DOM Structure Audit — 2026-12-04

## Evidence examined

This audit inspects the seven raw HTTP response bodies from artifact `LOTOSI-Approved-Provider-Raw-Capture` (run 47258186563). It records observed DOM structures from one capture per route. It does not establish selector stability across dates or authorize production ingestion.

## Observed DOM contracts (candidate only)

### XSKT — aggregate page

Observed:
- 13 HTML tables in the captured response.
- Standard number-result tables use class `.result`.
- Prize summary tables use class `.trunggiai`.
- Max 3D result uses table class `.max3d`.
- Lotto 5/35 appears as two distinct `.result` tables with draw labels `#01045 (13h)` and `#01046 (21h)`; the number result is split into five main tokens and a special token in the displayed table.
- Mega, Power and Max3D Pro are also present on the same aggregate page.

Parser implication:
- Never parse all `.result` elements without first binding the enclosing product section and its draw identity.
- For Lotto, preserve the explicit session marker (13h/21h) and draw number.
- For 3D, inspect the internal row/cell structure of `.max3d` and preserve prize group boundaries. Do not flatten the entire table into one token list.

### Minh Chính — daily page

Observed:
- 17 HTML tables in the captured response.
- Lotto prize tables use `.table_vietlott.table-lotto`.
- Power prize table uses `.table_vietlott.table-power`.
- The daily page contains separate Lotto 5/35 result blocks for 13:00 and 21:00. The visible result headings include draw IDs `#01045` and `#01046` respectively, with date 03/12/2026.
- Product navigation labels include Mega 6/45, Power 6/55, Max3D Pro and Max 3D.
- Max3D and Max3D Pro prize tables exist in the same document; table class alone is not sufficient to bind the table to the correct product.

Parser implication:
- Bind each result heading and its adjacent result/prize tables as one scoped draw block.
- Do not select all `.table_vietlott` tables globally: the class is shared by different products and prize summaries.
- Need an additional capture of a dated historical route and inspection of the full DOM ancestry before locking selectors.

### Xổ Số Minh Ngọc — product pages

Observed across five dedicated routes:
- Main draw content is an `article` with classes `.vk.vk-niemyet.vk-tt` plus a product-specific class:
  - Mega: `.vkt-mega`
  - Power: `.vkt-power`
  - Lotto: `.vkt-lotto`
  - Max 3D: `.vkt-max3d`
  - Max 3D Pro: `.vkt-max3dpro`
- Draw metadata, draw ID and result content are contained within the product article.
- Number result block uses `.vk-so` on Mega, Power and Lotto pages.
- Prize summary table uses `.vk-giai`.
- Max 3D result groups are represented in a `.vk-bo` table; visible group labels include Đặc biệt, Nhất, Nhì and Ba.
- Max 3D Pro uses the same article product scoping and group-oriented result presentation; exact internal group cell mapping still requires structured row/cell inspection.
- Lotto 5/35 page capture shows session 21:00, draw #01046 and six result tokens. This single route capture does not prove the separate 13:00 route or query mechanism.

Parser implication:
- Candidate product-scoped root is the exact `.vk.vk-niemyet.vk-tt.vkt-<product>` article.
- Select descendants only after validating the article's product label, date/time and draw ID.
- `.vk-so` can be considered only for number-draw products; do not apply it to 3D.
- `.vk-bo` must be mapped by explicit prize-group labels and exact token cells; do not infer prize groups from token counts alone.

## Product schema observations

- Mega: Minh Ngọc `.vk-so` shows six tokens in the captured result.
- Power: Minh Ngọc `.vk-so` shows seven tokens; page text explicitly says the final token is the special number.
- Lotto: Minh Ngọc `.vk-so` shows six tokens; page text explicitly says the final token is special. Capture is 21:00 only.
- Max 3D: Minh Ngọc `.vk-bo` shows group labels and 3-character values, including leading-zero-capable string format (for example, `082`).
- Max 3D Pro: Minh Ngọc article shows separate groups and multiple 3-character values per group. Keep every value as a three-character string.

## Parser and test design requirements

1. Parse only within a product-specific root or a verified product section.
2. Extract draw ID, date, timestamp/session before reading number tokens.
3. Reject absent or ambiguous identity, unexpected token count, duplicate/invalid ranges, malformed three-character tokens, and missing required prize groups.
4. Preserve Lotto 13:00 and 21:00 as distinct identities.
5. Preserve 3D prize group labels and ordering; preserve leading zeroes.
6. Do not infer result identity from navigation menus, adjacent tables, page title alone, or the first numeric tokens in the document.
7. Contract tests must include unrelated navigation numbers, multiple draw blocks on one page, missing labels, malformed tokens, duplicate draw IDs, both Lotto slots, and 3D leading-zero values.
8. All fixtures must remain explicitly marked as sanitized captures with original raw SHA-256, source URL, retrieved-at timestamp and parser version. Do not claim synthetic fixtures are captured source evidence.

## Remaining blockers

- Only one snapshot per route was inspected.
- The XSKT and Minh Chính selectors still need full ancestor/neighbor relationship validation for every product.
- Minh Ngọc Lotto 13:00 selection behavior is not established by the captured 21:00 page.
- Historical pagination and dated page route semantics are not established.
- No production parser or adapter is implemented by this audit.
- No network permission, runtime ingestion, canonical history write, or AI training admission is enabled.

Next gate: implement DOM extraction prototypes against the captured bodies in an isolated audit/test harness, compare each product's extracted identity and schema against explicit expected fixtures, and reject any selector that cannot unambiguously bind product plus draw. Only after review should sanitized fixtures and production adapters be considered.
