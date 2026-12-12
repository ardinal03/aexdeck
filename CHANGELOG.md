# Changelog

All notable changes to **AEXDeck** will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [2.0.1] - 2026-12-12

### Added
- **Android FOSS Store Readiness (F-Droid / IzzyOnDroid / Obtainium):**
  - Added complete `fastlane/metadata/android/en-US/` store metadata, release changelogs, `512×512` icon, `1024×500` feature graphic, and portrait/landscape PNG screenshots.
  - Added 1-click **Obtainium** auto-update tracking links in `README.md` and the showcase site.
- **Showcase Website Redesign & SEO:**
  - Redesigned interactive landing page (`site/`) with optimized WebP screenshots, `robots.txt`, `sitemap.xml`, and Google Search Console verification support.
  - Added a "Why AEXDeck?" comparison table and Compatibility & Roadmap section to `README.md`.

### Security
- **Android Reproducible FOSS Compliance:** Disabled Google's encrypted `DependencyInfoBlock` (`dependenciesInfo { includeInApk = false; includeInBundle = false }`) in `android/app/build.gradle.kts`.
- **Go Toolchain & Dependency Hardening:** Required Go `>=1.26.12` in CI/release workflows and bumped `golang.org/x/net` to `v0.65.0`.

## [2.0.0] - 2026-12-10

### Breaking Changes (Clean Break Rebrand)
- **Full Technical Rebrand to AEXDeck:**
  - Host daemon binary, Debian package, Go module, `systemd --user` service, udev rules, and XDG directories are now `aexdeck` (`aexdeck-dev` in dev mode) with `AEXDECK_*` environment variables.
  - Android client package & `applicationId` changed to `com.aexdeck.client`, Room database reset cleanly to `aexdeck_client.db` (`version = 1`), and Keystore/DataStore namespaces migrated to `aexdeck_*`.
  - Wire protocol updated to `aexdeck-1`, mDNS service type to `_aexdeck._tcp`, and UDP discovery service to `"aexdeck"` (ports unchanged: Prod `8443`/`8444`, Dev `18443`/`18444`).
  - **Clean Installation Guide:** Purge any previous host package, install `aexdeck_2.0.0_amd64.deb`, install the new `AEXDeck` Android APK, and pair once.

### Added
- **Redesigned Minimalist 2×2 Tiles Icon:** Clean dark-navy 2×2 rounded keycap silhouette with electric blue/cyan accent across Linux desktop SVG/PNGs, Android adaptive/monochrome/status-bar icons, and website favicon.
- **Full-Stack Surgical Hardening (80 Findings Across 10 Scopes):**
  - Hardened Audio Studio & Master Volume, MPRIS2 Media Player, Multi-Monitor Display & Night Light, Notification Mirroring, System Power/Profile/Fan/Thermal & Lock Screen, System Resources, Batteries & Peripherals, App Launcher & Macro Deck Pinning, Web Links & Chrome Profiles, and Pairing/Session/Connection Lifecycle across both Go host and Android client.
