# WEB_LINKS_SPEC.md

> **Status: Implemented** — Integrated with the redesigned Bento Dashboard via a dedicated **`Web`** pill beside **`All Apps`** in `PinnedAppsHeader` (Portrait & Landscape), styled with `ucpAmbientBackdrop`, selective `ucpGlassSurface`, Soft Blue `UcpColors`, and `UcpScrollbarOverlay`.

## 1. Overview

Add a **Web Links & Chrome Profile Launcher** feature to Ubuntu Control Panel so users can organize and launch websites (e.g., YouTube, Facebook, X, Instagram, GitHub, ChatGPT, Gemini, Gmail) from **one dedicated Macro Deck tile (`Web`)** into a chosen **Google Chrome profile** and **window mode** on Ubuntu.

Architecture:
- **Ubuntu Host (Go):** Allowlisted `WebController` (`internal/service/web.go` + `web_chrome.go`) wired into `macro.go` (`web_profiles_get`, `web_open_url`). Reads Google Chrome profiles from `~/.config/google-chrome/Local State` (`profile.info_cache`), strictly validates `http://`/`https://` URLs, profile directories, and open modes, and launches `google-chrome` detached (with `xdg-open` fallback if Chrome is unavailable).
- **Android Client (Jetpack Compose):**
  1. Adds **1 dedicated tile (`slot-web`, `"Web"`)** to the Macro Deck alongside `Display` and `Apps`.
  2. Navigates to a full sub-screen **`WebLinksScreen`** (`WebLinksRoute`) backed by **Room DB** (`web_links` table, seeded with curated presets + full Add/Edit/Delete/Reorder CRUD) and **DataStore** (persisting the active Chrome profile switcher & last open mode).
  3. Features a **Header Chrome Profile Switcher**, **Search + Category Filter** (`All`, `Social`, `Video`, `Work`, `AI`), **Brand-Color Monogram Icons** (zero internet dependency on the phone), and a **Launch Confirmation Bottom Sheet** shown on every link tap to confirm or override the target **Chrome Profile** and **Open Mode** (`New Tab`, `New Window`, `Incognito`, `App Window`).

---

## 2. Scope

### Included in v1
- **Macro Deck Entry:** Single built-in tile `"Web"` (`id = "slot-web"`, `action = "open_web"`, `iconKey = "web"`) seeded in `UcpDatabase.DEFAULT_TILES` and inserted automatically into existing databases via `ensureDefaultTiles()`.
- **Full Sub-screen (`WebLinksScreen`):**
  - Top bar with Back navigation, `"Web Links"` title + subtitle (e.g., `"8 links · Work"`), **Refresh Profiles** button, and **`+ Add`** button.
  - **Chrome Profile Switcher** in the header (populated via `web_profiles_get`, persisted in `AppPreferencesDataSource`).
  - **Search bar** + **Category filter chips** (`All`, `Social`, `Video`, `Work`, `AI`).
  - **Link cards/tiles** displaying a brand-color monogram badge, title, clean host/domain subtitle, category tag, and overflow/long-press actions for **Edit** and **Delete**.
  - **Pre-seeded default presets** (seeded once when `web_links` is empty):
    1. `YouTube` (`https://www.youtube.com`, `Video`, `#FF0000`, `YT`)
    2. `Facebook` (`https://www.facebook.com`, `Social`, `#1877F2`, `FB`)
    3. `X` (`https://x.com`, `Social`, `#111827`, `X`)
    4. `Instagram` (`https://www.instagram.com`, `Social`, `#E1306C`, `IG`)
    5. `GitHub` (`https://github.com`, `Work`, `#334155`, `GH`)
    6. `ChatGPT` (`https://chatgpt.com`, `AI`, `#10A37F`, `CG`)
    7. `Gemini` (`https://gemini.google.com`, `AI`, `#4285F4`, `GM`)
    8. `Gmail` (`https://mail.google.com`, `Work`, `#EA4335`, `ML`)
- **Mandatory Launch Sheet on Link Tap:**
  - Tapping any link opens a compact **Launch Bottom Sheet** pre-selected to:
    - **Profile:** Active profile from Header Profile Switcher (or default fallback if unavailable).
    - **Open Mode:** Last used open mode (`New Tab` by default).
  - User can switch **Profile** (`Default`, `Profile 1`, `Profile 2`, … or `System Default Browser`) and **Open Mode** (`New Tab`, `New Window`, `Incognito`, `App Window`) in one tap before pressing **Open**.
- **Add / Edit / Delete Link Flow:**
  - Modal sheet/dialog with `Title`, `URL` (auto-prefixes `https://` if scheme omitted, validates `http://` or `https://`), `Category` (`Social`, `Video`, `Work`, `AI`, `Other`), and optional accent color / monogram override.

### Explicitly Out of Scope (Deferred to v2+)
- Multi-browser profile discovery (Firefox, Brave, Chromium, Vivaldi).
- Live favicon downloading from the internet (v1 uses zero-latency brand-color monogram badges).
- Batch `"Open All"` / multi-tab bundle launch from a single tap.
- Pinning individual website links directly onto the main Macro Deck grid.
- Importing bookmarks from Ubuntu's Chrome `Bookmarks` file.

---

## 3. Ubuntu Host Specification (`Go`)

### 3.1 Protocol Actions (`docs/android-server-protocol.md` & `internal/service/macro.go`)
Add two allowlisted `macro_cmd` actions (no arbitrary shell execution):

1. **`web_profiles_get`** (no required params)
   - Returns JSON in `macro_resp.output`:
     ```json
     {
       "chrome_available": true,
       "default_browser_fallback": true,
       "profiles": [
         {
           "profile_dir": "Default",
           "name": "Personal",
           "gaia_name": "Ardinal",
           "user_name": "ardinal@gmail.com",
           "is_last_used": true
         },
         {
           "profile_dir": "Profile 1",
           "name": "Work",
           "gaia_name": "",
           "user_name": "work@company.com",
           "is_last_used": false
         }
       ]
     }
     ```
   - Reads `~/.config/google-chrome/Local State`:
     - Parses `profile.info_cache` (map of `profile_dir -> { name, gaia_name, user_name }`) and `profile.last_used`.
     - Sorts profiles deterministically: `"Default"` first, then `"Profile N"` numerically/lexicographically.
     - If `Local State` is missing or unreadable while `google-chrome` binary exists, returns `chrome_available: true` with an empty `profiles` list (allowing `Default` / `xdg-open` fallback).

2. **`web_open_url`**
   - Params:
     ```json
     {
       "url": "https://www.youtube.com",
       "profile_dir": "Profile 1",
       "open_mode": "new_tab"
     }
     ```
   - `open_mode` allowlist: `"new_tab"` (default if empty), `"new_window"`, `"incognito"`, `"app"`.
   - Returns JSON/status summary in `macro_resp.output`, e.g.:
     ```json
     {"opened":true,"browser":"google-chrome","profile_dir":"Profile 1","open_mode":"new_tab"}
     ```

### 3.2 Security & Validation (`internal/service/web.go` & `web_chrome.go`)
- **URL validation (`validateWebURL`):**
  - Trim spaces, reject empty string, reject length `> 2048`, reject control characters (`< 0x20` or `0x7f`) and embedded whitespace/newlines.
  - Parse via `net/url.Parse`: scheme (lowercased) MUST be `"http"` or `"https"`, and `u.Host` MUST be non-empty. Never allow `file://`, `javascript:`, `chrome://`, `data:`, or bare shell arguments.
- **Open Mode validation:**
  - Reject any value outside `{"", "new_tab", "new_window", "incognito", "app"}`.
- **Profile Directory validation:**
  - If `profile_dir != ""`: must match a profile discovered in `Local State` OR match strict safe directory pattern `^(Default|Profile [0-9]{1,4})$`. Rejects path separators (`/`, `\`, `..`) and leading `-` (prevents CLI flag injection).
- **Process Launch Mapping:**
  - Uses `exec.Command` with explicit argument slice (never `sh -c`) and detached `Setsid: true` via `startDetachedCommandWithWait` (reused from `apps_xdg.go` / shared helper):
    - When `google-chrome` is available and `profile_dir != ""` (or `open_mode != "new_tab"`):
      - `new_tab`: `google-chrome [--profile-directory=<dir>] -- <url>`
      - `new_window`: `google-chrome [--profile-directory=<dir>] --new-window -- <url>`
      - `incognito`: `google-chrome [--profile-directory=<dir>] --incognito -- <url>`
      - `app`: `google-chrome [--profile-directory=<dir>] --app=<url>`
    - Fallback when `google-chrome` is unavailable or `profile_dir == "" && open_mode == "new_tab"`:
      - `xdg-open <url>` (with `gio open <url>` fallback).

---

## 4. Android Client Specification

### 4.1 Persistence: Room DB (`UcpDatabase.kt` v2 → v3) & DataStore (`AppPreferencesDataSource.kt`)
- **Room Database (`version = 3`):**
  - Add `WebLinkEntity` (`@Entity(tableName = "web_links")`):
    - `@PrimaryKey val id: String` (UUID or preset slug like `"preset-youtube"`)
    - `val title: String`
    - `val url: String`
    - `val category: String` (`"Social"`, `"Video"`, `"Work"`, `"AI"`, `"Other"`)
    - `val badgeText: String` (1–2 uppercase chars, e.g., `"YT"`)
    - `val badgeColorHex: Long` (ARGB color, e.g., `0xFFFF0000`)
    - `val position: Int`
    - `val createdAtMs: Long`
  - Add `WebLinkDao`: `observeAll()`, `count()`, `maxPosition()`, `upsert()`, `upsertAll()`, `deleteById()`, `updateOrder()`.
  - Add `MIGRATION_2_3` creating `web_links` table cleanly without affecting `saved_hosts` or `macro_tiles`, and register it in `CoreModules.kt`.
  - Add `WEB_TILE_ID = "slot-web"` and `ACTION_OPEN_WEB = "open_web"` to `UcpDatabase`, include it in `DEFAULT_TILES`, and insert it in `MacroRepositoryImpl.ensureDefaultTiles()` if absent on upgraded installs.
  - Seed default presets once (via a DataStore flag `KEY_WEB_LINKS_SEEDED` or on initial empty check — using a DataStore seeded flag ensures that if a user intentionally deletes all presets, they are not re-seeded on next launch).
- **DataStore (`AppPreferencesDataSource.kt` & `AppPreferences`):**
  - `KEY_SELECTED_CHROME_PROFILE` (`String`, default `""` → auto-picks `is_last_used` / first detected profile when profiles load).
  - `KEY_LAST_WEB_OPEN_MODE` (`String`, default `"new_tab"`).

### 4.2 Domain, Protocol & Repository Layer
- **Domain models (`domain/model/Models.kt`):**
  - `enum class WebCategory(val label: String)` (`ALL`, `SOCIAL`, `VIDEO`, `WORK`, `AI`, `OTHER`)
  - `enum class WebOpenMode(val wireValue: String, val label: String)` (`NEW_TAB("new_tab", "New Tab")`, `NEW_WINDOW("new_window", "New Window")`, `INCOGNITO("incognito", "Incognito")`, `APP("app", "App Window")`)
  - `data class WebLink(...)`
  - `data class ChromeProfile(val profileDir: String, val name: String, val userName: String, val isLastUsed: Boolean)`
  - `data class WebProfilesCatalog(val chromeAvailable: Boolean, val profiles: List<ChromeProfile>, val synced: Boolean)`
- **Repository (`WebLinksRepository` + `WebLinksRepositoryImpl`):**
  - `observeWebLinks(): Flow<List<WebLink>>`
  - `ensurePresetWebLinks()`
  - `upsertWebLink(link)` / `deleteWebLink(id)` / `reorderWebLinks(orderedIds)`
  - `fetchChromeProfiles(): Result<WebProfilesCatalog>` (calls `sendMacro("web_profiles_get")`, caches in `StateFlow<WebProfilesCatalog>`)
  - `openWebLink(url: String, profileDir: String, openMode: WebOpenMode): MacroResult` (calls `sendMacro("web_open_url", params)`)

### 4.3 Navigation & UI (`UcpNavHost.kt`, `DashboardScreen.kt`, `WebLinksScreen.kt`)
- **Navigation (`UcpNavHost.kt`):**
  - Add `@Serializable data object WebLinksRoute` and include it in the disconnected/error auto-redirect check alongside `DashboardRoute`, `DisplayRoute`, `AppsRoute`, and `AudioRoute`.
  - In `DashboardScreen.kt`, handle `tile.action == UcpDatabase.ACTION_OPEN_WEB || tile.id == UcpDatabase.WEB_TILE_ID` → `onOpenWebLinks()`.
  - Add `"web"` icon mapping in `MacroKeyTile` (`Icons.Rounded.Language` or `Icons.Rounded.Public`) and dynamic subtitle in `DashboardViewModel` (e.g., `"8 links · Work"`).
- **`WebLinksScreen.kt`:**
  1. **Top Bar:** Back button, `"Web Links"` + subtitle (`"<N> links · <Active Profile>"`), Refresh Profiles icon button, `+ Add` pill button.
  2. **Header Chrome Profile Switcher Card/Row:**
     - Shows detected Chrome profiles as selectable pills (e.g., `Personal`, `Work`, `Profile 3`), highlighting the active profile persisted in DataStore.
     - Displays a compact fallback notice if Chrome profiles are unavailable on Ubuntu (falls back to Default Browser).
  3. **Search + Category Chips:**
     - Search text field (`Filter links by name or URL...`) + horizontal category chips (`All`, `Social`, `Video`, `Work`, `AI`, `Other`).
  4. **Links Grid / List:**
     - 2-column responsive grid (3-column in wide landscape) of cards with:
       - Brand-color monogram circle/rounded badge (`YT`, `FB`, `X`, etc.)
       - Title + clean domain subtitle (`youtube.com`) + category pill
       - Trailing `MoreVert` menu (`Edit`, `Delete`)
  5. **Launch Confirmation Bottom Sheet (`ModalBottomSheet`, triggered on every link tap):**
     - Link header (monogram badge + title + URL).
     - **Chrome Profile selector chips** (pre-selected to the Header Switcher's active profile, plus `"Default Browser"` fallback chip).
     - **Open Mode selector chips** (`New Tab`, `New Window`, `Incognito`, `App Window` — pre-selected to DataStore's `lastWebOpenMode`).
     - Primary **`Open in Chrome`** CTA button (updates DataStore `lastWebOpenMode` and optionally remembers chosen profile if user toggles or switches, sends `web_open_url`, shows brief feedback banner/snackbar on success or error).
  6. **Add / Edit Link Sheet:**
     - Fields: `Title`, `URL` (validates & normalizes `https://`), `Category` chips, `Badge Color` swatches + auto-derived 2-letter monogram preview.

---

## 5. Verification Plan

- **Go Host (`internal/service/web_test.go`):**
  - `Local State` JSON parsing & deterministic sorting (`Default`, `Profile 1`, `Profile 2`), missing/corrupt file fallback.
  - Strict URL validation (allows `http://` & `https://`; rejects `file://`, `javascript:`, empty host, whitespace/newlines, oversized URLs).
  - Strict `profile_dir` & `open_mode` validation (rejects flag injection like `--foo` or `../`, verifies exact CLI args per mode `new_tab` / `new_window` / `incognito` / `app`, verifies `xdg-open` fallback).
  - Integration with `executeMacroWithServices` (`web_profiles_get`, `web_open_url`).
- **Android Client:**
  - Unit tests for `MIGRATION_2_3`, URL normalization/validation, `WebLinksViewModel` (category/search filtering, switcher persistence, launch sheet pre-selection, CRUD).
  - Full QA gate: `go vet ./... && go test -race -count=1 ./...`, `./scripts/package.sh`, and `cd android && ./gradlew testDebugUnitTest assembleDebug assembleRelease --no-daemon`.
