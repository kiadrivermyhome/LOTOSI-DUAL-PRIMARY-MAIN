#!/usr/bin/env bash
set -euo pipefail

policy_file="app/src/main/java/com/lotosi/app/data/PrimarySource.kt"
verifier_file="app/src/main/java/com/lotosi/app/domain/DrawVerification.kt"
admission_file="app/src/main/java/com/lotosi/app/domain/TrainingAdmissionPolicy.kt"

# Release-blocking invariant: two matching sources out of exactly four approved providers.
expected='        const val MINIMUM_PRIMARY_QUORUM: Int = 2'
count="$(grep -Fxc "$expected" "$policy_file" || true)"
if [[ "$count" != "1" ]]; then
  echo "::error::POLICY VIOLATION: MINIMUM_PRIMARY_QUORUM must remain exactly 2."
  exit 1
fi

for source in XSKT_COM_VN MINH_CHINH MINH_NGOC_NET_VN VIETVUDANH_GITHUB; do
  grep -Fq "            $source" "$policy_file" || {
    echo "::error::The active 2-of-4 source set is missing $source."
    exit 1
  }
done

active_count="$(sed -n '/val ACTIVE_PRIMARY_SOURCES/,/^        )/p' "$policy_file" | grep -cE '^            [A-Z0-9_]+,?$' || true)"
if [[ "$active_count" != "4" ]]; then
  echo "::error::Exactly four active primary providers are required; found $active_count."
  exit 1
fi

grep -Fq 'size >= PrimarySource.MINIMUM_PRIMARY_QUORUM' "$verifier_file" || {
  echo "::error::Verifier bypasses the locked 2-of-4 quorum constant."
  exit 1
}
grep -Fq 'agreeingSources.size < PrimarySource.MINIMUM_PRIMARY_QUORUM' "$admission_file" || {
  echo "::error::Training Admission bypasses the locked 2-of-4 quorum constant."
  exit 1
}

echo "LOCKED QUORUM PASS: exactly 2 matching sources from the fixed 4-provider set."
