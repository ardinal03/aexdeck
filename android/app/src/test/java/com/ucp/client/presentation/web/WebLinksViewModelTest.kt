package com.ucp.client.presentation.web

import androidx.sqlite.db.SupportSQLiteDatabase
import com.ucp.client.data.local.UcpDatabase
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.ChromeProfile
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.WebCategory
import com.ucp.client.domain.model.WebLink
import com.ucp.client.domain.model.WebLinkUtils
import com.ucp.client.domain.model.WebOpenMode
import com.ucp.client.domain.model.WebProfilesCatalog
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.WebLinksRepository
import com.ucp.client.presentation.common.BannerSeverity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebLinksViewModelTest {

  private val testDispatcher = StandardTestDispatcher()

  private val sampleLinks = listOf(
    WebLink(
      id = "preset-youtube",
      title = "YouTube",
      url = "https://www.youtube.com",
      category = WebCategory.VIDEO,
      badgeText = "YT",
      badgeColorHex = 0xFFFF0000L,
      position = 0,
    ),
    WebLink(
      id = "preset-github",
      title = "GitHub",
      url = "https://github.com",
      category = WebCategory.WORK,
      badgeText = "GH",
      badgeColorHex = 0xFF334155L,
      position = 1,
    ),
    WebLink(
      id = "preset-gemini",
      title = "Gemini",
      url = "https://gemini.google.com",
      category = WebCategory.AI,
      badgeText = "GM",
      badgeColorHex = 0xFF4285F4L,
      position = 2,
    ),
  )

  private val sampleCatalog = WebProfilesCatalog(
    chromeAvailable = true,
    defaultBrowserFallback = true,
    profiles = listOf(
      ChromeProfile(profileDir = "Default", name = "Personal", userName = "me@gmail.com", isLastUsed = false),
      ChromeProfile(profileDir = "Profile 1", name = "Work", userName = "work@corp.com", isLastUsed = true),
    ),
    synced = true,
  )

  private lateinit var linksFlow: MutableStateFlow<List<WebLink>>
  private lateinit var profilesFlow: MutableStateFlow<WebProfilesCatalog>
  private lateinit var prefsFlow: MutableStateFlow<AppPreferences>
  private lateinit var webRepo: WebLinksRepository
  private lateinit var prefsRepo: PreferencesRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    linksFlow = MutableStateFlow(sampleLinks)
    profilesFlow = MutableStateFlow(sampleCatalog)
    prefsFlow = MutableStateFlow(AppPreferences())
    webRepo = mockk(relaxed = true)
    prefsRepo = mockk(relaxed = true)

    every { webRepo.observeWebLinks() } returns linksFlow
    every { webRepo.profilesCatalog } returns profilesFlow
    every { prefsRepo.preferences } returns prefsFlow
    coEvery { webRepo.fetchChromeProfiles() } returns Result.success(sampleCatalog)
    coEvery { webRepo.openWebLink(any(), any(), any()) } returns MacroResult(
      success = true,
      output = """{"opened":true,"browser":"google-chrome","profile_dir":"Profile 1","open_mode":"new_tab"}""",
    )
    coEvery { prefsRepo.setSelectedChromeProfile(any()) } answers {
      prefsFlow.value = prefsFlow.value.copy(selectedChromeProfile = firstArg())
    }
    coEvery { prefsRepo.setLastWebOpenMode(any()) } answers {
      prefsFlow.value = prefsFlow.value.copy(lastWebOpenMode = firstArg())
    }
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `url normalization prefixes https and rejects unsafe schemes`() {
    assertEquals("https://youtube.com", WebLinkUtils.normalizeAndValidateUrl("youtube.com").getOrThrow())
    assertEquals("http://localhost:8080/app", WebLinkUtils.normalizeAndValidateUrl("http://localhost:8080/app").getOrThrow())
    assertTrue(WebLinkUtils.normalizeAndValidateUrl("javascript:alert(1)").isFailure)
    assertTrue(WebLinkUtils.normalizeAndValidateUrl("file:///etc/passwd").isFailure)
    assertTrue(WebLinkUtils.normalizeAndValidateUrl("chrome://settings").isFailure)
    assertTrue(WebLinkUtils.normalizeAndValidateUrl("https://bad host.com").isFailure)
    assertTrue(WebLinkUtils.normalizeAndValidateUrl("   ").isFailure)
    assertEquals("youtube.com", WebLinkUtils.extractDisplayHost("https://www.youtube.com/watch?v=1"))
    assertEquals("GH", WebLinkUtils.deriveMonogram("Git Hub", "https://github.com"))
  }

  @Test
  fun `migration 2 to 3 creates web_links table`() {
    val db = mockk<SupportSQLiteDatabase>(relaxed = true)
    val sqlSlot = slot<String>()
    UcpDatabase.MIGRATION_2_3.migrate(db)
    verify(exactly = 1) { db.execSQL(capture(sqlSlot)) }
    assertTrue(sqlSlot.captured.contains("CREATE TABLE IF NOT EXISTS `web_links`"))
    assertTrue(sqlSlot.captured.contains("`badgeColorHex` INTEGER NOT NULL"))
  }

  @Test
  fun `protocol parses web profiles json`() {
    val raw = """
      {
        "chrome_available": true,
        "default_browser_fallback": true,
        "profiles": [
          {"profile_dir":"Default","name":"Personal","gaia_name":"Ardinal","user_name":"me@gmail.com","is_last_used":true}
        ]
      }
    """.trimIndent()
    val parsed = UcpProtocol.parseWebProfilesJson(raw)
    assertNotNull(parsed)
    assertTrue(parsed!!.chromeAvailable)
    assertEquals(1, parsed.profiles.size)
    assertEquals("Default", parsed.profiles.first().profileDir)
  }

  @Test
  fun `category and search filtering narrow links accurately`() = runTest {
    val vm = WebLinksViewModel(webRepo, prefsRepo)
    val job = backgroundScope.launch { vm.uiState.collect() }
    advanceUntilIdle()

    assertEquals(3, vm.uiState.value.filteredLinks.size)
    assertEquals("Profile 1", vm.uiState.value.activeProfileDir)
    assertEquals("Work", vm.uiState.value.activeProfileLabel)

    vm.selectCategory(WebCategory.AI)
    advanceUntilIdle()
    assertEquals(listOf("preset-gemini"), vm.uiState.value.filteredLinks.map { it.id })

    vm.selectCategory(WebCategory.ALL)
    vm.onSearchQueryChange("github")
    advanceUntilIdle()
    assertEquals(listOf("preset-github"), vm.uiState.value.filteredLinks.map { it.id })
    assertFalse(vm.uiState.value.canReorder)

    job.cancel()
  }

  @Test
  fun `launch sheet preselects active profile and last mode and confirms launch`() = runTest {
    prefsFlow.value = AppPreferences(
      selectedChromeProfile = "Default",
      lastWebOpenMode = "new_window",
    )
    val vm = WebLinksViewModel(webRepo, prefsRepo)
    val job = backgroundScope.launch { vm.uiState.collect() }
    advanceUntilIdle()

    val youtube = sampleLinks.first()
    vm.openLaunchSheet(youtube)
    advanceUntilIdle()

    assertEquals(youtube, vm.uiState.value.pendingLaunchLink)
    assertEquals("Default", vm.uiState.value.launchSheetProfileDir)
    assertEquals(WebOpenMode.NEW_WINDOW, vm.uiState.value.launchSheetOpenMode)

    // Override mode to Incognito and profile to Work inside sheet (one-off profile override)
    vm.selectLaunchProfile("Profile 1")
    vm.selectLaunchOpenMode(WebOpenMode.INCOGNITO)
    vm.confirmLaunch()
    runCurrent()

    coVerify(exactly = 1) { prefsRepo.setLastWebOpenMode("incognito") }
    coVerify(exactly = 1) {
      webRepo.openWebLink(
        url = "https://www.youtube.com",
        profileDir = "Profile 1",
        openMode = WebOpenMode.INCOGNITO,
      )
    }
    assertNull(vm.uiState.value.pendingLaunchLink)
    assertEquals("Default", vm.uiState.value.activeProfileDir)
    assertEquals(BannerSeverity.SUCCESS, vm.uiState.value.banner?.severity)

    job.cancel()
  }

  @Test
  fun `header switcher persists chosen profile and supports default browser sentinel`() = runTest {
    val vm = WebLinksViewModel(webRepo, prefsRepo)
    val job = backgroundScope.launch { vm.uiState.collect() }
    advanceUntilIdle()

    vm.selectHeaderProfile("Default")
    advanceUntilIdle()
    assertEquals("Default", vm.uiState.value.activeProfileDir)
    assertEquals("Personal", vm.uiState.value.activeProfileLabel)

    vm.selectHeaderProfile("")
    advanceUntilIdle()
    assertEquals("", vm.uiState.value.activeProfileDir)
    assertEquals("Default Browser", vm.uiState.value.activeProfileLabel)

    job.cancel()
  }

  @Test
  fun `saveLink validates input and upserts normalized web link`() = runTest {
    val vm = WebLinksViewModel(webRepo, prefsRepo)
    val job = backgroundScope.launch { vm.uiState.collect() }
    advanceUntilIdle()

    assertNotNull(vm.saveLink("", "https://example.com", WebCategory.WORK, "", 0xFF4F8CFFL))
    assertNotNull(vm.saveLink("Bad", "javascript:alert(1)", WebCategory.WORK, "", 0xFF4F8CFFL))

    val err = vm.saveLink("Docs", "kotlinlang.org", WebCategory.WORK, "", 0xFF4F8CFFL)
    assertNull(err)
    advanceUntilIdle()

    val savedSlot = slot<WebLink>()
    coVerify(exactly = 1) { webRepo.upsertWebLink(capture(savedSlot)) }
    assertEquals("Docs", savedSlot.captured.title)
    assertEquals("https://kotlinlang.org", savedSlot.captured.url)
    assertEquals("DO", savedSlot.captured.badgeText)

    vm.deleteLink(sampleLinks.last())
    advanceUntilIdle()
    coVerify(exactly = 1) { webRepo.deleteWebLink("preset-gemini") }

    vm.reorderLinks(0, 2)
    advanceUntilIdle()
    coVerify(exactly = 1) {
      webRepo.reorderWebLinks(listOf("preset-github", "preset-gemini", "preset-youtube"))
    }

    job.cancel()
  }

  @Test
  fun `rapid sequential drag moves update synchronously without bouncing on stale room emissions`() = runTest {
    val vm = WebLinksViewModel(webRepo, prefsRepo)
    advanceUntilIdle()

    // Drag item 0 -> 1 then 1 -> 2 across rapid frames before Room debounce completes.
    vm.reorderLinks(0, 1)
    assertEquals(
      listOf("preset-github", "preset-youtube", "preset-gemini"),
      vm.uiState.value.filteredLinks.map { it.id },
    )

    // Simulate a stale Room emission arriving mid-drag: order must NOT snap backward!
    linksFlow.value = sampleLinks
    runCurrent()
    assertEquals(
      listOf("preset-github", "preset-youtube", "preset-gemini"),
      vm.uiState.value.filteredLinks.map { it.id },
    )

    vm.reorderLinks(1, 2)
    assertEquals(
      listOf("preset-github", "preset-gemini", "preset-youtube"),
      vm.uiState.value.filteredLinks.map { it.id },
    )

    // Before debounce window elapses, Room has not been flooded with intermediate writes.
    advanceTimeBy(50L)
    coVerify(exactly = 0) { webRepo.reorderWebLinks(any()) }

    // Releasing drag flushes final order immediately.
    vm.flushPendingReorder()
    runCurrent()
    coVerify(exactly = 1) {
      webRepo.reorderWebLinks(listOf("preset-github", "preset-gemini", "preset-youtube"))
    }
  }

  @Test
  fun `confirmLaunch surfaces inline error on failure or opened=false and reports fallback browser`() = runTest {
    coEvery { webRepo.fetchChromeProfiles() } returns Result.failure(IllegalStateException("host offline"))
    val vm = WebLinksViewModel(webRepo, prefsRepo)
    advanceUntilIdle()

    // Silent initial profile sync failure must expose profileSyncError for Retry UI.
    assertEquals("host offline", vm.uiState.value.profileSyncError)

    // Launch failure with opened=false sets inline launchError and keeps sheet open.
    coEvery { webRepo.openWebLink(any(), any(), any()) } returns MacroResult(
      success = true,
      output = """{"opened":false,"browser":"google-chrome","profile_dir":"Default","open_mode":"incognito"}""",
    )
    vm.openLaunchSheet(sampleLinks.first())
    vm.confirmLaunch()
    runCurrent()
    assertNotNull(vm.uiState.value.pendingLaunchLink)
    assertNotNull(vm.uiState.value.launchError)

    // Fallback to xdg-open closes sheet, clears launchError, and reports Default Browser.
    coEvery { webRepo.openWebLink(any(), any(), any()) } returns MacroResult(
      success = true,
      output = """{"opened":true,"browser":"xdg-open","profile_dir":"","open_mode":"new_tab"}""",
    )
    vm.confirmLaunch()
    runCurrent()
    assertNull(vm.uiState.value.pendingLaunchLink)
    assertNull(vm.uiState.value.launchError)
    assertEquals("Opened YouTube · Default Browser (New Tab)", vm.uiState.value.banner?.message)
  }

  @Test
  fun `saveLink deduplicates double-submit and truncates long titles`() = runTest {
    coEvery { webRepo.upsertWebLink(any()) } coAnswers {
      delay(100)
    }
    val vm = WebLinksViewModel(webRepo, prefsRepo)
    advanceUntilIdle()

    val longTitle = "X".repeat(120)
    vm.saveLink(longTitle, "https://example.com", WebCategory.WORK, "", 0xFF4F8CFFL)
    vm.saveLink(longTitle, "https://example.com", WebCategory.WORK, "", 0xFF4F8CFFL)
    advanceUntilIdle()

    val savedSlot = slot<WebLink>()
    coVerify(exactly = 1) { webRepo.upsertWebLink(capture(savedSlot)) }
    assertEquals(WebLinksViewModel.MAX_LINK_TITLE_LEN, savedSlot.captured.title.length)
  }
}
