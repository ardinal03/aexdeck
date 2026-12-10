package com.aexdeck.client.presentation.apps

import com.aexdeck.client.data.local.AexDeckDatabase
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.AppCategory
import com.aexdeck.client.domain.model.AppsCatalogState
import com.aexdeck.client.domain.model.DesktopApp
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.usecase.GetAppIconUseCase
import com.aexdeck.client.domain.usecase.GetAppsUseCase
import com.aexdeck.client.domain.usecase.LaunchAppUseCase
import com.aexdeck.client.domain.usecase.PinAppTileUseCase
import com.aexdeck.client.domain.usecase.RefreshAppsUseCase
import com.aexdeck.client.domain.usecase.UnpinAppTileUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppsViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private val sampleApps = listOf(
    DesktopApp(
      desktopId = "google-chrome.desktop",
      name = "Google Chrome",
      comment = "Access the Internet",
      category = AppCategory.INTERNET,
      isFavorite = true,
      favoriteOrder = 1,
      iconId = "icon-chrome",
      source = "system",
    ),
    DesktopApp(
      desktopId = "jetbrains-studio-123.desktop",
      name = "Android Studio",
      comment = "IDE for Android",
      category = AppCategory.DEV,
      isFavorite = true,
      favoriteOrder = 0,
      iconId = "icon-studio",
      source = "local",
    ),
    DesktopApp(
      desktopId = "org.gnome.Settings.desktop",
      name = "Settings",
      comment = "System preferences",
      category = AppCategory.SYSTEM,
      isFavorite = false,
      favoriteOrder = -1,
      iconId = "icon-settings",
      source = "system",
    ),
    DesktopApp(
      desktopId = "org.gnome.Calculator.desktop",
      name = "Calculator",
      comment = "Perform calculations",
      category = AppCategory.UTILITIES,
      isFavorite = false,
      favoriteOrder = -1,
      iconId = "icon-calc",
      source = "system",
    ),
  )

  private lateinit var catalogFlow: MutableStateFlow<AppsCatalogState>
  private lateinit var tilesFlow: MutableStateFlow<List<MacroTile>>
  private lateinit var appsRepo: AppsRepository
  private lateinit var macroRepo: MacroRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    val initialCatalog = AppsCatalogState(
      available = true,
      updatedAtSec = 1796300400L,
      apps = sampleApps,
      synced = true,
    )
    catalogFlow = MutableStateFlow(initialCatalog)
    tilesFlow = MutableStateFlow(emptyList())
    appsRepo = mockk(relaxed = true)
    macroRepo = mockk(relaxed = true)

    every { appsRepo.appsCatalog } returns catalogFlow
    every { appsRepo.getCachedAppIconSync(any()) } returns null
    every { macroRepo.observeMacroTiles() } returns tilesFlow
    coEvery { appsRepo.fetchApps(any()) } returns Result.success(initialCatalog)
    coEvery { appsRepo.launchApp(any()) } returns MacroResult(
      success = true,
      output = """{"desktop_id":"google-chrome.desktop","name":"Google Chrome","launched":true}""",
    )
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): AppsViewModel = AppsViewModel(
    appsRepository = appsRepo,
    macroRepository = macroRepo,
    getAppsUseCase = GetAppsUseCase(appsRepo, macroRepo),
    refreshAppsUseCase = RefreshAppsUseCase(appsRepo, macroRepo),
    launchAppUseCase = LaunchAppUseCase(appsRepo),
    getAppIconUseCase = GetAppIconUseCase(appsRepo),
    pinAppTileUseCase = PinAppTileUseCase(macroRepo),
    unpinAppTileUseCase = UnpinAppTileUseCase(macroRepo),
  )

  @Test
  fun groupsFavoritesInDockOrderAndFiltersByCategoryAndSearch() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    val state = vm.uiState.value
    assertTrue(state.showGroupedSections)
    assertEquals(listOf("jetbrains-studio-123.desktop", "google-chrome.desktop"), state.favoriteSectionApps.map { it.desktopId })
    assertEquals(listOf("org.gnome.Calculator.desktop", "org.gnome.Settings.desktop"), state.otherSectionApps.map { it.desktopId })

    vm.onSelectCategory(AppCategory.DEV)
    assertFalse(vm.uiState.value.showGroupedSections)
    assertEquals(listOf("Android Studio"), vm.uiState.value.filteredApps.map { it.name })

    vm.onSelectCategory(AppCategory.FAVORITES)
    assertEquals(listOf("Android Studio", "Google Chrome"), vm.uiState.value.filteredApps.map { it.name })

    vm.onSelectCategory(AppCategory.ALL)
    vm.onSearchQueryChange("calc")
    assertEquals(listOf("Calculator"), vm.uiState.value.filteredApps.map { it.name })
  }

  @Test
  fun togglePinPinsAndUnpinsAppTile() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    val chrome = sampleApps[0]
    vm.togglePin(chrome)
    advanceUntilIdle()
    coVerify(exactly = 1) { macroRepo.pinAppTile(chrome) }

    tilesFlow.value = listOf(
      MacroTile(
        id = AexDeckDatabase.pinnedAppTileId(chrome.desktopId),
        title = chrome.name,
        subtitle = chrome.category.displayLabel,
        action = AexDeckDatabase.ACTION_APP_LAUNCH,
        iconKey = chrome.category.fallbackIconKey,
        position = 3,
        enabled = true,
        desktopId = chrome.desktopId,
        iconId = chrome.iconId,
      ),
    )
    advanceUntilIdle()
    assertTrue(chrome.desktopId in vm.uiState.value.pinnedDesktopIds)

    vm.togglePin(chrome)
    advanceUntilIdle()
    coVerify(exactly = 1) { macroRepo.unpinAppTile(chrome.desktopId) }
  }

  @Test
  fun launchAppReportsSuccessFeedbackAndAutoDismisses() = runTest(testDispatcher) {
    val vm = createViewModel()
    advanceUntilIdle()

    vm.launchApp(sampleApps[0])
    runCurrent()

    coVerify(exactly = 1) { appsRepo.launchApp("google-chrome.desktop") }
    assertEquals("Launched Google Chrome", vm.uiState.value.statusMessage)
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    advanceTimeBy(3_000L)
    runCurrent()
    assertNull(vm.uiState.value.banner)
    assertEquals("", vm.uiState.value.statusMessage)
  }

  @Test
  fun launchAppFailureShowsErrorBannerFor5000ms() = runTest(testDispatcher) {
    coEvery { appsRepo.launchApp(any()) } returns MacroResult(
      success = false,
      error = "desktop entry missing",
    )
    val vm = createViewModel()
    advanceUntilIdle()

    vm.launchApp(sampleApps[0])
    runCurrent()

    assertEquals("Launch failed: desktop entry missing", vm.uiState.value.banner?.message)
    assertEquals(BannerSeverity.ERROR, vm.uiState.value.banner?.severity)

    advanceTimeBy(3_000L)
    runCurrent()
    assertEquals("Launch failed: desktop entry missing", vm.uiState.value.banner?.message)

    advanceTimeBy(2_000L)
    runCurrent()
    assertNull(vm.uiState.value.banner)
  }

  @Test
  fun refreshFailureIsPersistentWhenCatalogEmptyAndTransientWhenPopulated() = runTest(testDispatcher) {
    // 1. Populated catalog -> floating ERROR banner that auto-dismisses after 5000ms.
    coEvery { appsRepo.fetchApps(forceRefresh = true) } returns Result.failure(IllegalStateException("host offline"))
    val vmPopulated = createViewModel()
    advanceUntilIdle()

    vmPopulated.refresh()
    runCurrent()
    assertEquals("host offline", vmPopulated.uiState.value.banner?.message)
    assertEquals(BannerSeverity.ERROR, vmPopulated.uiState.value.banner?.severity)

    advanceTimeBy(5_000L)
    runCurrent()
    assertNull(vmPopulated.uiState.value.banner)
    assertEquals("", vmPopulated.uiState.value.errorMessage)

    // 2. Empty catalog -> persistent full-screen errorMessage without floating banner.
    catalogFlow.value = AppsCatalogState(available = false, apps = emptyList(), synced = false)
    coEvery { appsRepo.fetchApps(any()) } returns Result.failure(IllegalStateException("catalog unreachable"))
    val vmEmpty = createViewModel()
    advanceUntilIdle()

    assertEquals("catalog unreachable", vmEmpty.uiState.value.errorMessage)
    assertNull(vmEmpty.uiState.value.banner)

    vmEmpty.refresh()
    advanceUntilIdle()
    assertEquals("catalog unreachable", vmEmpty.uiState.value.errorMessage)
    assertNull(vmEmpty.uiState.value.banner)
  }

  @Test
  fun parseAppsCatalogHandlesNullAppsAndSearchQueryIsBounded() = runTest(testDispatcher) {
    val parsed = AexDeckProtocol.parseAppsCatalogJson("""{"available":true,"updated_at":123,"apps":null}""")
    assertTrue(parsed != null && parsed.available && parsed.apps.isEmpty())

    val vm = createViewModel()
    advanceUntilIdle()
    vm.onSearchQueryChange("a".repeat(250))
    assertEquals(100, vm.uiState.value.searchQuery.length)
  }

  @Test
  fun togglePinRejectsBlankDeduplicatesAndLaunchChecksLaunchedFlag() = runTest(testDispatcher) {
    coEvery { macroRepo.pinAppTile(any()) } coAnswers {
      delay(100)
    }
    coEvery { appsRepo.launchApp("google-chrome.desktop") } returns MacroResult(
      success = true,
      output = """{"desktop_id":"google-chrome.desktop","name":"Google Chrome","launched":false}""",
    )

    val vm = createViewModel()
    advanceUntilIdle()

    // Blank desktopId must be ignored without banner or DB write.
    vm.togglePin(sampleApps[0].copy(desktopId = "   "))
    advanceUntilIdle()
    coVerify(exactly = 0) { macroRepo.pinAppTile(any()) }
    assertNull(vm.uiState.value.banner)

    // Double-tap togglePin while in-flight only writes once.
    vm.togglePin(sampleApps[0])
    vm.togglePin(sampleApps[0])
    advanceUntilIdle()
    coVerify(exactly = 1) { macroRepo.pinAppTile(sampleApps[0]) }

    // launched=false in JSON response must report ERROR banner even if MacroResult.success is true.
    vm.launchApp(sampleApps[0])
    runCurrent()
    assertEquals(BannerSeverity.ERROR, vm.uiState.value.banner?.severity)
  }
}
