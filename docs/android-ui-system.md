# Android Client Architecture & UI Design System (`v1.0.0`)

Covers the Android client foundation (Hilt DI, Room v3, native Android Keystore, Android 14/15 Foreground Service, About & Diagnostics) and the shared Jetpack Compose visual system across all 7 active screens.

---

## 1. Client Architecture & Core Subsystems

### Package & Module Map (`android/app/src/main/java/com/aexdeck/client/`)
- **DI (`di/`):** `CoreModules.kt` (`DispatchersModule`, `StorageModule`, `NetworkModule` with `OkHttpClient` + Coil `ImageLoader` — no Retrofit), `AppModule.kt` (binds repositories).
- **Crypto (`data/crypto/Ed25519IdentityManager.kt`):** BouncyCastle Ed25519 keypair + native **Android Keystore AES-256-GCM** (`aexdeck_identity_aes_gcm_v1`, 12-byte random IV + key-name AAD, stored in `aexdeck_identity_ks_v1` `SharedPreferences`, migrating legacy plain `aexdeck_identity` once). Zero deprecated `security-crypto` alpha dependency; `allowBackup="false"` in `AndroidManifest.xml`.
- **Storage (`data/local/AexDeckDatabase.kt`, `data/preferences/AppPreferencesDataSource.kt`):**
  - Room `version = 3` (`saved_hosts`, `macro_tiles`, `web_links`), `exportSchema = true` (`android/app/schemas/.../3.json`), explicit `MIGRATION_1_2` + `MIGRATION_2_3`, and `.fallbackToDestructiveMigrationOnDowngrade()` (never wipes forward upgrades).
  - DataStore holds `devMode` (defaults to `BuildConfig.DEBUG`), `manualAddress`, `linkDisplays`, `selectedChromeProfile`, `lastWebOpenMode`, `webLinksSeeded`.
- **Transport & Discovery (`data/remote/AexDeckTlsClient.kt`, `data/discovery/`, `data/network/NetworkMonitor.kt`):**
  - TLS 1.2/1.3 socket client with `ioMutex` command serialization, pinned Ed25519 mutual auth, `host_version` capture into `ConnectionState.Connected`, and `StateFlow` broadcasters for Volume, Media, Display, Battery, Audio, and Power.
  - Parallel mDNS (`NsdDiscoveryDataSource`) + UDP fallback (`UdpDiscoveryDataSource`) + signed UDP wake listener (`UdpConnectRequestListener`).
- **Repositories (`data/repository/`):** Split by domain: `ConnectionRepositories.kt`, `MacroAndMediaRepositories.kt`, `DeviceControlRepositories.kt`, `AppsRepositoryImpl.kt`, `WebAndPreferencesRepositories.kt`.
- **Foreground Service (`service/AexDeckConnectionService.kt`) & Session (`presentation/session/AppSessionViewModel.kt`):**
  - Connected-only `foregroundServiceType="connectedDevice"` (manifest declares `CHANGE_WIFI_MULTICAST_STATE` + `CHANGE_NETWORK_STATE`). Starts on `Connected`, stops immediately on `Disconnected`/`Error`, calls `stopSelf()` immediately if `startForeground` fails, and handles Android 15 `onTimeout`.
  - `AppSessionViewModel` manages Splash preload, smart auto-reconnect on Wi-Fi recovery / foreground resume (suppressed on manual disconnect), and UDP wake routing.
- **Navigation (`presentation/navigation/AexDeckNavHost.kt`):** Type-safe Compose Navigation routes: `PairingRoute(manageMode)`, `DashboardRoute`, `PowerRoute(focusDeviceId)`, `DisplayRoute`, `AudioRoute`, `AppsRoute`, `WebLinksRoute`. Any connected route auto-returns to `PairingRoute(manageMode = false)` on disconnect/error.
- **About & Diagnostics (`presentation/common/AboutDiagnosticsSheet.kt`):** Displays client version/build type, `aexdeck-1` protocol, connected host address/source/`host_version`, RTT latency, and network status, with 1-tap **Copy Report** (`DiagnosticReportFormatter`, sanitized Markdown with truncated IDs and zero secrets). Accessible from both Dashboard top bar (`Info` button) and `PairingSettingsSheet`.

---

## 2. Shared Visual Design System

### Theme & Palette (`presentation/theme/Theme.kt`)
- **Surfaces:** Cool dark slate (`SlateBg #0D1017`, `SlateSurface #151A24`, `SlateSurfaceHigh #1D2433`, `SlateBorder`).
- **Primary Accent:** Soft Periwinkle / Sky Blue (`AccentBlue #4F8CFF`, `AccentSky #82B6FF`; legacy `UbuntuOrange`/`UbuntuCoral` aliases map to the unified blue palette).
- **Semantic Status:** `EmeraldConnected #10B981`, `AmberPending #F59E0B`, `RoseError #EF4444`.
- **Typography:** Bundled `Ubuntu` (`regular`/`medium`/`bold`) + `UbuntuMono` for IPs, ports, percentages, RPM, temperatures, and IDs.

### Selective Glass vs. Simple Tonal Hierarchy (`presentation/common/AexDeckGlassVisuals.kt`)
- **`Modifier.aexDeckAmbientBackdrop()`:** Static cached (`drawWithCache`, 0% idle CPU) soft-blue radial ambient glow applied to all 6 connected screens (`Dashboard`, `Power`, `Display`, `Audio`, `Apps`, `WebLinks`). `PairingScreen` intentionally keeps its own state-tinted Horizon Signal backdrop.
- **`Modifier.aexDeckGlassSurface(...)`:** Reserved strictly for primary/focal cards (`surfaceAlpha ~0.68–0.72`, top-left specular sheen, subtle rim gradient): `VolumeControlCard`, `PeripheralBatteryCard`, `DisplayBentoCard`, active `MediaControlCard`, Display brightness/Night Light cards, Audio Output/Mic/Mixer cards, Power Profile & Fan/Thermal cards, `AppsSearchBar`, `ChromeProfileSwitcherCard`, `WebLinksSearchBar`.
- **Simple Tonal Surfaces (no glass):** Quick actions (`Lock`, `Mic`, `Fan`), `CompactPinnedAppTile`, idle `MediaControlCard`, TopBar pills, category chips, `AppListItemCard`, `WebLinkCard` (tonal + subtle corner brand glow).

### Shared Interactive Components
- **Tactile Pill Slider (`presentation/common/AexDeckPillSlider.kt`):** `AexDeckTactilePillSlider` (`40–48.dp`, tap-to-seek + horizontal drag with zero vertical scroll conflict, integrated monospace readout) used across Volume, Display Brightness, Night Light (`1700K–6500K`), Mic Gain, and App Mixer.
- **Unified Auto-Hide Interactive Scrollbar (`presentation/common/AexDeckScrollbars.kt`):**
  - Overloads for `ScrollState`, `LazyListState`, and `LazyGridState` attached across all 7 active screens.
  - Renders nothing when non-overflowing; fades in `150 ms`, stays visible `1,200 ms`, fades out `400 ms`.
  - Trailing `16.dp` outer gutter (`4.dp` idle → `6.dp` dragged, min `36.dp` thumb) supports fast-scroll drag & tap-to-jump without intercepting horizontal sliders or reorder drag handles.
- **Auto-Dismiss Floating Banners (`presentation/common/InAppBanner.kt`, `AexDeckFloatingBannerHost.kt`):**
  - ViewModel-scoped `InAppBannerController` (survives rotation, monotonic `id` resets countdown on repeated identical messages): `3,000 ms` for `INFO`/`SUCCESS`, `5,000 ms` for `ERROR`.
  - Opaque floating bottom pill (`Alignment.BottomCenter`, zero layout shift, `lastRenderedBanner` exit-animation caching, `×` tap + axis-locked horizontal/downward swipe-to-dismiss fly-out `160 ms`).
  - Used across all control screens (`Dashboard`, `Power`, `Display`, `Audio`, `Apps`, `WebLinks`). Live status indicators (`PairingScreen`, empty-catalog `AppsErrorState`, card-level unavailable retries, `AexDeckConnectionService` notification) remain intentionally persistent.

---

## 3. Core Screen Layouts & Responsive Rules

- **Orientation Guard (All Screens):** Side-by-side 2-pane landscape activates strictly when `maxWidth > maxHeight && windowWidthSizeClass != WindowWidthSizeClass.Compact`. Portrait tablets stay in single-pane vertical flow.
- **Dashboard (`DashboardScreen.kt`, `DashboardUiState.kt`, `DashboardViewModel.kt`):**
  - **Unified Top Bar:** Tappable host identity (`● Name ›`, monospace `IP · SOURCE · RTT`) → `PairingRoute(manageMode = true)` + trailing `Ping` pill + `Info` diagnostics button + `Disconnect` squircle.
  - **Portrait Flow (`LazyVerticalGrid`, `headerItemCount = 4`, 3-col compact / 4-col tablet):** `VolumeControlCard` → `SystemBentoBlock` (`PeripheralBatteryCard` left | `DisplayBentoCard` + 2-or-3-tile `QuickActionsBentoRow` [`Lock` | `Mic` | optional `Fan`] right) → Adaptive `MediaControlCard` → `PinnedAppsHeader` (`Edit`, `Web`, `All Apps`) → reorderable `CompactPinnedAppTile` grid.
  - **Landscape:** 2-pane split (Left `weight(1f)` Bento controls; Right `weight(1.25f)` 4-col Pinned Apps), independent `AexDeckScrollbarOverlay`.
- **Pairing (`PairingScreen.kt`, `PairingSheets.kt`, `PairingViewModel.kt`):**
  - **Split Horizon Stage + Adaptive Raised Device Panel:** Upper `HorizonSignalStage` draws 3 concentric arcs + `2,400 ms` staggered pulse rings **only** while `isDiscovering == true` (0% idle draw cost), switching to `ConnectedBridgeVisual` (`Phone ↔ Lock ↔ PC`) when connected.
  - Lower `RaisedDevicePanel` shrink-wraps content in portrait (`max 60%` height, `640.dp` max width on tablets), surfaces nearby discovered hosts + deduplicated `Saved Hosts` (with `Forget` confirmation dialog), and docks `Connect via IP Address` (or `Disconnect` + `Manual IP` in `manageMode`).
  - Modals: `PairingProgressSheet` (Lottie success + 2-step TLS/Approval indicator), `ManualIpSheet`, and `PairingSettingsSheet` (Dev/Prod ports toggle, Android Keystore device identity, and embedded `AboutDiagnosticsCard`).
- **Dashboard TopBar & Client Preferences (`v1.2.0`):**
  - Compact 36dp squircle actions (`Ping`, `Notifications Bell` with unread badge, `Settings` gear, `Disconnect`) plus `DEV · <ip>:<port>` indicator when connected to a non-production port.
  - `SettingsDiagnosticsSheet` consolidates Client Preferences (**Battery-Aware Keep Screen Awake** with `15% · 20% · 30% · 50% · Always` chips & live status pill, plus **Mirror Desktop Notifications** toggle) above `AboutDiagnosticsCard`.
  - `NotificationHistorySheet` lists the latest 20 in-memory Ubuntu desktop notifications (`replaces_id` deduped), Pause/Resume, Clear, per-app Mute, and 1-tap `Muted Apps (N)` unmute chips.
