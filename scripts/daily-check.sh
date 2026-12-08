#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

QUICK=false
for arg in "$@"; do
  case "$arg" in
    --quick)
      QUICK=true
      ;;
    -h|--help)
      echo "Usage: $0 [--quick]"
      echo "  --quick   Skip Android assembleRelease (R8) for faster daily checks"
      exit 0
      ;;
    *)
      echo "Unknown option: $arg" >&2
      echo "Usage: $0 [--quick]" >&2
      exit 1
      ;;
  esac
done

step() {
  printf '\n==> %s\n' "$1"
}

step "1/6 Go lint & vet"
./scripts/golangci-lint.sh
go vet ./...

step "2/6 Security invariants & ShellCheck"
./.agents/skills/ucp-security-review/scripts/audit-invariants.sh
if command -v shellcheck >/dev/null 2>&1; then
  shellcheck scripts/*.sh .agents/skills/ucp-security-review/scripts/audit-invariants.sh
else
  echo "[SKIP] shellcheck not installed (install with: sudo apt-get install -y shellcheck)"
fi

step "3/6 Go vulnerability check"
if command -v govulncheck >/dev/null 2>&1; then
  govulncheck ./...
else
  echo "[SKIP] govulncheck not in PATH (install with: go install golang.org/x/vuln/cmd/govulncheck@v1.10.0)"
fi

step "4/6 Go tests (race detector + coverage)"
go test -race -cover ./...

step "5/6 Android checks (Detekt, unit tests, Lint, R8)"
./scripts/detekt.sh
(
  cd android
  ./gradlew testDebugUnitTest lintDebug --no-daemon
  if [ "$QUICK" = "false" ]; then
    ./gradlew assembleRelease --no-daemon
  else
    echo "[SKIP] assembleRelease skipped (--quick)"
  fi
)

step "6/6 Host binary rebuild & doctor"
./scripts/build.sh
./build/ubuntu-control-panel doctor

printf '\nOK: Daily maintenance checks completed.\n'
