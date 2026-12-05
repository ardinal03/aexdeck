# WEB_LINKS_REDESIGN_SPEC.md

> **Status: Implemented (Part 1 — Web Links Screen Redesign)** — Visual & UX redesign of `WebLinksScreen` (WebLink item cards, Chrome Profile Switcher, Top Bar, Search/Category strip, and Launch/Editor Bottom Sheets), aligned with the Soft Blue Subtle Glass & Bento anatomy established in `docs/dashboard-redesign-spec.md`.

---

## 1. Overview & Motivation

Redesign `WebLinksScreen` (`android/app/src/main/java/com/ucp/client/presentation/web/WebLinksScreen.kt`) so its visual polish, layout rhythm, and tactile feel match the redesigned `DashboardScreen`, `AppsScreen`, `DisplayScreen`, and `AudioScreen` while keeping 100% offline LAN operation (zero phone internet dependency).

### Current Pain Points (Codebase Audit)
1. **Plain, Generic WebLink Cards (`WebLinkCard` & `WebMonogramBadge`):**
   - Each card uses a flat `SlateSurface` box with a flat 2-letter monogram square (`YT`, `FB`, `IG`, `GH`, etc.) and no brand depth, gradient lighting, or press animation.
   - Six competing micro-elements are packed into a narrow 2-column card (monogram, `MoreVert`, title, domain, pill-boxed category tag, and a redundant `OpenInNew` icon), creating visual clutter.
2. **Uneven ("Singkang") Chrome Profile Switcher (`ChromeProfileSwitcherCard` & `ProfilePill`):**
   - `ProfilePill` has no fixed height and renders `sublabel` conditionally (`profile.userName.takeIf { ... }`).
   - Signed-in Chrome profiles with an email render as **2 lines**, whereas `"Default Browser"` (`sublabel = null`) and any local Chrome profile without a Google account render as **1 line**, producing noticeably mismatched card heights in the same `LazyRow`.
3. **Top Bar & Rhythm Drift vs. Other Sub-Screens:**
   - `WebLinksTopBar` uses `titleMedium` (`16.sp`), `16.dp` horizontal padding, and `36.dp` / `11.dp`-radius buttons, whereas `AppsTopBar`, `DisplayTopBar`, and `AudioTopBar` all standardize on `headlineSmall` (`22.sp`), `18.dp` horizontal padding, and `38.dp` / `12.dp`-radius `SlateBorder` controls.
4. **Bottom Sheet Visual Consistency:**
   - Launch and Add/Edit bottom sheets still render the flat `WebMonogramBadge` and uneven profile chip styling instead of sharing the upgraded brand icon system and uniform profile visual language.

---

## 2. Design Goals & Visual Alignment

All changes strictly follow the shared UCP visual system (`Theme.kt`, `UcpGlassVisuals.kt`, `UcpScrollbars.kt`, `docs/dashboard-redesign-spec.md`):

- **Backdrop:** Retain `Modifier.ucpAmbientBackdrop()` (cool dark slate `#0D1017` + cached radial soft-blue ambient glows).
- **Selective Glass vs. Tonal Hierarchy:**
  - **Subtle Glass (`ucpGlassSurface`):** `ChromeProfileSwitcherCard`, `WebLinksSearchBar`.
  - **Layered Tonal + Brand Ambient Accent:** `WebLinkCard` tiles (clean `SlateSurface` base with a restrained radial/linear brand-color glow in the top-left corner so cards feel alive without turning the grid into noisy glass-on-glass).
  - **Simple Tonal:** Top bar action buttons, category filter chips, bottom sheet option pills, empty state card.
- **100% Offline Brand Identity:** Zero network/favicon fetches from the phone; popular websites render crisp built-in offline vector/Canvas brand glyphs, while custom URLs fall back to an elevated gradient monogram badge.
- **Cross-Screen Anatomy Parity:** Match Top Bar height/typography, `18.dp` horizontal screen gutters, `12.dp` spacing rhythm, spring press scale animation (`animateFloatAsState` with `spring()`), and `UcpScrollbarOverlay(gridState)`.

---

## 3. Detailed Component Specification

### 3.1 Top Bar (`WebLinksTopBar`)
Aligned directly with `AppsTopBar`, `DisplayTopBar`, and `AudioTopBar`:
- **Container:** `fillMaxWidth().statusBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp)`, `horizontalArrangement = Arrangement.spacedBy(12.dp)`, `verticalAlignment = Alignment.CenterVertically`.
- **Leading Back Button:** `38.dp` squircle (`RoundedCornerShape(12.dp)`), `UcpColors.SlateSurface`, `1.dp UcpColors.SlateBorder`, `Icons.AutoMirrored.Rounded.ArrowBack` (`20.dp`, `TextPrimary`).
- **Title Block (`Modifier.weight(1f)`):**
  - Title: `"Web Links"` in `MaterialTheme.typography.headlineSmall`, `UcpColors.TextPrimary`, 1-line ellipsis.
  - Subtitle: `"$linkCount link(s) · $activeProfileLabel"` in `MaterialTheme.typography.labelSmall`, `UcpColors.TextMuted`, 1-line ellipsis (consistent with `AppsTopBar` / `AudioTopBar`).
- **Trailing Actions:**
  - **Refresh Profiles Button:** `38.dp` squircle (`12.dp` radius, `SlateSurface`, `1.dp SlateBorder`), shows `18.dp` `CircularProgressIndicator` (`UbuntuCoral`) while `isRefreshingProfiles` or `Icons.Rounded.Refresh` (`19.dp`, `TextPrimary`).
  - **Add Button (`+ Add`):** Matches `height(38.dp)` and `RoundedCornerShape(12.dp)` so every Top Bar control shares identical vertical alignment; soft accent surface (`AccentBlue.copy(alpha = 0.20f)`) + `1.dp AccentBlue.copy(alpha = 0.55f)` border + `Icons.Rounded.Add` (`16.dp`, `AccentSky`) + `"Add"` (`labelMedium` SemiBold, `TextPrimary`).

---

### 3.2 Chrome Profile Switcher (`ChromeProfileSwitcherCard` & `UniformChromeProfileCard`)
Resolves the uneven card height ("singkang") bug permanently and elevates the switcher into a clean focal card:

- **Outer Card:** `ucpGlassSurface(shape = RoundedCornerShape(20.dp), surfaceAlpha = 0.70f)`, padding `horizontal = 14.dp, vertical = 12.dp`.
- **Header Row:**
  - Left: `Icons.Rounded.Person` (`15.dp`, `AccentSky`) + `"CHROME PROFILE"` (`labelSmall` SemiBold, `letterSpacing = 0.7.sp`, `TextMuted`).
  - Right: Compact status readout (`"Syncing…"`, `"${count} detected"`, `"Fallback browser"`, etc.) in `labelSmall`, `UbuntuMonoFontFamily`, `TextSecondary`.
- **Profile Strip (`LazyRow`):**
  - `horizontalArrangement = Arrangement.spacedBy(10.dp)`, `verticalAlignment = Alignment.CenterVertically`.
- **Uniform Profile Card (`UniformChromeProfileCard`):**
  - **Fixed Uniform Height:** `height(56.dp)` on **every** profile item — including signed-in Chrome profiles, local Chrome profiles without email, and `"Default Browser"`.
  - **Bounded Proportional Width:** `widthIn(min = 132.dp, max = 204.dp)` so short labels stay balanced and long emails truncate cleanly with `TextOverflow.Ellipsis`.
  - **Surface & Active State:**
    - Selected: `AccentBlue.copy(alpha = 0.18f)` fill + `1.2.dp` `AccentBlue.copy(alpha = 0.72f)` border.
    - Unselected: `SlateBg.copy(alpha = 0.72f)` fill + `1.dp` `Color.White.copy(alpha = 0.07f)` border.
    - Corner radius: `RoundedCornerShape(14.dp)`.
    - Subtle spring press scale (`0.97f` when pressed).
  - **Leading Avatar (`32.dp` Circle):**
    - **Chrome Profile:** Circular avatar tinted with a deterministic soft palette accent derived from `profileDir` / `displayLabel`, showing 1–2 uppercase initials (e.g., `"A"`, `"W"`), with a crisp `EmeraldConnected` active dot badge (`8.dp` with dark cutout border) anchored at bottom-end when selected.
    - **Default Browser:** Circular avatar (`SlateSurfaceHigh`) with `Icons.Rounded.Language` (`16.dp`, `AccentSky` when selected / `TextSecondary` otherwise), plus the same `EmeraldConnected` active dot badge when selected.
  - **Guaranteed 2-Line Text Column (`verticalArrangement = Arrangement.Center`):**
    - **Line 1 (Primary):** `profile.displayLabel` or `"Default Browser"` (`labelMedium`, `SemiBold` when selected else `Medium`, `TextPrimary` / `TextSecondary`, `maxLines = 1`, `Ellipsis`).
    - **Line 2 (Secondary — Always Rendered):**
      - If `profile.userName` is non-blank and distinct from `displayLabel` → `profile.userName` (e.g., `ardinal@gmail.com`).
      - Else for Chrome profiles → `"Local profile"` (or `profile.profileDir` if helpful, e.g., `"Local · Default"` / `"Local profile"`).
      - For `"Default Browser"` → `"System default"`.
      - Styled in `labelSmall.copy(fontSize = 10.5.sp, lineHeight = 13.sp)`, `TextMuted`, `maxLines = 1`, `Ellipsis`.

---

### 3.3 Search Bar & Category Filter Strip
- **Search Bar (`WebLinksSearchBar`):**
  - Matches `AppsSearchBar` (`ucpGlassSurface(shape = RoundedCornerShape(14.dp), surfaceAlpha = 0.72f)`, `padding(horizontal = 12.dp, vertical = 10.dp)`).
  - Trailing circular clear button (`24.dp`, `SlateBg` circle + `14.dp` `Close` icon) matching `AppsSearchBar`.
- **Category Filter Chips (`WebCategoryFilterRow`):**
  - Consistent horizontal chip strip (`All`, `Social`, `Video`, `Work`, `AI`, `Other`) with live monospace counts.
  - Active chip: `AccentBlue.copy(alpha = 0.20f)` + `AccentBlue.copy(alpha = 0.65f)` border + `TextPrimary` label + `AccentSky` count.
  - Inactive chip: `SlateSurface` + `Color.White.copy(alpha = 0.06f)` border + `TextSecondary` label + `TextMuted` count.

---

### 3.4 WebLink Item Card (`WebLinkCard` — 2-Column Ambient Brand Card)
Responsive grid remains **2 columns** in Portrait (`Compact` & portrait tablets) and **3 columns** in wide Landscape (`windowWidthSizeClass != Compact && maxWidth > maxHeight`), with `12.dp` spacing.

- **Card Geometry & Surface:**
  - `RoundedCornerShape(20.dp)`, uniform visual height (`height(142.dp)` or `heightIn(min = 138.dp)` so adjacent cards in the same row always align cleanly).
  - **Spring Micro-Interaction:** `animateFloatAsState` (`scale = 1.04f` when `isDragging`, `0.96f` when pressed, `1f` idle).
  - **Ambient Brand Glow Layer:** Base `UcpColors.SlateSurface` overlaid with a restrained radial/diagonal gradient from `brandColor.copy(alpha = 0.16f)` at top-left fading smoothly to `Color.Transparent` by ~58% across the card, giving every link subtle brand character while preserving dark-mode contrast and legibility.
  - **Border:**
    - Dragging: `1.5.dp` `UcpColors.AccentSky`.
    - Idle: `1.dp` diagonal rim gradient (`brandColor.copy(alpha = 0.26f)` at top-left → `Color.White.copy(alpha = 0.06f)` at bottom-right).
- **Clean Hero-Badge Card Anatomy (3 vertical zones, `padding(14.dp)`):**
  1. **Top Row (Hero Badge + Subtle Overflow):**
     - Left: `WebBrandBadge(link = link, size = 42.dp)` (offline brand vector or gradient monogram).
     - Right: Subtle `28.dp` touch target (`RoundedCornerShape(9.dp)`, `Color.White.copy(alpha = 0.04f)` subtle fill) with `Icons.Rounded.MoreVert` (`16.dp`, `TextMuted`) opening `DropdownMenu` (`Edit`, `Delete`).
  2. **Middle Block (Identity):**
     - Title: `link.title`, `MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)`, `UcpColors.TextPrimary`, `maxLines = 1`, `Ellipsis`.
     - Host: `link.displayHost`, `MaterialTheme.typography.labelSmall`, `UbuntuMonoFontFamily`, `UcpColors.TextSecondary`, `maxLines = 1`, `Ellipsis`.
  3. **Bottom Strip (Minimalist Category Indicator — No Redundant `OpenInNew`):**
     - Compact horizontal row (`spacedBy(6.dp)`, `Alignment.CenterVertically`):
       - `6.dp` colored category indicator dot (semantic tint per `WebCategory`: Video = coral/red, Social = sky/blue, Work = indigo/slate-blue, AI = emerald/teal, Other = muted lavender/slate).
       - Category label (`link.category.label`) in `labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium)`, `UcpColors.TextMuted`.
- **Interactions (Preserved):**
  - Tap card → `openLaunchSheet(link)` with haptic feedback.
  - Long-press drag → `ReorderableItem` drag-to-reorder when `state.canReorder` is true (`ALL` category, empty search, `links.size > 1`).

---

### 3.5 Offline Brand Vector + Gradient Monogram System (`WebBrandIcons.kt`)
Create a dedicated, testable helper file `android/app/src/main/java/com/ucp/client/presentation/web/WebBrandIcons.kt`:

- **Domain Matcher (`resolveWebBrandKey(url: String, title: String): WebBrandKey?`):**
  - Normalizes host (`www.`, `m.`, `mobile.` stripped, lowercase) and matches known domains (including subdomains like `music.youtube.com`, `mail.google.com`, `drive.google.com`, `gemini.google.com`, `x.com` / `twitter.com`, `chat.openai.com` / `chatgpt.com`, etc.).
  - **Built-in Offline Brand Glyphs (Custom Compose `Canvas` / Vector Drawings — crisp at any DPI, zero internet):**
    - **Presets (8):** `YouTube` (play triangle badge), `Facebook` (`f` glyph), `X` (crisp intersecting X strokes), `Instagram` (rounded camera outline + lens + dot), `GitHub` (clean octo/git-branch emblem or silhouette mark), `ChatGPT` (interlocking hexagonal knot mark), `Gemini` (4-point concave sparkle star), `Gmail` (envelope M fold mark).
    - **Popular Bonus Sites:** `WhatsApp`, `LinkedIn`, `Reddit`, `Discord`, `Spotify`, `Notion`, `Figma`, `Netflix`, `Twitch`, `Claude`, `Google Drive`, `Google`.
- **Badge Container (`WebBrandBadge`):**
  - Rounded squircle (`RoundedCornerShape(13.dp)` for `42.dp` card badge, scaled proportionally for `46.dp` / `44.dp` sheet badges).
  - Rich diagonal gradient background derived from `badgeColorHex` (brightened top-left highlight → true brand color → subtly deepened bottom-right), plus `1.dp` subtle inner specular rim (`Color.White.copy(alpha = 0.22f)` → `Color.White.copy(alpha = 0.05f)`).
  - Renders the crisp white (or high-contrast) offline vector glyph when matched; otherwise renders the polished 1–2 char monogram (`resolvedBadgeText`) with refined letter spacing and balanced visual weight.
  - Note: If the user explicitly edits a custom monogram on a non-preset link, or picks a custom color swatch, the badge reflects their chosen `badgeColorHex` cleanly.

---

### 3.6 Launch Sheet & Add/Edit Sheet Polish
- **Launch Confirmation Bottom Sheet (`WebLinkLaunchSheetContent`):**
  - Reuses `WebBrandBadge(size = 48.dp)` in the sheet header alongside title + monospace URL.
  - **Chrome Profile Section:** Uses uniform, clean selectable pills (`height(44.dp)` or uniform 2-line mini-cards with leading avatar/globe icon and consistent height so `"Default Browser"` aligns evenly here too).
  - **Open Mode Section:** Crisp 2x2 grid or balanced `FlowRow` chips (`New Tab`, `New Window`, `Incognito`, `App Window`) with uniform height and active highlight.
  - **Primary CTA:** Full-width `48.dp` rounded button (`RoundedCornerShape(14.dp)`), preserving `"Open in Default Browser"` vs `"Open in Chrome"` dynamic labeling.
- **Add / Edit Link Sheet (`WebLinkEditorSheetContent`):**
  - Header live-previews `WebBrandBadge` reactively as the user types `Title`, `URL`, `Monogram`, or picks a `Badge Color` swatch (e.g., typing `https://spotify.com` immediately previews the Spotify offline vector!).
  - Adds a subtle helper caption when a built-in brand icon is auto-detected from the URL (e.g., `"Brand icon matched · Monogram used as fallback"`).
  - Clean spacing, consistent `RoundedCornerShape(13.dp)` inputs, and balanced `Cancel` / `Add Link` (`Save Changes`) CTA row.

---

## 4. File Impact Summary

### New Files
- `android/app/src/main/java/com/ucp/client/presentation/web/WebBrandIcons.kt` — Offline domain-to-brand resolver (`WebBrandKey`, `resolveWebBrandKey`), custom Compose `Canvas` brand glyphs, category dot color helper, and reusable `WebBrandBadge`.
- `android/app/src/test/java/com/ucp/client/presentation/web/WebBrandIconsTest.kt` — Pure JVM unit tests for domain normalization, brand detection (presets + subdomains + bonus domains + unknown URLs), and profile sublabel / initials resolution helpers.

### Modified Files
- `android/app/src/main/java/com/ucp/client/presentation/web/WebLinksScreen.kt` — Redesign `WebLinksTopBar`, `ChromeProfileSwitcherCard` + `UniformChromeProfileCard`, `WebLinksSearchBar`, `WebCategoryFilterRow`, `WebLinkCard`, `WebLinkLaunchSheetContent`, and `WebLinkEditorSheetContent`.
- `docs/web-links-spec.md` — Update UI section summary once implementation lands.

### Unchanged Layers
- **Go Host (`internal/service/web.go`, `web_chrome.go`):** No backend or protocol changes required.
- **Room DB & DataStore (`UcpDatabase.kt`, `AppPreferencesDataSource.kt`):** No schema migration required.
- **ViewModel (`WebLinksViewModel.kt`):** Preserves existing state & actions (zero breaking changes).

---

## 5. Verification Plan

1. **JVM Unit Tests:**
   - `WebBrandIconsTest`: Verify domain matching for all 8 presets, subdomains (`music.youtube.com`, `m.facebook.com`, `twitter.com`), bonus sites, invalid/blank URLs, and profile fallback sublabels (`userName` present vs blank vs `"Default Browser"`).
   - Existing `WebLinksViewModelTest` and `WebLinkUtils` tests remain green.
2. **Visual & Layout Checklist:**
   - **Chrome Profile Switcher:** Verify identical `56.dp` height across signed-in Chrome profiles (with email), local Chrome profiles (no email), and `"Default Browser"`; verify clean ellipsis on long emails.
   - **WebLink Grid (Portrait 2-col & Landscape 3-col):** Verify uniform row heights, soft brand ambient glow legibility, crisp offline vector icons on all 8 default presets + gradient monogram fallback on custom URLs, spring press animation, `⋮` Edit/Delete menu, and long-press drag-to-reorder.
   - **Top Bar Parity:** Verify `WebLinksTopBar` height, typography (`headlineSmall`), and `38.dp` button geometry align identically with `AppsScreen`, `DisplayScreen`, and `AudioScreen`.
   - **Bottom Sheets:** Verify Launch Sheet profile chips have uniform height and Editor Sheet updates `WebBrandBadge` live as URL/title/color changes.
3. **Build & QA Gate:**
   - `cd android && ./gradlew testDebugUnitTest assembleDebug assembleRelease --no-daemon`
