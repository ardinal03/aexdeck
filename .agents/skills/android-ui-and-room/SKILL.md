---
name: android-ui-and-room
description: >-
  Use this skill when building or modifying Jetpack Compose screens, cards,
  sliders, scrollbars, floating banners, drag-to-reorder grids, navigation
  routes, or Room database entities/migrations in the Android client.
---

# Android Compose UI Design System & Room Migration Runbook

Read [`docs/android-ui-system.md`](../../../docs/android-ui-system.md) for the exact visual palette, surface hierarchy, and architecture map.

## 1. Compose Visual & Layout Checklist

When creating or updating any connected Android screen (`presentation/*/`):

1. **Backdrop:** Apply `Modifier.aexDeckAmbientBackdrop()` on the root container of connected screens (`PairingScreen` keeps its own state-tinted Horizon Signal Stage backdrop).
2. **Selective glass vs. tonal contrast:**
   - Use `Modifier.aexDeckGlassSurface(...)` ONLY for primary/focal cards (sliders, Bento cards, search bars, profile switcher, Power Profile / Fan cards).
   - Use clean simple tonal surfaces (`AexDeckColors.SlateSurface` / `SlateBg`) for quick action tiles, list rows, chips, top-bar buttons, and idle bars. Never stack glass-on-glass.
3. **Top bar parity (sub-screens):** `headlineSmall` title + `labelSmall` subtitle, `18.dp` horizontal gutters, `38.dp` squircle buttons (`RoundedCornerShape(12.dp)`).
4. **Sliders:** Always use `AexDeckTactilePillSlider` (`presentation/common/AexDeckPillSlider.kt`) paired with local drag lock (`isDragging`), throttled dispatch, post-release settle lock, and final commit on `onValueChangeFinished`.
5. **Scrollbars:** Attach `AexDeckScrollbarOverlay(...)` (`ScrollState`, `LazyListState`, or `LazyGridState`) to every scrollable container. Keep it in the outer trailing gutter so it never intercepts horizontal sliders or reorder drag handles.
6. **Transient feedback:** Use ViewModel-scoped `InAppBannerController` + `AexDeckFloatingBannerHost` (`Alignment.BottomCenter`, zero layout shift). Never add in-flow status banners that push content down. Keep persistent empty/unavailable states in-card with a Retry button.
7. **Responsive orientation guard:** Split into 2-pane landscape strictly when `maxWidth > maxHeight && windowWidthSizeClass != WindowWidthSizeClass.Compact` (portrait tablets stay single-pane).
8. **Drag-to-reorder (`sh.calvin.reorderable`):**
   - Mutate `_uiState` **synchronously** inside `onMove` (never wait for Room `Flow` to emit first).
   - Debounce Room writes (`120 ms`), flush in `onDragStopped`, and reconcile incoming Room emissions against `expectedReordered*Ids` (see `DashboardViewModel.kt` and `WebLinksViewModel.kt`).
9. **Navigation (`AexDeckNavHost.kt`):** Any new connected `@Serializable` route MUST be added to the disconnect auto-return check (`Disconnected` / `Error` → `PairingRoute(manageMode = false)`).

## 2. Non-Destructive Room Database Migration Procedure

`AexDeckDatabase` (`data/local/AexDeckDatabase.kt`) uses `exportSchema = true` and `.fallbackToDestructiveMigrationOnDowngrade()` (`di/CoreModules.kt`). Never re-introduce `.fallbackToDestructiveMigration()`.

When bumping `AexDeckDatabase` version `N → N+1`:
1. Update the `@Entity` / `@Dao` and bump `version = N + 1` in `AexDeckDatabase.kt`.
2. Define explicit `val MIGRATION_N_N1 = object : Migration(N, N + 1) { ... }` in `AexDeckDatabase.Companion`.
3. Register `MIGRATION_N_N1` inside `.addMigrations(...)` in `di/CoreModules.kt`.
4. Add SQL assertions for `MIGRATION_N_N1` in `android/app/src/test/java/com/aexdeck/client/data/local/AexDeckDatabaseTest.kt`.
5. Run `./gradlew testDebugUnitTest --no-daemon` and verify KSP exports the new schema JSON at `android/app/schemas/com.aexdeck.client.data.local.AexDeckDatabase/<N+1>.json`, then commit the exported JSON file.

## 3. Validation

```bash
cd android && ./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon
```
Confirm 0 Lint errors, all ViewModel & migration tests pass, and R8 `assembleRelease` succeeds cleanly.
