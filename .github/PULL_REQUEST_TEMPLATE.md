## Summary

<!-- Briefly explain what changed and why. -->

## Changes
-

## Verification
- [ ] `go vet ./...` and `go test -race ./...` pass
- [ ] `./scripts/package.sh` builds a valid `.deb` (if host/packaging touched)
- [ ] `./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon` passes (if Android touched)
- [ ] Updated `testdata/protocol_golden/fixtures.json` & `docs/android-server-protocol.md` (if protocol changed)
