#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../../.." && pwd)"
cd "$ROOT"

echo "==> Checking shared aexdeck-1 golden fixture"
test -f testdata/protocol_golden/fixtures.json

echo "==> Running Go transport & golden contract tests (race detector)"
go test -race -v ./internal/transport -run "TestProtocolGoldenContract|TestFrameConn"

echo "==> Running Android protocol & golden contract tests"
(
  cd android
  ./gradlew testDebugUnitTest \
    --tests "com.aexdeck.client.data.protocol.ProtocolContractTest" \
    --tests "com.aexdeck.client.data.protocol.AexDeckProtocolTest" \
    --no-daemon
)

echo "OK: Go <-> Android aexdeck-1 protocol contract verified."
