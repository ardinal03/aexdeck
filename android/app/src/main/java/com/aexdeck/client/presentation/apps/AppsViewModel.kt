package com.aexdeck.client.presentation.apps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.AppCategory
import com.aexdeck.client.domain.model.AppsCatalogState
import com.aexdeck.client.domain.model.DesktopApp
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.usecase.GetAppIconUseCase
import com.aexdeck.client.domain.usecase.GetAppsUseCase
import com.aexdeck.client.domain.usecase.LaunchAppUseCase
import com.aexdeck.client.domain.usecase.PinAppTileUseCase
import com.aexdeck.client.domain.usecase.RefreshAppsUseCase
import com.aexdeck.client.domain.usecase.UnpinAppTileUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
import com.aexdeck.client.presentation.common.InAppBanner
import com.aexdeck.client.presentation.common.InAppBannerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppsUiState(
  val catalog: AppsCatalogState = AppsCatalogState(),
  val searchQuery: String = "",
  val selectedCategory: AppCategory = AppCategory.ALL,
  val pinnedDesktopIds: Set<String> = emptySet(),
  val launchingDesktopId: String? = null,
  val iconBytesById: Map<String, ByteArray> = emptyMap(),
  val isLoading: Boolean = false,
  val isRefreshing: Boolean = false,
  val errorMessage: String = "",
  val statusMessage: String = "",
  val banner: InAppBanner? = null,
) {
  val filteredApps: List<DesktopApp>
    get() = filterAndSortApps(
      apps = catalog.apps,
      searchQuery = searchQuery,
      selectedCategory = selectedCategory,
    )

  val showGroupedSections: Boolean
    get() = selectedCategory == AppCategory.ALL &&
      searchQuery.isBlank() &&
      catalog.apps.any { it.isFavorite }

  val favoriteSectionApps: List<DesktopApp>
    get() = if (showGroupedSections) {
      catalog.apps
        .filter { it.isFavorite }
        .sortedWith(compareBy<DesktopApp> { it.favoriteOrder }.thenBy { it.name.lowercase() })
    } else {
      emptyList()
    }

  val otherSectionApps: List<DesktopApp>
    get() = if (showGroupedSections) {
      catalog.apps
        .filterNot { it.isFavorite }
        .sortedWith(compareBy<DesktopApp> { it.name.lowercase() }.thenBy { it.desktopId })
    } else {
      filteredApps
    }
}

internal fun filterAndSortApps(
  apps: List<DesktopApp>,
  searchQuery: String,
  selectedCategory: AppCategory,
): List<DesktopApp> {
  val q = searchQuery.trim().lowercase()
  return apps.asSequence()
    .filter { app ->
      when (selectedCategory) {
        AppCategory.ALL -> true
        AppCategory.FAVORITES -> app.isFavorite
        else -> app.category == selectedCategory
      }
    }
    .filter { app ->
      if (q.isEmpty()) {
        true
      } else {
        app.name.lowercase().contains(q) ||
          app.comment.lowercase().contains(q) ||
          app.desktopId.lowercase().contains(q) ||
          app.category.displayLabel.lowercase().contains(q)
      }
    }
    .sortedWith(
      compareByDescending<DesktopApp> { it.isFavorite }
        .thenBy { if (it.isFavorite) it.favoriteOrder else Int.MAX_VALUE }
        .thenBy { it.name.lowercase() }
        .thenBy { it.desktopId },
    )
    .toList()
}

@HiltViewModel
class AppsViewModel @Inject constructor(
  private val appsRepository: AppsRepository,
  private val macroRepository: MacroRepository,
  private val getAppsUseCase: GetAppsUseCase,
  private val refreshAppsUseCase: RefreshAppsUseCase,
  private val launchAppUseCase: LaunchAppUseCase,
  private val getAppIconUseCase: GetAppIconUseCase,
  private val pinAppTileUseCase: PinAppTileUseCase,
  private val unpinAppTileUseCase: UnpinAppTileUseCase,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    AppsUiState(
      catalog = appsRepository.appsCatalog.value,
      isLoading = !appsRepository.appsCatalog.value.synced,
    ),
  )
  val uiState: StateFlow<AppsUiState> = _uiState.asStateFlow()

  private val bannerController = InAppBannerController(viewModelScope) { banner ->
    _uiState.update { current ->
      when {
        banner == null -> current.copy(
          banner = null,
          statusMessage = "",
          errorMessage = if (current.catalog.apps.isEmpty()) current.errorMessage else "",
        )
        banner.severity == BannerSeverity.ERROR -> current.copy(
          banner = banner,
          statusMessage = "",
          errorMessage = banner.message,
        )
        else -> current.copy(
          banner = banner,
          statusMessage = banner.message,
          errorMessage = "",
        )
      }
    }
  }

  private val activeIconJobs = HashMap<String, Job>()
  private val pinningDesktopIds = HashSet<String>()
  private var loadJob: Job? = null

  fun dismissBanner() {
    bannerController.dismiss()
  }

  init {
    viewModelScope.launch {
      appsRepository.appsCatalog.collect { catalog ->
        val validIconIds = catalog.apps.mapNotNullTo(HashSet()) { app ->
          app.iconId.takeIf { it.isNotBlank() }
        }
        val cachedIcons = buildMap {
          for (app in catalog.apps) {
            if (app.iconId.isNotBlank()) {
              appsRepository.getCachedAppIconSync(app.iconId)?.let { put(app.iconId, it) }
            }
          }
        }
        _uiState.update { current ->
          val retained = current.iconBytesById.filterKeys { it in validIconIds }
          val merged = capIconMap(retained + cachedIcons)
          current.copy(
            catalog = catalog,
            iconBytesById = merged,
          )
        }
      }
    }

    viewModelScope.launch {
      macroRepository.observeMacroTiles().collect { tiles ->
        val pinnedIds = tiles
          .filter { it.isPinnedApp }
          .mapTo(mutableSetOf()) { it.desktopId }
        _uiState.update { it.copy(pinnedDesktopIds = pinnedIds) }
      }
    }

    loadInitial()
  }

  private fun loadInitial() {
    if (loadJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      val alreadySynced = appsRepository.appsCatalog.value.synced
      if (!alreadySynced) {
        _uiState.update { it.copy(isLoading = true, errorMessage = "") }
      }
      try {
        val result = getAppsUseCase()
        result.fold(
          onSuccess = {
            _uiState.update { it.copy(errorMessage = "") }
          },
          onFailure = { err ->
            val msg = err.message ?: "Unable to load Ubuntu applications"
            if (_uiState.value.catalog.apps.isEmpty()) {
              bannerController.dismiss()
              _uiState.update { it.copy(errorMessage = msg) }
            } else {
              bannerController.show(msg, BannerSeverity.ERROR)
            }
          },
        )
      } finally {
        if (loadJob === coroutineContext[Job]) {
          loadJob = null
          _uiState.update { it.copy(isLoading = false) }
        }
      }
    }
    loadJob = job
    job.start()
  }

  fun refresh() {
    if (_uiState.value.isRefreshing) return
    loadJob?.cancel()
    loadJob = null
    viewModelScope.launch {
      _uiState.update { it.copy(isRefreshing = true, isLoading = false, errorMessage = "") }
      if (_uiState.value.banner?.severity == BannerSeverity.ERROR) {
        bannerController.dismiss()
      }
      try {
        val result = refreshAppsUseCase()
        result.fold(
          onSuccess = { catalog ->
            _uiState.update { it.copy(errorMessage = "") }
            bannerController.show(
              message = "Found ${catalog.apps.size} Ubuntu apps",
              severity = BannerSeverity.INFO,
            )
          },
          onFailure = { err ->
            val msg = err.message ?: "Failed to refresh Ubuntu apps"
            if (_uiState.value.catalog.apps.isEmpty()) {
              bannerController.dismiss()
              _uiState.update { it.copy(errorMessage = msg) }
            } else {
              bannerController.show(msg, BannerSeverity.ERROR)
            }
          },
        )
      } finally {
        _uiState.update { it.copy(isRefreshing = false, isLoading = false) }
      }
    }
  }

  fun onSearchQueryChange(query: String) {
    _uiState.update { it.copy(searchQuery = query.take(MAX_SEARCH_QUERY_LEN)) }
  }

  fun onSelectCategory(category: AppCategory) {
    _uiState.update { it.copy(selectedCategory = category) }
  }

  fun clearFilters() {
    _uiState.update { it.copy(searchQuery = "", selectedCategory = AppCategory.ALL) }
  }

  fun ensureIconLoaded(iconId: String) {
    val cleanId = iconId.trim()
    if (cleanId.isEmpty()) return
    if (_uiState.value.iconBytesById.containsKey(cleanId)) return

    appsRepository.getCachedAppIconSync(cleanId)?.let { bytes ->
      _uiState.update { current ->
        current.copy(iconBytesById = capIconMap(current.iconBytesById + (cleanId to bytes)))
      }
      return
    }

    if (activeIconJobs[cleanId]?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val bytes = getAppIconUseCase(cleanId)
        if (bytes != null && bytes.isNotEmpty()) {
          _uiState.update { current ->
            current.copy(iconBytesById = capIconMap(current.iconBytesById + (cleanId to bytes)))
          }
        }
      } finally {
        if (activeIconJobs[cleanId] === coroutineContext[Job]) {
          activeIconJobs.remove(cleanId)
        }
      }
    }
    activeIconJobs[cleanId] = job
    job.start()
  }

  fun launchApp(app: DesktopApp) {
    if (_uiState.value.launchingDesktopId != null) return
    viewModelScope.launch {
      _uiState.update { it.copy(launchingDesktopId = app.desktopId) }
      try {
        val result = launchAppUseCase(app.desktopId)
        val parsed = if (result.success && result.output.isNotBlank()) {
          AexDeckProtocol.parseAppLaunchResultJson(result.output)
        } else {
          null
        }
        val label = parsed?.name?.ifBlank { app.name } ?: app.name
        if (result.success && parsed?.launched != false) {
          bannerController.show(
            message = "Launched $label",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = "Launch failed: ${result.error.ifBlank { "Unable to start $label" }}",
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        _uiState.update { it.copy(launchingDesktopId = null) }
      }
    }
  }

  fun togglePin(app: DesktopApp) {
    val desktopId = app.desktopId.trim()
    if (desktopId.isEmpty() || !pinningDesktopIds.add(desktopId)) return
    val currentlyPinned = desktopId in _uiState.value.pinnedDesktopIds
    viewModelScope.launch {
      try {
        if (currentlyPinned) {
          unpinAppTileUseCase(desktopId)
          bannerController.show(
            message = "Unpinned ${app.name} from Macro Deck",
            severity = BannerSeverity.INFO,
          )
        } else {
          pinAppTileUseCase(app)
          bannerController.show(
            message = "Pinned ${app.name} to Macro Deck",
            severity = BannerSeverity.SUCCESS,
          )
        }
      } finally {
        pinningDesktopIds.remove(desktopId)
      }
    }
  }

  private fun capIconMap(map: Map<String, ByteArray>): Map<String, ByteArray> {
    if (map.size <= MAX_UI_ICON_ENTRIES) return map
    return map.entries.toList().takeLast(MAX_UI_ICON_ENTRIES).associate { it.key to it.value }
  }

  override fun onCleared() {
    super.onCleared()
    loadJob?.cancel()
    loadJob = null
    activeIconJobs.values.forEach { it.cancel() }
    activeIconJobs.clear()
    pinningDesktopIds.clear()
  }

  private companion object {
    const val MAX_SEARCH_QUERY_LEN = 100
    const val MAX_UI_ICON_ENTRIES = 96
  }
}
