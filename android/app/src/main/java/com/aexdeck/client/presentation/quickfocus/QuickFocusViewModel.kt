package com.aexdeck.client.presentation.quickfocus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.WindowsState
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.WindowsRepository
import com.aexdeck.client.domain.usecase.FocusWindowUseCase
import com.aexdeck.client.domain.usecase.GetAppIconUseCase
import com.aexdeck.client.domain.usecase.GetWindowsUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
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

@HiltViewModel
class QuickFocusViewModel @Inject constructor(
  private val connectionRepository: ConnectionRepository,
  private val windowsRepository: WindowsRepository,
  private val appsRepository: AppsRepository,
  private val getWindowsUseCase: GetWindowsUseCase,
  private val focusWindowUseCase: FocusWindowUseCase,
  private val getAppIconUseCase: GetAppIconUseCase,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    QuickFocusUiState(
      connectionState = connectionRepository.connectionState.value,
      windowsState = if (connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) {
        windowsRepository.windowsState.value
      } else {
        WindowsState()
      },
    ),
  )
  val uiState: StateFlow<QuickFocusUiState> = _uiState.asStateFlow()

  private val bannerController = InAppBannerController(viewModelScope) { banner ->
    _uiState.update { it.copy(banner = banner) }
  }

  private var refreshJob: Job? = null
  private var focusJob: Job? = null
  private val activeIconJobs = HashMap<String, Job>()

  init {
    viewModelScope.launch {
      connectionRepository.connectionState.collect { conn ->
        if (conn !is ConnectionState.Connected) {
          cancelAllJobs()
        }
        _uiState.update { current ->
          current.copy(
            connectionState = conn,
            focusingWindowId = if (conn is ConnectionState.Connected) current.focusingWindowId else null,
            isRefreshing = if (conn is ConnectionState.Connected) current.isRefreshing else false,
            loadError = if (conn is ConnectionState.Connected) current.loadError else "",
            appIconBytesById = if (conn is ConnectionState.Connected) current.appIconBytesById else emptyMap(),
          )
        }
      }
    }

    viewModelScope.launch {
      var wasEnabled = connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)
      connectionRepository.extensionsState.collect { extState ->
        val isEnabled = extState.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)
        if (extState.synced && !isEnabled) {
          cancelAllJobs()
          _uiState.update { current ->
            current.copy(
              windowsState = WindowsState(),
              focusingWindowId = null,
              isRefreshing = false,
              loadError = "",
              appIconBytesById = emptyMap(),
            )
          }
        } else if (!wasEnabled && isEnabled && connectionRepository.connectionState.value is ConnectionState.Connected) {
          refreshWindows()
        }
        wasEnabled = isEnabled
      }
    }

    viewModelScope.launch {
      windowsRepository.windowsState.collect { remote ->
        if (!connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) {
          return@collect
        }
        _uiState.update { current ->
          val validWs = current.selectedWorkspace?.takeIf { ws ->
            remote.hasMultipleWorkspaces && ws in 0 until remote.workspaceCount
          }
          val validMon = current.selectedMonitorIndex?.takeIf { monIdx ->
            remote.distinctMonitors.size > 1 && remote.distinctMonitors.any { it.first == monIdx }
          }
          current.copy(
            windowsState = remote,
            loadError = if (remote.synced) "" else current.loadError,
            selectedWorkspace = validWs,
            selectedMonitorIndex = validMon,
          )
        }
        ensureWindowIconsLoaded(remote.windows)
      }
    }

    if (isQuickFocusEnabled()) {
      refreshWindows()
    }
  }

  private fun isQuickFocusEnabled(): Boolean =
    connectionRepository.connectionState.value is ConnectionState.Connected &&
      connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)

  private fun cancelAllJobs() {
    refreshJob?.cancel()
    refreshJob = null
    focusJob?.cancel()
    focusJob = null
    activeIconJobs.values.forEach { it.cancel() }
    activeIconJobs.clear()
    bannerController.dismiss()
  }

  fun refreshWindows() {
    if (!isQuickFocusEnabled()) return
    if (refreshJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isRefreshing = true, loadError = "") }
      try {
        val res = getWindowsUseCase()
        if (!isQuickFocusEnabled()) return@launch
        if (!res.success) {
          val isUnsupported = res.error.contains("not allowlisted", ignoreCase = true)
          if (!_uiState.value.windowsState.synced) {
            _uiState.update { current ->
              current.copy(
                loadError = if (isUnsupported) {
                  "This Ubuntu host version does not support Quick Focus yet. Update AEXDeck on Ubuntu to enable it."
                } else {
                  res.error.ifBlank { "Unable to load open windows" }
                },
              )
            }
          } else if (res.error.isNotBlank()) {
            bannerController.show(
              message = res.error,
              severity = BannerSeverity.ERROR,
            )
          }
        }
      } finally {
        if (refreshJob === coroutineContext[Job]) {
          refreshJob = null
          _uiState.update { it.copy(isRefreshing = false) }
        }
      }
    }
    refreshJob = job
    job.start()
  }

  fun focusWindow(window: DesktopWindow) {
    if (!isQuickFocusEnabled()) return
    if (_uiState.value.focusingWindowId != null || focusJob?.isActive == true) return

    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(focusingWindowId = window.id) }
      try {
        val res = focusWindowUseCase(window.id)
        if (!isQuickFocusEnabled()) return@launch
        if (res.success) {
          val label = window.appName.ifBlank { window.title.ifBlank { "Window" } }
          bannerController.show(
            message = "Focused $label",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Failed to focus window" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (focusJob === coroutineContext[Job]) {
          focusJob = null
          _uiState.update { current ->
            if (current.focusingWindowId == window.id) current.copy(focusingWindowId = null) else current
          }
        }
      }
    }
    focusJob = job
    job.start()
  }

  fun onSearchQueryChange(query: String) {
    _uiState.update { it.copy(searchQuery = query.take(MAX_SEARCH_QUERY_LEN)) }
  }

  fun selectWorkspace(workspaceIndex: Int?) {
    _uiState.update { current ->
      val next = if (current.selectedWorkspace == workspaceIndex) null else workspaceIndex
      current.copy(selectedWorkspace = next)
    }
  }

  fun selectMonitor(monitorIndex: Int?) {
    _uiState.update { current ->
      val next = if (current.selectedMonitorIndex == monitorIndex) null else monitorIndex
      current.copy(selectedMonitorIndex = next)
    }
  }

  fun clearFilters() {
    _uiState.update { it.copy(selectedWorkspace = null, selectedMonitorIndex = null) }
  }

  fun dismissBanner() {
    bannerController.dismiss()
  }

  fun notifyCommandCopied() {
    bannerController.show(
      message = "Setup command copied",
      severity = BannerSeverity.INFO,
    )
  }

  private fun ensureWindowIconsLoaded(windows: List<DesktopWindow>) {
    if (!isQuickFocusEnabled()) return
    val activeIconIds = windows.mapNotNullTo(HashSet()) { it.iconId.trim().takeIf { id -> id.isNotEmpty() } }
    _uiState.update { current ->
      val pruned = current.appIconBytesById.filterKeys { it in activeIconIds }
      if (pruned.size != current.appIconBytesById.size) {
        current.copy(appIconBytesById = pruned)
      } else {
        current
      }
    }
    for (iconId in activeIconIds) {
      if (!isQuickFocusEnabled()) return
      if (_uiState.value.appIconBytesById.containsKey(iconId)) continue
      val cached = appsRepository.getCachedAppIconSync(iconId)
      if (cached != null) {
        _uiState.update { current ->
          if (current.windowsState.windows.any { it.iconId.trim() == iconId }) {
            current.copy(appIconBytesById = capIconMap(current.appIconBytesById + (iconId to cached)))
          } else {
            current
          }
        }
        continue
      }
      if (activeIconJobs[iconId]?.isActive == true) continue
      val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
        try {
          val bytes = getAppIconUseCase(iconId)
          if (bytes != null && bytes.isNotEmpty() && isQuickFocusEnabled()) {
            _uiState.update { current ->
              if (current.windowsState.windows.any { it.iconId.trim() == iconId }) {
                current.copy(appIconBytesById = capIconMap(current.appIconBytesById + (iconId to bytes)))
              } else {
                current
              }
            }
          }
        } finally {
          if (activeIconJobs[iconId] === coroutineContext[Job]) {
            activeIconJobs.remove(iconId)
          }
        }
      }
      activeIconJobs[iconId] = job
      job.start()
    }
  }

  private fun capIconMap(map: Map<String, ByteArray>): Map<String, ByteArray> {
    if (map.size <= MAX_UI_ICON_ENTRIES) return map
    return map.entries.toList().takeLast(MAX_UI_ICON_ENTRIES).associate { it.key to it.value }
  }

  companion object {
    private const val MAX_SEARCH_QUERY_LEN = 100
    private const val MAX_UI_ICON_ENTRIES = 64
  }
}
