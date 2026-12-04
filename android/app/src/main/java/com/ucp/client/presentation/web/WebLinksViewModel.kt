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
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

private data class WebLinksLocalState(
  val selectedCategory: WebCategory = WebCategory.ALL,
  val searchQuery: String = "",
  val isRefreshingProfiles: Boolean = false,
  val pendingLaunchLink: WebLink? = null,
  val launchSheetProfileDir: String = "",
  val launchSheetOpenMode: WebOpenMode = WebOpenMode.NEW_TAB,
  val isLaunching: Boolean = false,
  val isEditorOpen: Boolean = false,
  val editingLink: WebLink? = null,
  val banner: InAppBanner? = null,
)

@HiltViewModel
class WebLinksViewModel @Inject constructor(
  private val webLinksRepository: WebLinksRepository,
  private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

  private val localState = MutableStateFlow(WebLinksLocalState())

  private val bannerController = InAppBannerController(scope = viewModelScope) { banner ->
    localState.update { it.copy(banner = banner) }
  }

  val uiState: StateFlow<WebLinksUiState> = combine(
    webLinksRepository.observeWebLinks(),
    webLinksRepository.profilesCatalog,
    preferencesRepository.preferences,
    localState,
  ) { links, catalog, prefs, local ->
    val resolvedProfileDir = resolveActiveProfileDir(prefs.selectedChromeProfile, catalog)
    val resolvedProfileLabel = resolveProfileLabel(resolvedProfileDir, catalog.profiles)
    val lastMode = WebOpenMode.fromWire(prefs.lastWebOpenMode)
    val filtered = filterLinks(links, local.selectedCategory, local.searchQuery)

    WebLinksUiState(
      links = links,
      filteredLinks = filtered,
      profilesCatalog = catalog,
      selectedCategory = local.selectedCategory,
      searchQuery = local.searchQuery,
      activeProfileDir = resolvedProfileDir,
      activeProfileLabel = resolvedProfileLabel,
      lastOpenMode = lastMode,
      isRefreshingProfiles = local.isRefreshingProfiles,
      pendingLaunchLink = local.pendingLaunchLink,
      launchSheetProfileDir = local.launchSheetProfileDir,
      launchSheetOpenMode = local.launchSheetOpenMode,
      isLaunching = local.isLaunching,
      isEditorOpen = local.isEditorOpen,
      editingLink = local.editingLink,
      banner = local.banner,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5_000L),
    initialValue = WebLinksUiState(),
  )

  init {
    viewModelScope.launch {
      runCatching { webLinksRepository.ensurePresetWebLinks() }
    }
    refreshProfiles(silent = true)
  }

  fun refreshProfiles(silent: Boolean = false) {
    if (localState.value.isRefreshingProfiles) return
    viewModelScope.launch {
      localState.update { it.copy(isRefreshingProfiles = true) }
      val result = webLinksRepository.fetchChromeProfiles()
      localState.update { it.copy(isRefreshingProfiles = false) }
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
    }
  }

  fun selectHeaderProfile(profileDir: String) {
    val stored = profileDir.ifBlank { SYSTEM_DEFAULT_BROWSER_SENTINEL }
    viewModelScope.launch {
      preferencesRepository.setSelectedChromeProfile(stored)
    }
  }

  fun onSearchQueryChange(query: String) {
    localState.update { it.copy(searchQuery = query) }
  }

  fun selectCategory(category: WebCategory) {
    localState.update { it.copy(selectedCategory = category) }
  }

  fun openLaunchSheet(link: WebLink) {
    val current = uiState.value
    localState.update {
      it.copy(
        pendingLaunchLink = link,
        launchSheetProfileDir = current.activeProfileDir,
        launchSheetOpenMode = current.lastOpenMode,
      )
    }
  }

  fun dismissLaunchSheet() {
    if (localState.value.isLaunching) return
    localState.update { it.copy(pendingLaunchLink = null) }
  }

  fun selectLaunchProfile(profileDir: String) {
    localState.update { it.copy(launchSheetProfileDir = profileDir) }
  }

  fun selectLaunchOpenMode(openMode: WebOpenMode) {
    localState.update { it.copy(launchSheetOpenMode = openMode) }
  }

  fun confirmLaunch() {
    val state = localState.value
    val link = state.pendingLaunchLink ?: return
    if (state.isLaunching) return

    val chosenProfileDir = state.launchSheetProfileDir
    val chosenMode = state.launchSheetOpenMode
    val profileLabel = resolveProfileLabel(chosenProfileDir, uiState.value.profilesCatalog.profiles)

    viewModelScope.launch {
      localState.update { it.copy(isLaunching = true) }
      preferencesRepository.setLastWebOpenMode(chosenMode.wireValue)
      val res = webLinksRepository.openWebLink(
        url = link.url,
        profileDir = chosenProfileDir,
        openMode = chosenMode,
      )
      localState.update {
        it.copy(
          isLaunching = false,
          pendingLaunchLink = if (res.success) null else it.pendingLaunchLink,
        )
      }
      if (res.success) {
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
    }
  }

  fun openAddLinkSheet() {
    localState.update { it.copy(isEditorOpen = true, editingLink = null) }
  }

  fun openEditLinkSheet(link: WebLink) {
    localState.update { it.copy(isEditorOpen = true, editingLink = link) }
  }

  fun dismissEditorSheet() {
    localState.update { it.copy(isEditorOpen = false, editingLink = null) }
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

    val existing = localState.value.editingLink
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
      localState.update { it.copy(isEditorOpen = false, editingLink = null) }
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
    val current = uiState.value
    if (!current.canReorder) return
    val list = current.links.toMutableList()
    if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
    val moved = list.removeAt(fromIndex)
    list.add(toIndex, moved)
    val orderedIds = list.map { it.id }
    viewModelScope.launch {
      webLinksRepository.reorderWebLinks(orderedIds)
    }
  }

  fun dismissBanner() {
    bannerController.dismiss()
  }

  companion object {
    const val SYSTEM_DEFAULT_BROWSER_SENTINEL = "__system_default__"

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
