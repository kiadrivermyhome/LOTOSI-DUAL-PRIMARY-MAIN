#!/usr/bin/env bash
set -euo pipefail

: "${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is required}"
: "${GITHUB_REF_NAME:?GITHUB_REF_NAME is required}"
: "${GITHUB_SHA:?GITHUB_SHA is required}"
: "${GITHUB_RUN_ID:?GITHUB_RUN_ID is required}"
: "${GITHUB_SERVER_URL:?GITHUB_SERVER_URL is required}"
: "${GH_TOKEN:?GH_TOKEN is required}"

tag="$GITHUB_REF_NAME"
version_code="$(sed -nE 's/^[[:space:]]*versionCode = ([0-9]+).*/\1/p' app/build.gradle.kts | head -n1)"
version_name="$(sed -nE 's/^[[:space:]]*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts | head -n1)"

test -n "$version_code"
test -n "$version_name"
test "$tag" = "v$version_name"

mapfile -t apks < <(find release-artifact -type f -path '*/outputs/apk/release/*.apk' -print)
if [[ ${#apks[@]} -ne 1 ]]; then
  echo "::error::Expected exactly one signed Production Release APK in the CI artifact; found ${#apks[@]}."
  exit 1
fi

source_apk="${apks[0]}"
test -s "$source_apk"

versioned_asset="LOTOSI-${version_name}-production.apk"
work_dir="$RUNNER_TEMP/lotosi-production-release"
install -d -m 700 "$work_dir"
cp "$source_apk" "$work_dir/$versioned_asset"

(
  cd "$work_dir"
  sha256sum "$versioned_asset" > "LOTOSI-${version_name}-SHA256SUMS.txt"
)

cat > "$work_dir/LOTOSI-${version_name}-SOURCE.txt" <<EOF
Repository: $GITHUB_REPOSITORY
Version: $version_name
Version code: $version_code
Tag: $tag
Source commit: $GITHUB_SHA
Minimum Android API: 30
Target Android API: 35
CI run: $GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID
APK asset: $versioned_asset
EOF

cat > "$work_dir/RELEASE_NOTES.md" <<EOF
LOTOSI $version_name — official Production APK.

- Android versionCode: $version_code
- Minimum supported Android: 11 (API 30)
- Built from commit: $GITHUB_SHA
- CI: $GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID

The APK is taken from the same workflow run that verified the Production signing certificate fingerprint, Debug/Release key separation, Release hardening and ZIP alignment.
EOF

if ! gh release view "$tag" >/dev/null 2>&1; then
  gh release create "$tag" \
    --draft \
    --verify-tag \
    --title "LOTOSI $version_name" \
    --notes-file "$work_dir/RELEASE_NOTES.md"
fi

upload_if_missing_or_identical() {
  local source_file="$1"
  local asset_name="$2"
  local existing_names
  local existing_dir

  existing_names="$(gh release view "$tag" --json assets --jq '.assets[].name')"
  if printf '%s\n' "$existing_names" | grep -Fxq "$asset_name"; then
    existing_dir="$work_dir/existing-$asset_name"
    install -d -m 700 "$existing_dir"
    gh release download "$tag" --pattern "$asset_name" --dir "$existing_dir"
    if ! cmp -s "$source_file" "$existing_dir/$asset_name"; then
      echo "::error::Existing Release asset $asset_name differs from this build. Refusing to overwrite an immutable version asset."
      exit 1
    fi
  else
    gh release upload "$tag" "$source_file#$asset_name"
  fi
}

upload_if_missing_or_identical "$work_dir/$versioned_asset" "$versioned_asset"
upload_if_missing_or_identical "$work_dir/LOTOSI-${version_name}-SHA256SUMS.txt" "LOTOSI-${version_name}-SHA256SUMS.txt"
upload_if_missing_or_identical "$work_dir/LOTOSI-${version_name}-SOURCE.txt" "LOTOSI-${version_name}-SOURCE.txt"

gh release edit "$tag" --draft=false
echo "Official LOTOSI Production Release $tag is published with APK, SHA-256 and source manifest."
