#!/usr/bin/env bash
set -euo pipefail

policy_file="app/src/main/java/com/lotosi/app/data/PrimarySource.kt"
verifier_file="app/src/main/java/com/lotosi/app/domain/DrawVerification.kt"
admission_file="app/src/main/java/com/lotosi/app/domain/TrainingAdmissionPolicy.kt"

# Release-blocking invariant: the approved quorum threshold is permanently 2.
expected='        const val MINIMUM_PRIMARY_QUORUM: Int = 2'
count="$(grep -Fxc "$expected" "$policy_file" || true)"
if [[ "$count" != "1" ]]; then
  echo "::error::LOCKED POLICY VIOLATION: MINIMUM_PRIMARY_QUORUM must remain exactly 2."
  exit 1
fi

grep -Fq 'size >= PrimarySource.MINIMUM_PRIMARY_QUORUM' "$verifier_file" || {
  echo "::error::Verifier bypasses the locked 2-of-3 quorum constant."
  exit 1
}
grep -Fq 'agreeingSources.size < PrimarySource.MINIMUM_PRIMARY_QUORUM' "$admission_file" || {
  echo "::error::Training Admission bypasses the locked 2-of-3 quorum constant."
  exit 1
}

echo "LOCKED QUORUM PASS: exactly 2 of the fixed 3 approved sources."
