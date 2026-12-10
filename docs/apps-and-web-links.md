# Apps Launcher & Web Links Context (`v1.0.0`)

Covers the Hybrid XDG Application Launcher, native Ubuntu PNG/SVG icon rasterization, Dashboard Pinned Apps Deck, and the Web Links & Chrome Profile Launcher.

---

## 1. Hybrid Application Launcher (XDG + GNOME + Native Icons)

### Module Map
- **Host (Go):** `internal/service/apps.go` (`AppsController`, catalog TTL `60 s`, icon LRU `128`), `apps_xdg.go` (XDG scanner, INI parser, `gsettings` favorites, icon theme resolver, `gio launch` / `gtk-launch`), `apps_icon_cgo.go` (`gdk-pixbuf-2.0` CGO rasterizer).
- **Android (Kotlin / Compose):** `data/repository/AppsRepositoryImpl.kt` (2-tier icon cache + deduplicated fetch), `data/repository/MacroAndMediaRepositories.kt` (`MacroRepositoryImpl` Room pinning), `domain/usecase/AppsUseCases.kt`, `presentation/apps/AppsScreen.kt`, `AppsViewModel.kt`.

### Host Discovery, Filtering & Launch Invariants
- **XDG Precedence (first seen wins; higher-precedence `Hidden`/`NoDisplay` masks lower copies):**
  1. `$XDG_DATA_HOME/applications` (`~/.local/share/applications` — includes JetBrains Toolbox dynamic IDs)
  2. `/var/lib/snapd/desktop/applications`
  3. `~/.local/share/flatpak/exports/share/applications`
  4. `/var/lib/flatpak/exports/share/applications`
  5. `$XDG_DATA_DIRS/applications` (`/usr/local/share/applications`, `/usr/share/applications`)
- **INI & Usability Filters:**
  - Parse `[Desktop Entry]` only (stop at `[Desktop Action ...]`).
  - Exclude: `Type != "Application"`, empty `Name`/`Exec` (unless `DBusActivatable=true`), `Hidden=true`, `NoDisplay=true`, `Terminal=true` or `ConsoleOnly` (GUI `TerminalEmulator` with `Terminal=false` like Ptyxis stays included under `dev`), `OnlyShowIn`/`NotShowIn` mismatch against `XDG_CURRENT_DESKTOP` (default `GNOME`), missing `TryExec` or `Exec` primary binary (handles `env KEY=VAL`), and self-entry `aexdeck.desktop`.
- **GNOME Dock Favorites:** `gsettings get org.gnome.shell favorite-apps` (`2 s` timeout) populates `is_favorite` + 0-based `favorite_order` (`-1` for non-favorites); degrades cleanly on non-GNOME sessions.
- **Categories (priority order):** `dev` (`Development`, `IDE`, `TerminalEmulator`, …), `internet` (`WebBrowser`, `Network`, `Chat`, …), `system` (`System`, `Settings`, `Monitor`, … excl. `FileManager`), `utilities` (`Utility`, `FileManager`, `Office`, `Graphics`, default fallback).
- **Icon Rasterization (`apps_icon_cgo.go`):**
  - Resolves absolute paths, active GNOME icon theme chain (`gsettings ... icon-theme` → `Inherits=` → `hicolor`), Snap/Flatpak icon dirs, and `/usr/share/pixmaps`.
  - Content-addressed `icon_id = sha256(absPath|mtime|size)[:16]`.
  - `gdk_pixbuf_new_from_file_at_scale` (`96×96` PNG, compression `6`; retries at `64×64` if `> 64 KiB`). Thread-safe without `gtk.Init()`.
- **Strict Allowlisted Launch:** `app_launch` rejects empty/path-traversal `desktop_id` and requires membership in the host's discovered catalog. Uses a unified 3-stage sequence (`3 s` per-stage timeout): (1) synchronous Session D-Bus `org.freedesktop.Application.Activate` when `DBusActivatable=true`, (2) detached `gio launch <path>` (`Setsid: true`, `gioLaunchWaitTimeout = 2 s`), (3) detached `gtk-launch`. On cold starts (when the app is not already running in `/proc`), stages 2 and 3 poll `/proc` (`100 ms` interval, up to `3 s`) to confirm the process starts before returning success to Android, automatically falling back if unverified.

### Android Pinning & 2-Tier Icon Cache Invariants
- **Room Persistence (`macro_tiles`):** Pinned apps use `id = "app:${desktopId}"`, `action = "app_launch"`, `desktopId`, `iconId`. Default built-in rows (`macro-lock-screen`, `slot-display`, `slot-apps`) remain in Room for backward compatibility while `DashboardScreen` filters the bottom deck exclusively to `state.pinnedApps` (`isPinnedApp`). Catalog fetches auto-sync pinned metadata (`syncPinnedAppMetadata`).
- **Two-Tier Icon Cache (`AppsRepositoryImpl`):**
  - Tier 1: Memory LRU (`96` `ByteArray` entries + `96` decoded `ImageBitmap` `AppIconBitmapCache`).
  - Tier 2: Disk (`cacheDir/app_icons/<icon_id>.png`, max `128` files / `128 KiB` each; content-hashed so immutable).
  - Concurrency: `inFlightIcons` deduplication + `Semaphore(permits = 1)` so background icon fetches never starve interactive `app_launch` / volume / media RPCs on `AexDeckTlsClient.ioMutex`. Negative cache prevents retry loops on broken icons.
- **Dashboard Pinned Apps Deck:** 3-col on compact phones, 4-col on portrait tablets & landscape (`98.dp` simple tonal `CompactPinnedAppTile`). Portrait `LazyVerticalGrid` uses `headerItemCount = 4` (`Volume`, `SystemBento`, `Media`, `PinnedAppsHeader`); `reorderPinnedApps()` maps indices cleanly back into full Room tile order (`120 ms` debounce + Room reconciliation). `Edit`/`Done` mode reveals top-right `×` quick-unpin badges.
- **`AppsScreen` (`AppsRoute`):** Search bar (`aexDeckGlassSurface`), chips (`All`, `Favorites`, `Dev`, `Internet`, `System`, `Utilities`), `GNOME FAVORITES` section above `ALL APPLICATIONS` when unfiltered, 1-tap launch + `PushPin` toggle, Portrait `LazyColumn` / Wide 2-col `LazyVerticalGrid` + `AexDeckScrollbarOverlay`.

---

## 2. Web Links & Chrome Profile Launcher

### Module Map
- **Host (Go):** `internal/service/web.go` (`WebController`), `web_chrome.go` (`Local State` parser + detached Chrome/`xdg-open` launcher).
- **Android (Kotlin / Compose):** `data/repository/WebAndPreferencesRepositories.kt` (`WebLinksRepositoryImpl`), `presentation/web/WebLinksScreen.kt`, `WebLinksViewModel.kt`, `WebBrandIcons.kt`.

### Host Validation & Launch Invariants
- **Profile Discovery (`web_profiles_get`):** Parses `~/.config/google-chrome/Local State` (`profile.info_cache` + `profile.last_used`), sorting `"Default"` first then `"Profile N"`. Degrades gracefully to empty list / default browser fallback if Chrome or `Local State` is missing.
- **Strict Input Validation (`web_open_url`):**
  - `url`: trimmed, `1..2048` chars, no control chars (`<0x20`/`0x7f`) or whitespace; scheme strictly `http` or `https` with non-empty host (rejects `file://`, `javascript:`, `chrome://`, `data:`).
  - `open_mode`: allowlist `""` (default `new_tab`), `new_tab`, `new_window`, `incognito`, `app`.
  - `profile_dir`: empty, discovered in `Local State`, or matches `^(Default|Profile [0-9]{1,4})$` (rejects `/`, `\`, `..`, leading `-`).
- **Process Launch (`Setsid: true`, `800 ms` wait, discrete argv, never shell):**
  - Chrome (`google-chrome` / `google-chrome-stable`) when `profile_dir != ""` or `open_mode != "new_tab"`: `--profile-directory=<dir>` + `--new-window`/`--incognito`/`--app=<url>` + `-- <url>`.
  - System fallback (`profile_dir == "" && open_mode == "new_tab"` or Chrome missing): `xdg-open <url>` → `gio open <url>` → `google-chrome -- <url>`.

### Android Persistence, Offline Brand Icons & Reorder Invariants
- **Persistence:** Room `web_links` table (`MIGRATION_2_3`), seeded once with 8 presets (`YouTube`, `Facebook`, `X`, `Instagram`, `GitHub`, `ChatGPT`, `Gemini`, `Gmail`) gated by DataStore `KEY_WEB_LINKS_SEEDED`. DataStore persists `KEY_SELECTED_CHROME_PROFILE` (`"__system_default__"` sentinel for Default Browser) and `KEY_LAST_WEB_OPEN_MODE`.
- **Offline Brand Glyphs (`WebBrandIcons.kt`):** Zero phone internet calls. `resolveWebBrandKey(url, title)` normalizes host (`www.`/`m.`/`mobile.` stripped) and draws crisp Compose `Canvas` brand glyphs for the 8 presets + popular bonus sites (`WhatsApp`, `LinkedIn`, `Reddit`, `Discord`, `Spotify`, `Notion`, `Figma`, `Netflix`, `Twitch`, `Claude`, `Google Drive`, `Google`); custom URLs fall back to an elevated gradient monogram badge (`WebBrandBadge`).
- **UI & Uniform Geometry (`WebLinksScreen.kt`):**
  - Top bar aligned with `Apps`/`Display`/`Audio` (`headlineSmall`, `38.dp` `12.dp`-radius buttons).
  - `ChromeProfileSwitcherCard` (`aexDeckGlassSurface`) uses fixed-height `56.dp` `UniformChromeProfileCard` items (`min 132.dp`, `max 204.dp`) with guaranteed 2-line hierarchy (name + email / `"Local profile"` / `"System default"`) so cards never misalign.
  - Responsive `LazyVerticalGrid` (2-col portrait, 3-col wide landscape) of `142.dp` Ambient Brand `WebLinkCard` tiles with spring press/drag scale, `MoreVert` (`Edit`/`Delete`), and mandatory **Launch Confirmation Bottom Sheet** on every tap (profile + open mode selector, dynamic `"Open in Default Browser"` vs `"Open in Chrome"` CTA).
- **Synchronous Optimistic Drag-to-Reorder (`WebLinksViewModel.kt`):** Reordering is active when `selectedCategory == ALL && searchQuery.isBlank() && links.size > 1`. `reorderLinks(from, to)` mutates `_uiState` **synchronously** inside `onMove` (required by `sh.calvin.reorderable`), tracks `expectedReorderedLinkIds`, debounces Room writes (`120 ms`), flushes via `flushPendingReorder()` on `onDragStopped`, and reconciles incoming Room `Flow` emissions so cards never jump backward during drag.
