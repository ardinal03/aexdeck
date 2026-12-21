#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../../.." && pwd)"
cd "$ROOT"

FAIL=0
fail() {
  echo "[FAIL] $1" >&2
  FAIL=1
}
pass() {
  echo "[OK  ] $1"
}

# 1. No shell invocation or raw process exec in Go production code
if grep -rlPzo 'exec\.Command(Context)?\s*\([^)]*"(/(usr/)?bin/)?(sh|bash|dash|zsh|env)"' cmd/ internal/ extensions/ --include='*.go' --exclude='*_test.go' >/dev/null 2>&1; then
  fail "Shell invocation (sh/bash/dash/zsh/env) found in Go production code!"
elif grep -rnE '\b(syscall\.Exec|os\.StartProcess)\b' cmd/ internal/ extensions/ --include='*.go' --exclude='*_test.go' >/dev/null 2>&1; then
  fail "Raw process execution (syscall.Exec / os.StartProcess) found in Go production code!"
else
  pass "Zero shell or raw process-exec invocations in Go production code"
fi

# 2. AndroidManifest.xml backup, extraction & cleartext hardening
MANIFEST="android/app/src/main/AndroidManifest.xml"
if grep -q 'android:allowBackup="false"' "$MANIFEST"; then
  pass "AndroidManifest.xml enforces allowBackup=\"false\""
else
  fail "AndroidManifest.xml missing android:allowBackup=\"false\""
fi

if grep -q 'android:dataExtractionRules=' "$MANIFEST"; then
  pass "AndroidManifest.xml declares android:dataExtractionRules"
else
  fail "AndroidManifest.xml missing android:dataExtractionRules"
fi

if grep -q 'android:usesCleartextTraffic="false"' "$MANIFEST"; then
  pass "AndroidManifest.xml enforces usesCleartextTraffic=\"false\""
else
  fail "AndroidManifest.xml missing android:usesCleartextTraffic=\"false\""
fi

# 3. Android Room non-destructive forward migrations & schema export
if grep -rnE 'fallbackToDestructiveMigration\(' android/app/src/main/java/ >/dev/null 2>&1; then
  fail "Android client uses destructive fallbackToDestructiveMigration(...) for forward migrations"
else
  pass "Android client avoids destructive forward Room migrations"
fi

if grep -q 'exportSchema = true' android/app/src/main/java/com/aexdeck/client/data/local/AexDeckDatabase.kt; then
  pass "AexDeckDatabase.kt enforces exportSchema = true"
else
  fail "AexDeckDatabase.kt does not have exportSchema = true"
fi

# 4. No deprecated security-crypto alpha or unused Retrofit
if grep -qE 'security-crypto|retrofit' android/gradle/libs.versions.toml android/app/build.gradle.kts; then
  fail "Deprecated security-crypto or unused Retrofit found in Gradle config"
else
  pass "No deprecated security-crypto or unused Retrofit in Gradle config"
fi

# 5. .gitignore keeps /aexdeck anchored so cmd/aexdeck/ is never hidden
if grep -qx 'aexdeck' .gitignore; then
  fail ".gitignore contains unanchored 'aexdeck' (would hide cmd/aexdeck/)"
else
  pass ".gitignore anchors /aexdeck cleanly"
fi

# 6. No committed private keys, certificates, signing keystores, or .env files
TRACKED_SECRETS="$(git ls-files '*.pem' '*.key' '*.jks' '*.keystore' '*.p12' '*.pfx' '*.crt' '.env' '.env.*' 'known_devices.json' 'local.properties' 'android/local.properties' 'keystore.properties' ':(exclude).env.example')"
if [ -n "$TRACKED_SECRETS" ]; then
  fail "Sensitive files tracked in Git: $TRACKED_SECRETS"
else
  pass "No private keys, certificates, keystores, .env, or local.properties tracked in Git"
fi

# 7. Go security-focused unit tests (must actually execute, never [no tests to run])
echo "==> Running Go hardening & security tests"
TEST_OUT=""
if TEST_OUT="$(go test -v -count=1 -race ./internal/identity/... ./internal/connmanager/... ./internal/service/... ./internal/extmanager/... ./internal/extsdk/... ./internal/singleinstance/... \
  -run "Hardening|Permission|Deadline|Renew|Validate|Allowlist|Security|Tamper|FailClosed|Symlink|PeerUID" 2>&1)"; then
  if printf '%s\n' "$TEST_OUT" | grep -q -- '--- PASS:'; then
    pass "Go hardening & security tests executed and passed"
  else
    fail "Go hardening tests matched zero test cases ([no tests to run])"
  fi
else
  printf '%s\n' "$TEST_OUT" >&2
  fail "Go hardening tests failed"
fi

if [ "$FAIL" -ne 0 ]; then
  echo "Security invariant audit FAILED." >&2
  exit 1
fi
echo "OK: All AEXDeck security invariants verified."
