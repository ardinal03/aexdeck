---
name: aexdeck-release-and-packaging
description: >-
  Use this skill when preparing a unified SemVer release (vX.Y.Z), updating
  CHANGELOG.md or Debian packaging, verifying signed/unsigned Android release
  APKs, or running pre-tag release checks for AEXDeck.
---

# Unified SemVer Release & Packaging Runbook

AEXDeck publishes unified SemVer releases (`vX.Y.Z`) via [`.github/workflows/release.yml`](../../../.github/workflows/release.yml), stamping the exact same version into the Go binary (`buildinfo`), Ubuntu 24.04+ `.deb`, and Android `.apk` (`versionCode = major*10000 + minor*100 + patch`), plus `SHA256SUMS.txt`.

## 1. Pre-Release Checklist

1. **Bump default versions to `X.Y.Z`:**
   - `packaging/debian/control` → `Version: X.Y.Z`
   - `extensions/*/manifest.json` (all 6 official extensions) → `"version": "X.Y.Z"`
   - `android/app/build.gradle.kts` → default `aexdeckVersionName = "X.Y.Z"` and `aexdeckVersionCode`
   - `CHANGELOG.md` → add dated `## [X.Y.Z] - YYYY-MM-DD` section
2. **Verify GitHub Release Signing Secrets (for signed APKs):**
   - Confirm `AEXDECK_KEYSTORE_BASE64`, `AEXDECK_KEYSTORE_PASSWORD`, `AEXDECK_KEY_ALIAS`, and `AEXDECK_KEY_PASSWORD` are set in GitHub Actions Secrets (or `aexdeck.signing.*` in gitignored `android/local.properties` for local signed builds; see `CONTRIBUTING.md`).
3. **Run the automated preflight script:**
   ```bash
   ./.agents/skills/aexdeck-release-and-packaging/scripts/preflight-release.sh
   ```
   *(Pass `--skip-android` for a fast Go + `.deb` only check during iteration; run without flags before tagging!)*

## 2. Open Release PR/MR, Merge, Then Tag

`main` is branch-protected — **never push directly to `origin/main`**. Follow the [`aexdeck-git-pr-workflow`](../aexdeck-git-pr-workflow/SKILL.md) skill:

1. Commit release changes on a `release/vX.Y.Z` branch and push it:
   ```bash
   git checkout -b release/vX.Y.Z
   git push -u origin release/vX.Y.Z
   ```
2. Open a Pull Request / Merge Request from `release/vX.Y.Z` → `main` (`gh pr create --base main --head release/vX.Y.Z` or via GitHub Compare URL) and wait for all required CI checks to pass.
3. Merge the PR/MR into `main` on GitHub, then pull the merged `main` locally before tagging:
   ```bash
   git checkout main
   git pull --ff-only origin main
   git tag -a vX.Y.Z -m "Release vX.Y.Z"
   git push origin vX.Y.Z
   git branch -d release/vX.Y.Z
   ```

## 3. Post-Release Verification

- Confirm GitHub Actions `Release` workflow attaches:
  - `aexdeck_<X.Y.Z>_amd64.deb`
  - `aexdeck-ext-{quickfocus,notifications,display,power,battery,web}_<X.Y.Z>_amd64.deb`
  - `aexdeck-extensions_<X.Y.Z>_all.deb`
  - `aexdeck-android-v<X.Y.Z>.apk`
  - `SHA256SUMS.txt`
- Optional local system install test on Ubuntu 24.04+:
  ```bash
  sudo apt install ./dist/aexdeck_<X.Y.Z>_amd64.deb ./dist/aexdeck-ext-*_<X.Y.Z>_amd64.deb ./dist/aexdeck-extensions_<X.Y.Z>_all.deb
  aexdeck --version
  aexdeck doctor
  ```
