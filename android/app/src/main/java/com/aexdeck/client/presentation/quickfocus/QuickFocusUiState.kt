package com.aexdeck.client.presentation.quickfocus

import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.WindowsState
import com.aexdeck.client.presentation.common.InAppBanner

data class QuickFocusUiState(
  val connectionState: ConnectionState = ConnectionState.Disconnected,
  val windowsState: WindowsState = WindowsState(),
  val searchQuery: String = "",
  val selectedWorkspace: Int? = null,
  val selectedMonitorIndex: Int? = null,
  val focusingWindowId: String? = null,
  val isRefreshing: Boolean = false,
  val loadError: String = "",
  val appIconBytesById: Map<String, ByteArray> = emptyMap(),
  val banner: InAppBanner? = null,
) {
  val filteredWindows: List<DesktopWindow>
    get() = filterQuickFocusWindows(
      windows = windowsState.windows,
      searchQuery = searchQuery,
      selectedWorkspace = selectedWorkspace,
      selectedMonitorIndex = selectedMonitorIndex,
    )

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is QuickFocusUiState) return false
    return connectionState == other.connectionState &&
      windowsState == other.windowsState &&
      searchQuery == other.searchQuery &&
      selectedWorkspace == other.selectedWorkspace &&
      selectedMonitorIndex == other.selectedMonitorIndex &&
      focusingWindowId == other.focusingWindowId &&
      isRefreshing == other.isRefreshing &&
      loadError == other.loadError &&
      mapsContentEquals(appIconBytesById, other.appIconBytesById) &&
      banner == other.banner
  }

  override fun hashCode(): Int {
    var result = connectionState.hashCode()
    result = 31 * result + windowsState.hashCode()
    result = 31 * result + searchQuery.hashCode()
    result = 31 * result + (selectedWorkspace ?: -1)
    result = 31 * result + (selectedMonitorIndex ?: -1)
    result = 31 * result + (focusingWindowId?.hashCode() ?: 0)
    result = 31 * result + isRefreshing.hashCode()
    result = 31 * result + loadError.hashCode()
    result = 31 * result + mapContentHashCode(appIconBytesById)
    result = 31 * result + (banner?.hashCode() ?: 0)
    return result
  }
}

internal fun filterQuickFocusWindows(
  windows: List<DesktopWindow>,
  searchQuery: String,
  selectedWorkspace: Int?,
  selectedMonitorIndex: Int?,
): List<DesktopWindow> {
  val q = searchQuery.trim().lowercase()
  return windows.filter { win ->
    val wsOk = selectedWorkspace == null || win.workspaceIndex == selectedWorkspace
    val monOk = selectedMonitorIndex == null || win.monitorIndex == selectedMonitorIndex
    val queryOk = q.isEmpty() ||
      win.title.lowercase().contains(q) ||
      win.appName.lowercase().contains(q) ||
      win.monitorName.lowercase().contains(q)
    wsOk && monOk && queryOk
  }
}

private fun mapsContentEquals(
  first: Map<String, ByteArray>,
  second: Map<String, ByteArray>,
): Boolean {
  if (first.size != second.size) return false
  for ((key, value) in first) {
    val otherValue = second[key] ?: return false
    if (!value.contentEquals(otherValue)) return false
  }
  return true
}

private fun mapContentHashCode(map: Map<String, ByteArray>): Int {
  var sum = 0
  for ((key, value) in map) {
    sum += key.hashCode() xor value.contentHashCode()
  }
  return sum
}
