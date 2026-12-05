package com.ucp.client.presentation.web

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.ChromeProfile
import com.ucp.client.domain.model.WebCategory
import com.ucp.client.domain.model.WebLink
import com.ucp.client.domain.model.WebLinkUtils
import com.ucp.client.domain.model.WebOpenMode
import com.ucp.client.domain.model.WebProfilesCatalog
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.WebLinksRepository
import com.ucp.client.presentation.common.BannerSeverity
import com.ucp.client.presentation.common.InAppBanner
import com.ucp.client.presentation.common.InAppBannerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class WebLinksUiState(
  val links: List<WebLink> = emptyList(),
  val filteredLinks: List<WebLink> = emptyList(),
  val profilesCatalog: WebProfilesCatalog = WebProfilesCatalog(),
  val selectedCategory: WebCategory = WebCategory.ALL,
  val searchQuery: String = "",
  val activeProfileDir: String = "",
  val activeProfileLabel: String = "Default Browser",
  val lastOpenMode: WebOpenMode = WebOpenMode.NEW_TAB,
  val isRefreshingProfiles: Boolean = false,
  val pendingLaunchLink: WebLink? = null,
  val launchSheetProfileDir: String = "",
  val launchSheetOpenMode: WebOpenMode = WebOpenMode.NEW_TAB,
  val isLaunching: Boolean = false,
  val isEditorOpen: Boolean = false,
  val editingLink: WebLink? = null,
  val banner: InAppBanner? = null,
) {
  val canReorder: Boolean
    get() = selectedCategory == WebCategory.ALL && searchQuery.isBlank() && links.size > 1
}

@HiltViewModel
class WebLinksViewModel @Inject constructor(
  private val webLinksRepository: WebLinksRepository,
  private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    WebLinksUiState(
      profilesCatalog = webLinksRepository.profilesCatalog.value,
    ),
  )
  val uiState: StateFlow<WebLinksUiState> = _uiState.asStateFlow()

  private var latestPrefs: AppPreferences = AppPreferences()
  private var reorderPersistJob: Job? = null
  private var expectedReorderedLinkIds: List<String>? = null

  private val bannerController = InAppBannerController(scope = viewModelScope) { banner ->
    _uiState.update { it.copy(banner = banner) }
  }

  init {
    viewModelScope.launch {
      runCatching { webLinksRepository.ensurePresetWebLinks() }
      webLinksRepository.observeWebLinks().collect { observedLinks ->
        val effectiveLinks = reconcileObservedLinksWithPendingReorder(observedLinks)
        _uiState.update { current ->
          current.copy(
            links = effectiveLinks,
            filteredLinks = filterLinks(effectiveLinks, current.selectedCategory, current.searchQuery),
          )
        }
      }
    }

    viewModelScope.launch {
      webLinksRepository.profilesCatalog.collect { catalog ->
        _uiState.update { current ->
          val resolvedProfileDir = resolveActiveProfileDir(latestPrefs.selectedChromeProfile, catalog)
          val resolvedProfileLabel = resolveProfileLabel(resolvedProfileDir, catalog.profiles)
          current.copy(
            profilesCatalog = catalog,
            activeProfileDir = resolvedProfileDir,
            activeProfileLabel = resolvedProfileLabel,
          )
        }
      }
    }

    viewModelScope.launch {
      preferencesRepository.preferences.collect { prefs ->
        latestPrefs = prefs
        _uiState.update { current ->
          val resolvedProfileDir = resolveActiveProfileDir(prefs.selectedChromeProfile, current.profilesCatalog)
          val resolvedProfileLabel = resolveProfileLabel(resolvedProfileDir, current.profilesCatalog.profiles)
          val lastMode = WebOpenMode.fromWire(prefs.lastWebOpenMode)
          current.copy(
            activeProfileDir = resolvedProfileDir,
            activeProfileLabel = resolvedProfileLabel,
            lastOpenMode = lastMode,
          )
        }
      }
    }

    refreshProfiles(silent = true)
  }

  fun refreshProfiles(silent: Boolean = false) {
    if (_uiState.value.isRefreshingProfiles) return
    viewModelScope.launch {
      _uiState.update { it.copy(isRefreshingProfiles = true) }
      try {
        val result = webLinksRepository.fetchChromeProfiles()
        result.onSuccess { catalog ->
          if (!silent) {
            val msg = if (catalog.profiles.isNotEmpty()) {
              "Synced ${catalog.profiles.size} Chrome profile${if (catalog.profiles.size == 1) "" else "s"}"
            } else if (catalog.chromeAvailable) {
              "Chrome detected · using Default profile"
            } else {
              "Chrome not found · using Default Browser"
            }
            bannerController.show(msg, BannerSeverity.INFO)
          }
        }.onFailure { err ->
          if (!silent) {
            bannerController.show(err.message ?: "Failed to sync Chrome profiles", BannerSeverity.ERROR)
          }
        }
      } finally {
        _uiState.update { it.copy(isRefreshingProfiles = false) }
      }
    }
  }

  fun selectHeaderProfile(profileDir: String) {
    val stored = profileDir.ifBlank { SYSTEM_DEFAULT_BROWSER_SENTINEL }
    viewModelScope.launch {
      preferencesRepository.setSelectedChromeProfile(stored)
    }
  }

  fun onSearchQueryChange(query: String) {
    _uiState.update { current ->
      current.copy(
        searchQuery = query,
        filteredLinks = filterLinks(current.links, current.selectedCategory, query),
      )
    }
  }

  fun selectCategory(category: WebCategory) {
    _uiState.update { current ->
      current.copy(
        selectedCategory = category,
        filteredLinks = filterLinks(current.links, category, current.searchQuery),
      )
    }
  }

  fun openLaunchSheet(link: WebLink) {
    _uiState.update { current ->
      current.copy(
        pendingLaunchLink = link,
        launchSheetProfileDir = current.activeProfileDir,
        launchSheetOpenMode = current.lastOpenMode,
      )
    }
  }

  fun dismissLaunchSheet() {
    if (_uiState.value.isLaunching) return
    _uiState.update { it.copy(pendingLaunchLink = null) }
  }

  fun selectLaunchProfile(profileDir: String) {
    _uiState.update { it.copy(launchSheetProfileDir = profileDir) }
  }

  fun selectLaunchOpenMode(openMode: WebOpenMode) {
    _uiState.update { it.copy(launchSheetOpenMode = openMode) }
  }

  fun confirmLaunch() {
    val state = _uiState.value
    val link = state.pendingLaunchLink ?: return
    if (state.isLaunching) return

    val chosenProfileDir = state.launchSheetProfileDir
    val chosenMode = state.launchSheetOpenMode
    val profileLabel = resolveProfileLabel(chosenProfileDir, state.profilesCatalog.profiles)

    viewModelScope.launch {
      _uiState.update { it.copy(isLaunching = true) }
      try {
        preferencesRepository.setLastWebOpenMode(chosenMode.wireValue)
        val res = webLinksRepository.openWebLink(
          url = link.url,
          profileDir = chosenProfileDir,
          openMode = chosenMode,
        )
        if (res.success) {
          _uiState.update { it.copy(pendingLaunchLink = null) }
          bannerController.show(
            "Opened ${link.title} · $profileLabel (${chosenMode.label})",
            BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            res.error.ifBlank { "Failed to open ${link.title}" },
            BannerSeverity.ERROR,
          )
        }
      } finally {
        _uiState.update { it.copy(isLaunching = false) }
      }
    }
  }

  fun openAddLinkSheet() {
    _uiState.update { it.copy(isEditorOpen = true, editingLink = null) }
  }

  fun openEditLinkSheet(link: WebLink) {
    _uiState.update { it.copy(isEditorOpen = true, editingLink = link) }
  }

  fun dismissEditorSheet() {
    _uiState.update { it.copy(isEditorOpen = false, editingLink = null) }
  }

  fun saveLink(
    title: String,
    rawUrl: String,
    category: WebCategory,
    badgeText: String,
    badgeColorHex: Long,
  ): String? {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) {
      return "Title is required"
    }
    val validatedUrl = WebLinkUtils.normalizeAndValidateUrl(rawUrl)
      .getOrElse { return it.message ?: "Invalid URL" }

    val existing = _uiState.value.editingLink
    val safeCategory = if (category == WebCategory.ALL) WebCategory.OTHER else category
    val link = WebLink(
      id = existing?.id ?: "web-${UUID.randomUUID()}",
      title = cleanTitle,
      url = validatedUrl,
      category = safeCategory,
      badgeText = badgeText.trim().take(2).uppercase()
        .ifBlank { WebLinkUtils.deriveMonogram(cleanTitle, validatedUrl) },
      badgeColorHex = badgeColorHex,
      position = existing?.position ?: -1,
      createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis(),
    )

    viewModelScope.launch {
      webLinksRepository.upsertWebLink(link)
      _uiState.update { it.copy(isEditorOpen = false, editingLink = null) }
      bannerController.show(
        if (existing != null) "Updated ${link.title}" else "Added ${link.title}",
        BannerSeverity.SUCCESS,
      )
    }
    return null
  }

  fun deleteLink(link: WebLink) {
    viewModelScope.launch {
      webLinksRepository.deleteWebLink(link.id)
      bannerController.show("Deleted ${link.title}", BannerSeverity.INFO)
    }
  }

  fun reorderLinks(fromIndex: Int, toIndex: Int) {
    val current = _uiState.value
    if (!current.canReorder) return
    val list = current.links.toMutableList()
    if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
    val moved = list.removeAt(fromIndex)
    list.add(toIndex, moved)
    val reindexed = list.mapIndexed { idx, item -> item.copy(position = idx) }
    val orderedIds = reindexed.map { it.id }

    // Synchronously update UI state so sh.calvin.reorderable never sees stale positions across frames.
    expectedReorderedLinkIds = orderedIds
    _uiState.update { state ->
      state.copy(
        links = reindexed,
        filteredLinks = filterLinks(reindexed, state.selectedCategory, state.searchQuery),
      )
    }

    scheduleReorderPersist(orderedIds, debounceMs = LINK_REORDER_DEBOUNCE_MS)
  }

  fun flushPendingReorder() {
    val pending = expectedReorderedLinkIds ?: return
    if (reorderPersistJob?.isActive != true) return
    scheduleReorderPersist(pending, debounceMs = 0L)
  }

  private fun scheduleReorderPersist(orderedIds: List<String>, debounceMs: Long) {
    reorderPersistJob?.cancel()
    reorderPersistJob = viewModelScope.launch {
      if (debounceMs > 0L) {
        delay(debounceMs)
      }
      try {
        webLinksRepository.reorderWebLinks(orderedIds)
      } finally {
        if (expectedReorderedLinkIds == orderedIds) {
          expectedReorderedLinkIds = null
        }
        if (reorderPersistJob === coroutineContext[Job]) {
          reorderPersistJob = null
        }
      }
    }
  }

  private fun reconcileObservedLinksWithPendingReorder(observed: List<WebLink>): List<WebLink> {
    val expected = expectedReorderedLinkIds ?: return observed
    val observedIds = observed.map { it.id }
    if (observedIds == expected) {
      expectedReorderedLinkIds = null
      return observed
    }
    if (observedIds.size == expected.size && observedIds.toSet() == expected.toSet()) {
      val byId = observed.associateBy { it.id }
      return expected.mapIndexedNotNull { idx, id ->
        byId[id]?.copy(position = idx)
      }
    }
    expectedReorderedLinkIds = null
    return observed
  }

  fun dismissBanner() {
    bannerController.dismiss()
  }

  companion object {
    const val SYSTEM_DEFAULT_BROWSER_SENTINEL = "__system_default__"
    const val LINK_REORDER_DEBOUNCE_MS = 120L

    fun resolveActiveProfileDir(storedPref: String, catalog: WebProfilesCatalog): String {
      if (storedPref == SYSTEM_DEFAULT_BROWSER_SENTINEL) return ""
      if (catalog.profiles.isEmpty()) return ""
      if (storedPref.isNotBlank() && catalog.profiles.any { it.profileDir == storedPref }) {
        return storedPref
      }
      return catalog.profiles.firstOrNull { it.isLastUsed }?.profileDir
        ?: catalog.profiles.first().profileDir
    }

    fun resolveProfileLabel(profileDir: String, profiles: List<ChromeProfile>): String {
      if (profileDir.isBlank()) return "Default Browser"
      return profiles.firstOrNull { it.profileDir == profileDir }?.displayLabel ?: profileDir
    }

    fun filterLinks(
      links: List<WebLink>,
      category: WebCategory,
      query: String,
    ): List<WebLink> {
      val q = query.trim().lowercase()
      return links.filter { link ->
        val matchesCategory = category == WebCategory.ALL || link.category == category
        val matchesQuery = q.isEmpty() ||
          link.title.lowercase().contains(q) ||
          link.url.lowercase().contains(q) ||
          link.displayHost.lowercase().contains(q) ||
          link.category.label.lowercase().contains(q)
        matchesCategory && matchesQuery
      }
    }
  }
}
