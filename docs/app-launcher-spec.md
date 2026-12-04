# APP_LAUNCHER_SPEC.md

## 1. Overview

Implement an **Application Launcher** feature in Ubuntu Control Panel so users can browse, search, filter, launch, and pin installed Ubuntu desktop applications directly from their Android client.

Architecture:
- **Ubuntu Host (Go):** Native XDG Desktop Entry & Icon controller (`AppsController`) that scans installed `.desktop` applications across standard system, user (`~/.local`, including JetBrains Toolbox), Snap, and Flatpak locations, reads GNOME Dock favorites via `gsettings`, resolves and rasterizes native application icons (PNG/SVG → `96×96` PNG via `gdk-pixbuf-2.0`), and launches allowlisted applications cleanly on GNOME Wayland via `gio launch` (with `gtk-launch` fallback) over `ucp-1`.
- **Android Client (Jetpack Compose):** Uses a **Pinned Apps Deck + Dedicated Launcher** model (updated by `docs/dashboard-redesign-spec.md`):
  1. Exposes a persistent **`All Apps`** header button in the Dashboard's `PINNED APPS` section (alongside `Edit`/`Done` and `Web`, plus an empty-state prompt card when no apps are pinned) that opens the full-screen **`AppsScreen`** (styled with `ucpAmbientBackdrop`, subtle glass `AppsSearchBar`, simple tonal app cards, and `UcpScrollbarOverlay`).
  2. Allows users to **Pin / Unpin** any discovered Ubuntu app onto the Dashboard's **Pinned Apps Deck** as a compact 1-tap launch tile (3 columns on compact phones, 4 columns on portrait tablets & landscape; persisted in Room, supporting long-press drag-to-reorder via `reorderPinnedApps()`, native cached Ubuntu icons, and `Edit`/`Done` quick unpinning).

---

## 2. Empirical Research Findings (Ubuntu Host Audit)

Audited directly on the target Ubuntu desktop (`SESSION=wayland`, `DESKTOP=ubuntu:GNOME`, `gtk+-3.0 3.24.52`, `gdk-pixbuf-2.0 2.44.5`, icon theme `Yaru-blue-dark`):

1. **Installed Applications & XDG Locations:**
   - Scanning `~/.local/share/applications`, `/var/lib/snapd/desktop/applications`, Flatpak exports, and `/usr/share/applications` yields `103` `Type=Application` entries total:
     - `69` hidden via `NoDisplay=true` or `Hidden=true`.
     - `2` terminal applications (`Terminal=true` or `ConsoleOnly`: `Vim` — whose `vim` binary is also not installed — and `TeXInfo`).
     - `2` excluded by GNOME desktop-environment rules (`Input Method` has `OnlyShowIn=KDE;LXQt;`, and `IBus Preferences` has `NotShowIn=GNOME;Unity;`).
     - **`30` usable, launchable GUI applications**, including `Google Chrome`, `Android Studio`, `Telegram`, `Files`, `Terminal` (`org.gnome.Ptyxis`), `JetBrains Toolbox`, `FortiClient`, `Resources`, `Settings`, `Calculator`, `Disks`, `Extension Manager`, `NVIDIA X Server Settings`, etc.
   - **Dynamic Desktop IDs:** JetBrains Toolbox generates instance-specific `.desktop` IDs in `~/.local/share/applications/` (e.g., `jetbrains-studio-96659144-7057-4eae-9c0b-b6f36d076d96.desktop` with `Name=Android Studio Panda 4 2025.3.4 Patch 1`). Dynamic XDG discovery is therefore mandatory instead of hardcoded commands.

2. **GNOME Dock Favorites:**
   - `gsettings get org.gnome.shell favorite-apps` is readable without privileges and returns the ordered Dock list, e.g.:
     ```text
     ['org.gnome.Nautilus.desktop', 'jetbrains-studio-96659144-7057-4eae-9c0b-b6f36d076d96.desktop', 'telegram-desktop_telegram-desktop.desktop', 'google-chrome.desktop']
     ```

3. **Native Application Launch on Wayland:**
   - `/usr/bin/gio` and `/usr/bin/gtk-launch` are pre-installed on Ubuntu GNOME.
   - `gio launch <absolute-path-to-.desktop>` handles `.desktop` files across all XDG/Snap/Flatpak/`~/.local` paths, strips field codes (`%u`, `%U`, `%f`, `%F`) automatically, honors `DBusActivatable` / single-instance behavior (e.g., focusing existing Telegram or Android Studio windows), and integrates with GNOME Wayland activation.

4. **Native Icon Formats & Rasterization:**
   - Installed apps mix three icon forms:
     - Absolute PNG paths (e.g., Telegram Snap: `/snap/telegram-desktop/current/meta/gui/icon.png`).
     - Theme-indexed PNG/SVG icons (e.g., `google-chrome`, `org.gnome.Nautilus`, `org.gnome.Ptyxis` across `Yaru-blue-dark` → `Yaru` → `hicolor`).
     - User-local scalable SVGs (e.g., `~/.local/share/icons/hicolor/scalable/apps/jetbrains-studio-*.svg`, `jetbrains-toolbox.svg`).
   - `gdk-pixbuf-2.0` (`2.44.5`) with `libpixbufloader_svg.so` is already installed and depended upon via `libgtk-3-0` in `packaging/debian/control`. Unlike `GtkIconTheme`, `gdk_pixbuf_new_from_file_at_scale` does **not** require `gtk.Init()` or running on the GTK main loop, making it safe for concurrent request handlers and headless `go test`.

---

## 3. Scope

### Included in v1
- **Dashboard Entry Point (`PinnedAppsHeader` + `PinnedAppsEmptyCard`):** Persistent **`All Apps`** shortcut pill in `PinnedAppsHeader` (and full-span empty-state prompt card when no apps are pinned) navigating directly to `AppsScreen` (`slot-custom` migrated to `slot-apps` in Room for backward compatibility).
- **Full-Screen `AppsScreen`:** Dedicated screen (matching `DisplayScreen` navigation and `UcpColors` dark theme) with:
  - Search bar (filters by app `name`, `comment`, `desktopId`, and `category.displayLabel`).
  - Horizontal category filter chips: **`All`**, **`Favorites`**, **`Dev`**, **`Internet`**, **`System`**, **`Utilities`**.
  - Prioritized **Favorites** section / sorting at the top based on GNOME Dock favorites.
  - 1-tap app launch per item + inline **Pin / Unpin** toggle button.
  - Top-bar **Refresh** button (`apps_refresh`) to rescan newly installed/updated apps.
- **Pinned App Tiles on Dashboard (`PINNED APPS` Deck):**
  - Any app pinned from `AppsScreen` becomes a compact 1-tap launch tile (`CompactPinnedAppTile`) in the Dashboard's Pinned Apps grid.
  - Persisted locally in Android Room DB (`macro_tiles`) with full drag-and-drop reorder support via `reorderPinnedApps()`.
  - **`Edit` / `Done`** toggle in `PinnedAppsHeader` to reveal quick-unpin (`×`) badges on pinned app tiles without conflicting with long-press drag-to-reorder.
- **Native Ubuntu Application Icons:**
  - Host resolves PNG/SVG icons from `.desktop` entries and rasterizes on demand to `96×96` PNG via `app_get_icon`.
  - Android caches PNG icons in memory + disk (`cacheDir/app_icons/<icon_id>.png`) so pinned Macro Deck tiles render immediately on launch, falling back cleanly to category-matched Material icons.
- **Strict Allowlisted Launching:** `app_launch` only accepts `desktop_id` values present in the host's discovered `.desktop` catalog (zero arbitrary command execution).

### Explicitly Out of Scope (Deferred to v2+)
- `.desktop` Secondary Actions (`[Desktop Action ...]`, e.g., Chrome *New Incognito Window*, Terminal *New Tab*).
- Running-window management (listing open windows, focusing/minimizing/closing windows on Wayland).
- Showing or executing `Terminal=true` / `ConsoleOnly` CLI entries.
- Auto-pinning GNOME Favorites onto the Macro Deck on first connect.
- User-defined custom shell command macros or custom tile icons/labels.

---

## 4. UI & Navigation Design (Android Client)

### 4.1 Dashboard Pinned Apps Deck Integration (Updated by `docs/dashboard-redesign-spec.md`)
- **Room Persistence (`UcpDatabase.DEFAULT_TILES`, `MIGRATION_1_2` & `MIGRATION_2_3`):**
  - Default built-in rows (`macro-lock-screen`, `slot-display`, `slot-apps`) remain stored in Room (currently `version = 3` after `MIGRATION_2_3` added `web_links`) for backward compatibility, while `DashboardScreen` surfaces `Display` and `Lock Screen` inside the top Bento Control Center and filters the bottom deck exclusively to `state.pinnedApps` (`macroTiles.filter { it.isPinnedApp }`).
- **Compact Pinned App Tiles (`CompactPinnedAppTile`, `action = "app_launch"`):**
  - Rendered in a **3-column grid** on compact phones and **4-column grid** on portrait tablets & landscape (`height = 98.dp`, `RoundedCornerShape(18.dp)`, simple tonal `UcpColors.SlateSurface` — no glass).
  - Centered vertical layout: `44.dp` `NativeAppIconBox` (cached native Ubuntu PNG icon or category fallback Material icon) + 1-line `labelMedium` app display name below.
  - Tap behavior:
    - Normal mode: dispatches `app_launch` with `{"desktop_id": tile.desktopId}`, shows inline spinner (`isExecuting`), and displays an auto-dismissing `UcpFloatingBannerHost` confirmation (`"Launched Google Chrome"`). Long-press drags to reorder via `reorderPinnedApps()` without disrupting hidden built-in Room rows.
    - Edit mode: each tile shows a top-right `RoseError` `×` badge; tapping immediately unpins the app from Room with haptic feedback.
- **Section Header (`PinnedAppsHeader`) & Empty State:**
  - Left: `PINNED APPS` label + subtle count pill when non-empty.
  - Right: `Edit` / `Done` pill (when `pinnedApps.isNotEmpty()`) + persistent **`Web`** button (`Icons.Rounded.Language` → `WebLinksScreen`) + persistent **`All Apps`** button (`Icons.Rounded.Apps` → `AppsScreen`).
  - When `isEditDeckMode == true`, displays `"Tap an app to unpin"` hint and disables drag-to-reorder; exits automatically if the last pinned app is removed or when navigating away.
  - When `pinnedApps.isEmpty()`, displays a full-span `PinnedAppsEmptyCard` prompting the user to open `All Apps`.

### 4.2 Navigation (`UcpNavHost`)
- `@Serializable data object AppsRoute` alongside `PairingRoute`, `DashboardRoute`, `DisplayRoute`, `AudioRoute`, and `WebLinksRoute`.
- Tapping the **`All Apps`** pill (or `PinnedAppsEmptyCard`) on `DashboardScreen` calls `onOpenApps` → `navController.navigate(AppsRoute) { launchSingleTop = true }`.
- Included in the disconnect auto-return check (`ConnectionState.Disconnected || ConnectionState.Error` → `PairingRoute(manageMode = false)`).

### 4.3 Dedicated `AppsScreen`
- **Top Bar:**
  - Back button (`Icons.AutoMirrored.Rounded.ArrowBack`) → `onNavigateBack()`.
  - Title: `"Apps"` (with subtle count subtitle, e.g., `30 installed` when loaded).
  - Trailing **Refresh** icon button (`Icons.Rounded.Refresh`, shows compact spinner while `isRefreshing`), triggering `apps_refresh`.
- **Search Bar:**
  - Full-width compact rounded input styled with subtle frosted glass (`ucpGlassSurface`, `14.dp` radius) over `ucpAmbientBackdrop`, with leading search icon, placeholder `"Search Ubuntu apps…"`, and trailing clear (`✕`) button when non-empty.
- **Category Filter Chips Row (`LazyRow`):**
  - Chips in fixed order: **`All`**, **`Favorites`**, **`Dev`**, **`Internet`**, **`System`**, **`Utilities`**.
  - Hide or show count optionally; if GNOME Favorites is empty, `Favorites` chip remains selectable and shows a helpful empty state (`"No GNOME Dock favorites found"`).
  - Selected chip highlighted with Soft Blue `UcpColors.AccentBlue` (`UbuntuOrange` alias) border/fill tint.
- **App List / Grid Content:**
  - `AppListItemCard` uses clean simple tonal surfaces (`SlateSurface`) for dense-list readability, with `UcpScrollbarOverlay` attached to both `LazyColumn` (compact portrait) and `LazyVerticalGrid` (wide layouts).
  - **Responsive Layout:**
    - Portrait (`Compact`): Vertical list (`LazyColumn`) of clean app rows/cards.
    - Landscape / Wide (`Medium` / `Expanded`): 2-column grid (`LazyVerticalGrid`) with centered max-width ergonomics consistent with `DashboardScreen`.
  - **When `selectedCategory == All` and `searchQuery.isBlank()` and favorites exist:**
    - Render a **`GNOME FAVORITES`** section header with favorite apps in Dock order, followed by **`ALL APPLICATIONS`** sorted alphabetically (case-insensitive) excluding duplicates already listed in Favorites.
  - **When a specific category chip or search query is active:**
    - Render flat filtered results with favorites sorted first, then alphabetical by `name`.
  - **App Row / Card Anatomy:**
    - Left: `44.dp` rounded icon container (`native PNG` if loaded, else category fallback Material icon).
    - Center: App `name` (1 line, bold `TextPrimary`), optional secondary line (`comment` if short, else category label; plus small star indicator if `isFavorite`).
    - Right:
      - **Pin / Unpin icon button** (`Icons.Rounded.PushPin` filled in `UbuntuOrange` when pinned, outlined/muted when unpinned, min `44.dp` touch target) — toggles pin in Room without triggering launch.
    - Tapping the row body executes `app_launch` immediately, shows inline launch progress indicator on that item, and posts confirmation feedback (`"Launched <App Name>"`) via the auto-dismissing `UcpFloatingBannerHost`.
- **Empty / Loading / Error States:**
  - Initial load: skeleton or centered progress indicator (`"Loading Ubuntu apps…"`).
  - Empty search match: `"No apps matching \"<query>\""` with `"Clear filter"` button.
  - Host error / unavailable: inline error card with `"Retry"` button calling `apps_refresh`.

---

## 5. Ubuntu Host Technical Architecture (Go)

### 5.1 New Files & Integration Points
- **`internal/service/apps.go`**:
  - `AppsController` owning catalog cache, mutex-protected state, category classifier, launch allowlist verification, and icon cache.
  - `AppsBackend` interface for clean unit testing (mocking `.desktop` discovery, `gsettings` favorites, icon resolution/rasterization, and app launching).
- **`internal/service/apps_xdg.go`**:
  - Production XDG `.desktop` scanner, INI parser, `gsettings` GNOME Favorites reader, XDG Icon Theme resolver, and `gio launch` / `gtk-launch` launcher.
- **`internal/service/apps_icon_cgo.go`**:
  - Thin CGO helper linking `gdk-pixbuf-2.0` (`#cgo pkg-config: gdk-pixbuf-2.0`) to load PNG/SVG/XPM/ICO files scaled to `96×96` (preserving aspect ratio) and encode as PNG bytes.
- **`internal/service/apps_test.go`**:
  - Comprehensive Go unit tests covering `.desktop` parsing, precedence/deduplication, `NoDisplay`/`Hidden`/`Terminal`/`OnlyShowIn`/`TryExec` filtering, category normalization, GNOME favorites parsing, path-traversal/allowlist launch rejection, icon theme resolution, and `gdk-pixbuf` SVG/PNG rasterization.
- **Wiring updates:**
  - `internal/transport/protocol.go`: Add `AppEntryPayload`, `AppsCatalogPayload`, `AppIconPayload`, `AppLaunchResultPayload` structs.
  - `internal/service/macro.go`: Add `apps *AppsController` to `macroControllers` and register `apps_list`, `apps_refresh`, `app_get_icon`, and `app_launch` cases.
  - `internal/service/background.go`: Initialize `b.appsCtrl = NewAppsController(NewXDGAppsBackend())` and pass it into `executeMacroWithServices`. (No background polling watcher needed — catalog is loaded lazily on first request or `apps_refresh` and cached in memory with fast TTL or explicit refresh.)

### 5.2 XDG `.desktop` Discovery & Filtering Rules
Scan application directories in XDG precedence order (higher priority overrides lower priority for the same `desktop_id` basename, e.g., `~/.local` overrides `/usr/share`):
1. `$XDG_DATA_HOME/applications` (default `~/.local/share/applications`)
2. `/var/lib/snapd/desktop/applications`
3. `~/.local/share/flatpak/exports/share/applications`
4. `/var/lib/flatpak/exports/share/applications`
5. Each directory in `$XDG_DATA_DIRS` + `/applications` (default `/usr/local/share/applications`, `/usr/share/applications`)

*(Deduplicate directories and recurse subdirectories per XDG spec if needed, encoding subdirectory prefixes with `-` per Freedesktop Desktop Entry Specification, while ignoring symlinks that escape or fail `os.Stat`.)*

**INI Parsing Rules:**
- Parse **only** the `[Desktop Entry]` section; stop reading entry fields once another section header (such as `[Desktop Action new-window]`) begins so secondary action `Name=`, `Exec=`, and `Icon=` keys never clobber the main entry.
- Handle localized `Name[...]` fallback gracefully: prefer exact `Name=` (default/English) or locale match if `Name=` is absent.
- Compute `desktop_id` as the relative filename (e.g., `google-chrome.desktop`, `jetbrains-studio-96659144-7057-4eae-9c0b-b6f36d076d96.desktop`).
- **Override / Masking Semantics:** If a higher-precedence directory defines the same `desktop_id` with `Hidden=true` or `NoDisplay=true`, record `desktop_id` as seen/masked so lower-precedence copies are NOT surfaced.

**Strict Usability, Launchability & Non-Terminal Filters (v1):**
Skip an entry if any of the following hold:
- `Type != "Application"`
- `Name` is empty or `Exec` is empty (unless `DBusActivatable=true` is set and valid)
- `Hidden == true` or `NoDisplay == true`
- **Terminal applications (non-GUI CLI/TUI apps):** `Terminal == true` or `Categories` contains `ConsoleOnly` (e.g., `Vim`, `TeXInfo`). *(Note: GUI terminal emulators such as `Terminal` / `org.gnome.Ptyxis.desktop`, which have `Terminal=false` and `Categories=...;TerminalEmulator;`, remain included under `Dev`.)*
- **Desktop environment compatibility:**
  - `OnlyShowIn` is non-empty and shares no token with `XDG_CURRENT_DESKTOP` (colon-separated, case-insensitive, default `GNOME`; filters out e.g. `im-config.desktop` with `OnlyShowIn=KDE;LXQt;`).
  - `NotShowIn` shares any token with `XDG_CURRENT_DESKTOP` (filters out e.g. `org.freedesktop.IBus.Setup.desktop` with `NotShowIn=GNOME;Unity;`).
- **Executable / launchability verification:**
  - `TryExec` is non-empty and does not resolve to an executable file (absolute path with execute permission or `exec.LookPath`).
  - Primary binary parsed from `Exec=` (honoring XDG Desktop Entry quoting/escaping and skipping leading `env` / `KEY=VAL` tokens when present) does not exist as an executable file on disk or in `PATH` (unless `DBusActivatable=true`). This automatically excludes stale/orphaned `.desktop` entries whose binary was uninstalled.
- **Self-launch exclusion:** `desktop_id` is `ubuntu-control-panel.desktop` (prevents showing UCP itself inside its own launcher).

### 5.3 GNOME Favorites Resolution
- Run `gsettings get org.gnome.shell favorite-apps` with a short timeout (`2s`).
- Parse the GVariant string-array output (e.g., `['org.gnome.Nautilus.desktop', 'google-chrome.desktop']` or `@as []`).
- Match entries by exact `desktop_id` (case-sensitive first, case-insensitive fallback).
- Populate `is_favorite: true` and `favorite_order: <0-based index>` (`-1` for non-favorites).
- If `gsettings` fails or is unavailable (e.g., non-GNOME session), degrade gracefully with zero favorites and no error.

### 5.4 Category Classification (`category`)
Map the `;`-separated XDG `Categories` field into one of 4 normalized bucket keys (paired with `All` and `Favorites` filter chips on Android):

| Normalized Key | UI Chip Label | Matched XDG Categories / Heuristics (priority order) |
|---|---|---|
| `dev` | `Dev` | `Development`, `IDE`, `Debugger`, `RevisionControl`, `WebDevelopment`, `Building`, `GUIDesigner`, `Profiling`, `TerminalEmulator` |
| `internet` | `Internet` | `Network`, `WebBrowser`, `Email`, `Chat`, `InstantMessaging`, `VideoConference`, `RemoteAccess`, `P2P`, `FileTransfer`, `Telephony` |
| `system` | `System` | `System`, `Settings`, `HardwareSettings`, `DesktopSettings`, `PackageManager`, `Security`, `Monitor`, `Filesystem` *(excluding `FileManager`)* |
| `utilities` | `Utilities` | `Utility`, `FileManager`, `Office`, `Graphics`, `AudioVideo`, `Audio`, `Video`, `Education`, `Science`, `Game`, `Accessibility`, `Calculator`, `Clock`, `TextEditor`, and default fallback for any uncategorized GUI app |

*(Note: `TerminalEmulator` like GNOME Ptyxis is intentionally classified under `dev` so developers find Terminal right alongside Android Studio & JetBrains Toolbox, while `FileManager` (`Files`) falls cleanly into `utilities`.)*

### 5.5 Native Icon Resolution & Rasterization (`96×96` PNG)
1. **Resolve `Icon=` Value to File Path:**
   - If `Icon` is empty → no icon (`icon_id = ""`).
   - If `Icon` is an absolute path (`filepath.IsAbs(icon)`): verify file exists & is regular/readable (e.g., `/snap/telegram-desktop/current/meta/gui/icon.png`).
   - Otherwise, resolve by theme name:
     - Determine active theme via `gsettings get org.gnome.desktop.interface icon-theme` (strip quotes, fallback `Yaru` → `hicolor`).
     - Build theme search chain by following `Inherits=` from each theme's `index.theme` (cycle-protected, always ending with `hicolor`).
     - Search icon base directories in priority order:
       1. `~/.local/share/icons`
       2. `~/.icons`
       3. `/usr/local/share/icons`
       4. `/usr/share/icons`
       5. `/var/lib/snapd/desktop/icons`
       6. `~/.local/share/flatpak/exports/share/icons`
       7. `/var/lib/flatpak/exports/share/icons`
       8. `/usr/share/pixmaps` (direct `<name>.png` / `<name>.svg` / `<name>.xpm` fallback)
     - Within each theme, prefer crisp sizes near `96px`: `128x128`, `96x96`, `48x48@2x`, `256x256`, `256x256@2x`, `64x64@2x`, `64x64`, `scalable` (`.svg`), `48x48`, `512x512`, `32x32` across both `<size>/<context>` and `<context>/<size>` layouts (`apps`, `categories`, `places`, `devices`, `status`, `mimetypes`).
     - Strip any accidental `.png`/`.svg`/`.xpm`/`.ico` suffix from theme icon names before lookup (common in third-party `.desktop` files).
2. **Content-Addressed `icon_id`:**
   - Compute `icon_id = sha256(absPath + "|" + strconv.FormatInt(info.ModTime().Unix(), 10) + "|" + strconv.FormatInt(info.Size(), 10))[:16]` (16 lowercase hex chars).
   - Store `iconSources[icon_id] = absPath` inside `AppsController`.
3. **Rasterization via `gdk-pixbuf-2.0` (`apps_icon_cgo.go`):**
   - On `app_get_icon(icon_id)`:
     - Return cached `AppIconPayload` immediately on hit (bounded LRU cache, max `128` entries).
     - Load `absPath` via `gdk_pixbuf_new_from_file_at_scale(path, 96, 96, TRUE, &gerr)` — handles `.svg`, `.png`, `.xpm`, `.jpg`, `.ico` transparently while preserving aspect ratio and alpha channel.
     - Encode to PNG bytes via `gdk_pixbuf_save_to_bufferv(pixbuf, &buf, &len, "png", ..., &gerr)` with compression level `6`.
     - Enforce safety ceiling (`maxIconBytes = 64 * 1024` raw bytes; if exceeded, retry at `64×64` scale).
     - Base64-encode, cache, and return `{"icon_id":"...","mime_type":"image/png","data_base64":"..."}`.

### 5.6 Application Launching & Security
- **Strict Allowlist Enforcement:**
  - `app_launch` validates `desktop_id`:
    - Reject empty strings, path separators (`/`, `\`), or `..`.
    - Look up `desktop_id` in the host's current discovered catalog (performing a lazy scan if the catalog has not been populated yet).
    - If not found, return `MacroCommandResponse{Success: false, Error: fmt.Sprintf("application %q not found in host catalog", desktopID)}`.
- **Execution Mechanism (Non-Blocking & Wayland-Safe):**
  - Primary: `exec.Command("gio", "launch", entry.DesktopFilePath)`.
  - Fallback (if `gio` is missing in `PATH`): `exec.Command("gtk-launch", strings.TrimSuffix(entry.DesktopID, ".desktop"))`.
  - Inherit current user session environment (`os.Environ()`, which already holds `WAYLAND_DISPLAY`, `DISPLAY`, `DBUS_SESSION_BUS_ADDRESS`, `XDG_RUNTIME_DIR` since UCP runs inside the user's desktop session).
  - Detach into a new session (`Setsid: true`) via `startDetachedCommandWithWait` (`gioLaunchWaitTimeout = 2s`), capturing immediate spawn/exit errors while spawning a reaper goroutine for long-lived processes so there are no zombie processes.
  - Enforce a short launch-rate debounce per `desktop_id` (`~500ms`) or client-side in-flight guard to avoid accidental double-tap double-launches.

---

## 6. Protocol Contract (`ucp-1`)

All Application Launcher operations run over the existing authenticated `macro_cmd` / `macro_resp` channel — **zero breaking changes** to `ucp-1` handshake or existing message types.

### 6.1 Allowlisted `macro_cmd` Actions (Client → Host)

1. **`apps_list`** (params: omitted or `{}`)
   - Returns cached `AppsCatalogPayload` JSON in `macro_resp.output` (performs initial scan if cache is empty or older than `60s`).
2. **`apps_refresh`** (params: omitted or `{}`)
   - Forces a full rescan of XDG `.desktop` directories, GNOME favorites, and icon index; returns fresh `AppsCatalogPayload` JSON in `macro_resp.output`.
3. **`app_get_icon`** (params: `{"icon_id": "<16-hex>"}`)
   - Returns `AppIconPayload` JSON in `macro_resp.output`.
4. **`app_launch`** (params: `{"desktop_id": "<filename.desktop>"}`)
   - Validates `desktop_id` against the allowlisted catalog, launches the application, and returns `AppLaunchResultPayload` JSON in `macro_resp.output`.

### 6.2 Payload Schemas

#### `AppsCatalogPayload` (`apps_list` / `apps_refresh` output)
```json
{
  "available": true,
  "updated_at": 1796300400,
  "apps": [
    {
      "desktop_id": "google-chrome.desktop",
      "name": "Google Chrome",
      "comment": "Access the Internet",
      "category": "internet",
      "is_favorite": true,
      "favorite_order": 3,
      "icon_id": "4f8a9c12e3b07d55",
      "source": "system"
    },
    {
      "desktop_id": "jetbrains-studio-96659144-7057-4eae-9c0b-b6f36d076d96.desktop",
      "name": "Android Studio Panda 4 2025.3.4 Patch 1",
      "comment": "The official IDE for Android",
      "category": "dev",
      "is_favorite": true,
      "favorite_order": 1,
      "icon_id": "9a1d7c40f2e18b33",
      "source": "local"
    },
    {
      "desktop_id": "telegram-desktop_telegram-desktop.desktop",
      "name": "Telegram",
      "comment": "New era of messaging",
      "category": "internet",
      "is_favorite": true,
      "favorite_order": 2,
      "icon_id": "c72e11a84b90fe02",
      "source": "snap"
    }
  ]
}
```
- `source` values: `"local"` (`~/.local`), `"snap"`, `"flatpak"`, `"system"` (`/usr/share`, `/usr/local/share`).
- `category` values: `"dev"`, `"internet"`, `"system"`, `"utilities"`.
- `icon_id`: 16-hex content hash, or `""` if no icon file was resolved.

#### `AppIconPayload` (`app_get_icon` output)
```json
{
  "icon_id": "4f8a9c12e3b07d55",
  "mime_type": "image/png",
  "data_base64": "iVBORw0KGgoAAAANSUhEUgAA..."
}
```

#### `AppLaunchResultPayload` (`app_launch` output)
```json
{
  "desktop_id": "google-chrome.desktop",
  "name": "Google Chrome",
  "launched": true
}
```

---

## 7. Android Persistence, Caching & Concurrency Design

### 7.1 Room Schema (`UcpDatabase` v1 → v2, currently v3)
Extend `MacroTileEntity` with explicit metadata columns for pinned apps:
```kotlin
@Entity(tableName = "macro_tiles")
data class MacroTileEntity(
  @PrimaryKey val id: String,
  val title: String,
  val subtitle: String,
  val action: String,
  val iconKey: String,
  val position: Int,
  val enabled: Boolean,
  val desktopId: String = "",
  val iconId: String = "",
)
```
- **Non-destructive `MIGRATION_1_2`** (plus subsequent `MIGRATION_2_3` for `web_links`, both registered in `CoreModules.kt`):
  ```sql
  ALTER TABLE macro_tiles ADD COLUMN desktopId TEXT NOT NULL DEFAULT ''
  ALTER TABLE macro_tiles ADD COLUMN iconId TEXT NOT NULL DEFAULT ''
  ```
- **Pinned App Tile Conventions:**
  - `id = "app:${app.desktopId}"`
  - `title = app.name`
  - `subtitle = app.category.displayLabel` (e.g., `"Dev"`, `"Internet"`, `"System"`, `"Utilities"`)
  - `action = "app_launch"`
  - `iconKey = "app_${app.category}"` (drives fallback Material icon: `app_dev` → `Code`, `app_internet` → `Language`, `app_system` → `Settings`, `app_utilities` → `Apps`)
  - `position = max(existingPositions) + 1` (appended to end of Macro Deck)
  - `enabled = true`
  - `desktopId = app.desktopId`
  - `iconId = app.iconId`
- **Metadata Auto-Sync:** Whenever `AppsCatalog` is fetched (`apps_list` / `apps_refresh`), reconcile any existing pinned tiles whose `desktopId` matches a catalog entry so updated app names or changed `iconId` hashes stay current in Room automatically.

### 7.2 Two-Tier Icon Cache & Socket Contention Prevention
Because `UcpTlsClient.sendMacro` serializes frames over `ioMutex`, icon fetching must never starve interactive user commands (`app_launch`, `volume_set`, `media_play_pause`):

1. **Tier 1 (Memory LRU):** `LinkedHashMap<String, ByteArray>` (cap `96` entries) inside `AppsRepositoryImpl`, paired with a `96`-entry decoded `ImageBitmap` `LruCache` (`AppIconBitmapCache`) in `AppsScreen.kt`.
2. **Tier 2 (Disk Cache):** `File(context.cacheDir, "app_icons/$iconId.png")` with simple LRU / max-file cap (`128` files, `128 KB` max file size). Because `icon_id` is content-hashed on path + mtime + size, disk entries never go stale; stale files are pruned when exceeding the cap.
3. **Deduplicated, Cancellable Lazy Network Fetch:**
   - `AppsScreen` only requests `getAppIcon(iconId)` for items currently composed/visible (`LaunchedEffect(app.iconId)`), and `DashboardScreen` requests icons only for pinned app tiles whose PNG is not yet cached on disk/memory.
   - Maintains an in-flight deduplication map (`synchronized(cacheLock)` + `HashMap<String, CompletableDeferred<ByteArray?>>`) and limits concurrent network icon requests (`Semaphore(permits = 1)`) so at most 1 icon request waits on `UcpTlsClient.ioMutex` at any moment, keeping interactive commands (`app_launch`, volume, media) immediately responsive.
   - Cancel pending `AppsScreen` icon-load coroutines automatically when leaving `AppsScreen` or when a search/filter hides those rows.

### 7.3 Domain & Presentation Layer Structure
- **Models (`Models.kt`):**
  - `AppCategory` enum (`ALL`, `FAVORITES`, `DEV`, `INTERNET`, `SYSTEM`, `UTILITIES` — plus protocol key mapping).
  - `DesktopApp(desktopId, name, comment, category, isFavorite, favoriteOrder, iconId, source)`.
  - `AppsCatalogState(available, updatedAt, apps)`.
  - Extend `MacroTile` with `desktopId: String = ""`, `iconId: String = ""`, and helper `val isPinnedApp: Boolean get() = action == "app_launch" && desktopId.isNotBlank()`.
- **Repository (`AppsRepository` / `AppsRepositoryImpl`):**
  - `val appsCatalog: StateFlow<AppsCatalogState>`
  - `suspend fun fetchApps(forceRefresh: Boolean = false): Result<AppsCatalogState>`
  - `suspend fun launchApp(desktopId: String): MacroResult`
  - `suspend fun getAppIcon(iconId: String): ByteArray?`
  - `fun getCachedAppIconSync(iconId: String): ByteArray?` (fast memory hit for smooth Compose scrolling)
  - `fun clearSessionCache()`
- **MacroRepository Additions:**
  - `suspend fun pinAppTile(app: DesktopApp)`
  - `suspend fun unpinAppTile(desktopId: String)`
  - `suspend fun syncPinnedAppMetadata(apps: List<DesktopApp>)`
- **Use Cases (`AppsUseCases.kt`):**
  - `GetAppsUseCase`, `RefreshAppsUseCase`, `LaunchAppUseCase`, `GetAppIconUseCase`, `PinAppTileUseCase`, `UnpinAppTileUseCase`.
- **ViewModel & UI (`presentation/apps/`):**
  - `AppsViewModel.kt`: holds `AppsUiState` (catalog, `searchQuery`, `selectedCategory`, `pinnedDesktopIds`, `launchingDesktopId`, `iconBytesById`, `isLoading`, `isRefreshing`, `errorMessage`, `statusMessage`, `banner: InAppBanner?`).
  - `AppsScreen.kt`: responsive Compose screen following `DisplayScreen.kt` visual language (`ucpAmbientBackdrop`, subtle glass `AppsSearchBar`, simple tonal `AppListItemCard`, `UcpScrollbarOverlay`, `UcpFloatingBannerHost`).

---

## 8. Edge Cases & Error Handling

- **Uninstalled / Renamed Pinned App (e.g., JetBrains Toolbox ID Rotation):**
  - If a pinned tile's `desktop_id` is no longer present on Ubuntu, `app_launch` fails cleanly with `"App not found on Ubuntu — open Apps to re-pin or unpin"` without crashing or disconnecting. The user can unpin it immediately via Pinned Apps `Edit` mode.
- **Malformed or Unreadable `.desktop` Files:**
  - Skip individual broken `.desktop` files gracefully with a debug log rather than failing the entire catalog scan.
- **Missing or Corrupted Icon File / Unsupported Format:**
  - `gdk-pixbuf` load failures log once and return `macro_resp.success = false`; Android caches the negative result in memory for the current session to avoid retry loops and displays the category fallback Material icon cleanly.
- **Locked Ubuntu Session:**
  - `gio launch` still succeeds (or queues window creation in GNOME Shell); return launch confirmation normally and avoid blocking `macro_resp`.
- **Portrait Pinned Apps Drag-to-Reorder Offset:**
  - `PortraitDashboardContent` keeps `headerItemCount = 4` (`VolumeControlCard`, `SystemBentoBlock`, `MediaControlCard`, `PinnedAppsHeader`). Pinned app tiles sit exclusively in `state.pinnedApps`, and `reorderPinnedApps(fromPinnedIndex, toPinnedIndex)` maps indices cleanly back into full Room tile order without disturbing hidden built-in rows.
- **Duplicate Pin Attempts:**
  - Because pinned tile primary key is `id = "app:${app.desktopId}"`, pinning an already-pinned app is idempotent (updates metadata without creating duplicates).
- **Multiple Paired Hosts:**
  - In v1, pinned tiles live in `macro_tiles` globally (same as `Lock Screen` and `Display`). If a user switches to another Ubuntu host where a pinned app is not installed, tapping it returns the clean "not found" error and can be unpinned cleanly.

---

## 9. Verification & Testing Plan

### Automated Tests
1. **Go Unit Tests (`go test ./...`):**
   - `.desktop` parser: ignores `[Desktop Action ...]` sections, parses `Name`/`Comment`/`Exec`/`Icon`/`Categories`/`NoDisplay`/`Hidden`/`Terminal`/`TryExec`/`OnlyShowIn`/`NotShowIn`.
   - Precedence & masking: `~/.local` entry overrides `/usr/share` entry; `NoDisplay=true` override hides lower-precedence system entry.
   - Filtering: excludes `Terminal=true`, `ConsoleOnly`, `NoDisplay=true`, `Hidden=true`, missing `TryExec`, missing/non-executable `Exec` binary (including `env KEY=VAL <bin>` handling), `OnlyShowIn`/`NotShowIn` mismatches (e.g., `KDE`-only / `NotShowIn=GNOME`), and `ubuntu-control-panel.desktop` self-entry, while keeping GUI `TerminalEmulator` (`Terminal=false`).
   - Category classifier: maps Chrome → `internet`, Android Studio & Ptyxis → `dev`, Settings & Resources → `system`, Files & FortiClient → `utilities`.
   - GNOME favorites parser: parses GVariant arrays (`['a.desktop', 'b.desktop']`, `@as []`, empty/error).
   - Security / allowlist: rejects `../etc/passwd`, `/usr/bin/sh`, unknown `desktop_id`, empty `desktop_id`; launches allowlisted `desktop_id` via `gio launch <path>` with `gtk-launch` fallback.
   - Icon resolution & CGO `gdk-pixbuf` rasterization: resolves absolute PNG, themed SVG/PNG, rasterizes a test SVG and PNG to valid `≤ 96×96` PNG bytes, verifies LRU cache & negative handling.
   - Macro dispatcher (`macro.go`): exercises `apps_list`, `apps_refresh`, `app_get_icon`, and `app_launch`.
2. **Android Unit Tests (`./gradlew testDebugUnitTest`):**
   - `UcpProtocolTest`: JSON parsing for `AppsCatalogDto`, `AppIconDto`, `AppLaunchResultDto`, and serialization of `AppGetIconParamsDto` / `AppLaunchParamsDto`.
   - `AppsViewModelTest`: search filtering, category chips (`All`, `Favorites`, `Dev`, `Internet`, `System`, `Utilities`), favorites-first ordering, pin/unpin state toggle, and launch feedback.
   - `RepositoryImplsTest` / Room migration logic: `slot-custom` → `slot-apps` upgrade, pin/unpin persistence, idempotency, and built-in tile deletion protection.

### Manual End-to-End Verification (Target Ubuntu + Android Device)
1. Rebuild & restart Ubuntu host (`./scripts/build.sh && ./scripts/restart.sh`) and install Android debug APK (`./gradlew assembleDebug`).
2. Verify Dashboard `PinnedAppsHeader` displays **`All Apps`** (preserving existing `saved_hosts` and pinned tiles).
3. Tap **`All Apps`** → verify `AppsScreen` loads usable GUI apps with **`GNOME FAVORITES`** prioritized at the top and native PNG/SVG icons rendered crisply (including Android Studio SVG and Telegram Snap PNG).
4. Test search (`"studio"`, `"chrome"`, `"term"`) and category chips (`Favorites`, `Dev`, `Internet`, `System`, `Utilities`); verify CLI/terminal apps (`Vim`, `TeXInfo`), non-GNOME entries (`Input Method`, `IBus Preferences`), and UCP itself are excluded.
5. Tap **Google Chrome**, **Android Studio**, and **Telegram** → verify each launches/focuses cleanly on GNOME Wayland with `< 200ms` UI feedback.
6. Pin 2–3 apps from `AppsScreen`, navigate back to Dashboard → verify pinned tiles appear in `PINNED APPS` with native icons, support 1-tap launch, survive app restart via disk icon cache, and reorder cleanly via long-press drag in both Portrait and Landscape layouts.
7. Tap **`Edit`** in `PinnedAppsHeader` → verify quick-unpin (`×`) removes a pinned app tile cleanly.

---

## 10. Acceptance Criteria

- [x] Ubuntu host discovers only usable, launchable GUI `.desktop` apps across `~/.local`, Snap, Flatpak, and system XDG directories, reads GNOME Dock favorites, and excludes `NoDisplay=true`, `Hidden=true`, `Terminal=true`, `ConsoleOnly`, non-GNOME `OnlyShowIn`/`NotShowIn`, missing `TryExec`/`Exec` binaries, and `ubuntu-control-panel.desktop` itself.
- [x] Host resolves PNG and SVG icons (including active GNOME icon theme & `~/.local/share/icons`) and rasterizes them to `96×96` PNG via `gdk-pixbuf-2.0` on `app_get_icon`, with LRU caching and size capping.
- [x] `app_launch` strictly enforces catalog `desktop_id` allowlisting and launches applications cleanly on GNOME Wayland via `gio launch` (fallback `gtk-launch`) without blocking `macro_resp`.
- [x] `docs/android-server-protocol.md` is updated with `apps_list`, `apps_refresh`, `app_get_icon`, and `app_launch` contracts.
- [x] Android Dashboard migrates `slot-custom` → `slot-apps` via non-destructive Room `MIGRATION_1_2` (preserving `saved_hosts` and tile ordering) and opens `AppsScreen` via the persistent `All Apps` header pill & empty-state card.
- [x] `AppsScreen` supports search, category chips (`All`, `Favorites`, `Dev`, `Internet`, `System`, `Utilities`), GNOME Favorites prioritization, 1-tap launch, refresh, and Pin/Unpin.
- [x] Pinned apps appear in the Dashboard `PINNED APPS` deck with cached native icons (memory + disk) and fallback Material icons, support drag-and-drop reorder, and can be unpinned via `AppsScreen` or `PinnedAppsHeader` `Edit` mode.
- [x] Go unit tests (`go test ./...`), host build (`./scripts/build.sh`), and Android unit tests + APK build (`./gradlew testDebugUnitTest assembleDebug`) all pass.
