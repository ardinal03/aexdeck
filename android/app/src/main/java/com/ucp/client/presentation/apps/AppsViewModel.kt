package com.ucp.client.presentation.apps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.domain.model.AppCategory
import com.ucp.client.domain.model.AppsCatalogState
import com.ucp.client.domain.model.DesktopApp
import com.ucp.client.domain.repository.AppsRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.usecase.GetAppIconUseCase
import com.ucp.client.domain.usecase.GetAppsUseCase
import com.ucp.client.domain.usecase.LaunchAppUseCase
import com.ucp.client.domain.usecase.PinAppTileUseCase
import com.ucp.client.domain.usecase.RefreshAppsUseCase
import com.ucp.client.domain.usecase.UnpinAppTileUseCase
import com.ucp.client.presentation.common.BannerSeverity
import com.ucp.client.presentation.common.InAppBanner
import com.ucp.client.presentation.common.InAppBannerController
import dagger.hilt.android.lifecycle.HiltViewModel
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

  fun dismissBanner() {
    bannerController.dismiss()
  }

  init {
    viewModelScope.launch {
      appsRepository.appsCatalog.collect { catalog ->
        val cachedIcons = buildMap {
          for (app in catalog.apps) {
            if (app.iconId.isNotBlank()) {
              appsRepository.getCachedAppIconSync(app.iconId)?.let { put(app.iconId, it) }
            }
          }
        }
        _uiState.update { current ->
          current.copy(
            catalog = catalog,
            iconBytesById = if (cachedIcons.isEmpty()) current.iconBytesById else current.iconBytesById + cachedIcons,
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
    viewModelScope.launch {
      val alreadySynced = appsRepository.appsCatalog.value.synced
      if (!alreadySynced) {
        _uiState.update { it.copy(isLoading = true, errorMessage = "") }
      }
      val result = getAppsUseCase()
      result.fold(
        onSuccess = {
          _uiState.update { it.copy(isLoading = false, errorMessage = "") }
        },
        onFailure = { err ->
          val msg = err.message ?: "Unable to load Ubuntu applications"
          if (_uiState.value.catalog.apps.isEmpty()) {
            bannerController.dismiss()
            _uiState.update {
              it.copy(
                isLoading = false,
                errorMessage = msg,
              )
            }
          } else {
            _uiState.update { it.copy(isLoading = false) }
            bannerController.show(msg, BannerSeverity.ERROR)
          }
        },
      )
    }
  }

  fun refresh() {
    if (_uiState.value.isRefreshing) return
    viewModelScope.launch {
      _uiState.update { it.copy(isRefreshing = true, errorMessage = "") }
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
    _uiState.update { it.copy(searchQuery = query) }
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
        current.copy(iconBytesById = current.iconBytesById + (cleanId to bytes))
      }
      return
    }

    if (activeIconJobs[cleanId]?.isActive == true) return
    val job = viewModelScope.launch {
      try {
        val bytes = getAppIconUseCase(cleanId)
        if (bytes != null && bytes.isNotEmpty()) {
          _uiState.update { current ->
            current.copy(iconBytesById = current.iconBytesById + (cleanId to bytes))
          }
        }
      } finally {
        activeIconJobs.remove(cleanId)
      }
    }
    if (job.isActive) {
      activeIconJobs[cleanId] = job
    }
  }

  fun launchApp(app: DesktopApp) {
    if (_uiState.value.launchingDesktopId != null) return
    viewModelScope.launch {
      _uiState.update { it.copy(launchingDesktopId = app.desktopId) }
      try {
        val result = launchAppUseCase(app.desktopId)
        val parsed = if (result.success && result.output.isNotBlank()) {
          UcpProtocol.parseAppLaunchResultJson(result.output)
        } else {
          null
        }
        val label = parsed?.name?.ifBlank { app.name } ?: app.name
        if (result.success) {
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
    val currentlyPinned = app.desktopId in _uiState.value.pinnedDesktopIds
    viewModelScope.launch {
      if (currentlyPinned) {
        unpinAppTileUseCase(app.desktopId)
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
    }
  }

  override fun onCleared() {
    super.onCleared()
    activeIconJobs.values.forEach { it.cancel() }
    activeIconJobs.clear()
  }
}
