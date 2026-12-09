# LOTOSI — Canonical Repository

LOTOSI canonical workspace. The only accepted application source tree is the repository's `main` branch.

## Mandatory policy

Read [SOURCE_POLICY.md](SOURCE_POLICY.md) before changing code.

- One canonical source tree and one accepted Master Baseline.
- Three primary data sources: XSKT.com.vn, Minh Chính, Xổ Số Minh Ngọc (`xosominhngoc.net.vn`).
- At least two of the three matching independent primary sources for the same draw establish verification `TRUE` only. AI Training Admission is a separate gate that must independently validate schema, exact raw evidence/provenance, SHA-256 and chronology; `TRUE` alone does not authorize training.
- Other sources are backup/reference only.
- No excluded legacy source or provenance in operational code, tests, data, CI or training paths.

## Repository state

The ZIP retained in the repository is a reference/confirmation attachment only. It is not canonical source and must not feed CI or application builds.

Current repository status must be read from the actual `main` tree and latest Actions runs. Do not claim Android build/test PASS until a real Gradle Android project is committed to `main` and CI passes.


Third primary source replacement: XoSo.xyz has been replaced by Xổ Số Minh Ngọc at `xosominhngoc.net.vn`. The archived XoSo identity is not active for quorum. The five Minh Ngoc product pages are documented in SOURCE_POLICY.md; production adapter readiness remains unverified pending live payload/parser tests.
