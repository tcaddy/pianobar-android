#!/usr/bin/env bash
# Fails if the build drifts outside AI Studio's publish container.
# Why these values, and how to move them: TRUST_AUDIT.md, "Toolchain pins".
#
# Usage: scripts/verify-ai-studio-pins.sh
set -euo pipefail

EXPECTED_GRADLE="9.3.1"
EXPECTED_COMPILE_SDK="36.1"
EXPECTED_TARGET_SDK="36"

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WRAPPER="$ROOT_DIR/gradle/wrapper/gradle-wrapper.properties"
APP_GRADLE="$ROOT_DIR/app/build.gradle.kts"

fail=0
fail_msg() {
  echo "FAIL: $*" >&2
  fail=1
}
pass_msg() {
  echo "PASS: $*"
}

echo "== AI Studio pin guard =="
echo

# ---- Gradle wrapper distribution ----
gradle_version=""
if [[ -f "$WRAPPER" ]]; then
  dist_url=$(sed -n 's/^distributionUrl=//p' "$WRAPPER" | head -n 1)
  gradle_version=$(printf '%s\n' "${dist_url##*/}" | sed -n 's/^gradle-\([0-9][0-9.]*\)-.*\.zip$/\1/p')
fi

if [[ -z "$gradle_version" ]]; then
  fail_msg "could not read a Gradle version from gradle/wrapper/gradle-wrapper.properties"
elif [[ "$gradle_version" == "$EXPECTED_GRADLE" ]]; then
  pass_msg "Gradle wrapper is $gradle_version (matches publish container)"
else
  fail_msg "Gradle wrapper is $gradle_version but Publish runs $EXPECTED_GRADLE; \
a build that passes CI on $gradle_version is not verified against Publish"
fi

# ---- compileSdk / targetSdk ----
compile_sdk=""
target_sdk=""
if [[ -f "$APP_GRADLE" ]]; then
  compile_line=$(grep -m1 'compileSdk' "$APP_GRADLE" || true)
  sdk_major=$(printf '%s\n' "$compile_line" | sed -n 's/.*release(\([0-9][0-9]*\)).*/\1/p')
  sdk_minor=$(printf '%s\n' "$compile_line" | sed -n 's/.*minorApiLevel = \([0-9][0-9]*\).*/\1/p')
  if [[ -n "$sdk_major" && -n "$sdk_minor" ]]; then
    compile_sdk="$sdk_major.$sdk_minor"
  elif [[ -n "$sdk_major" ]]; then
    compile_sdk="$sdk_major"
  fi
  target_sdk=$(grep -m1 'targetSdk' "$APP_GRADLE" | sed -n 's/.*targetSdk = \([0-9][0-9]*\).*/\1/p')
fi

if [[ -z "$compile_sdk" ]]; then
  fail_msg "could not read compileSdk from app/build.gradle.kts"
elif [[ "$compile_sdk" == "$EXPECTED_COMPILE_SDK" ]]; then
  pass_msg "compileSdk is $compile_sdk (available in publish container)"
else
  fail_msg "compileSdk is $compile_sdk but the publish container only ships $EXPECTED_COMPILE_SDK"
fi

if [[ -z "$target_sdk" ]]; then
  fail_msg "could not read targetSdk from app/build.gradle.kts"
elif [[ "$target_sdk" == "$EXPECTED_TARGET_SDK" ]]; then
  pass_msg "targetSdk is $target_sdk"
else
  fail_msg "targetSdk is $target_sdk; expected $EXPECTED_TARGET_SDK to stay inside the container platform"
fi

echo
if [[ "$fail" -ne 0 ]]; then
  echo "PIN GUARD FAILED: only move these values together with the AI Studio" >&2
  echo "container, and update renovate.json plus the CI SDK packages in the same change." >&2
  exit 1
fi
echo "PIN GUARD PASSED"
