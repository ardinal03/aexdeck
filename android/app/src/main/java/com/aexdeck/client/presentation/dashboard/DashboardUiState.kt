package com.aexdeck.client.presentation.dashboard

import com.aexdeck.client.domain.model.AppsCatalogState
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DesktopNotification
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionTileAction
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.KeepScreenAwakePolicy
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.domain.model.MediaState
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.domain.model.WindowsState
import com.aexdeck.client.presentation.common.InAppBanner
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

data class DashboardUiState(
  val connectionState: ConnectionState = ConnectionState.Disconnected,
  val isLocalNetworkAvailable: Boolean = true,
  val volumeState: VolumeState = VolumeState(),
  val isDraggingVolume: Boolean = false,
  val mediaState: MediaState = MediaState(),
  val displayState: DisplayState = DisplayState(),
  val batteryState: BatteryState = BatteryState(),
  val powerState: PowerState = PowerState(),
  val isTogglingFan: Boolean = false,
  val isCyclingPowerProfile: Boolean = false,
  val isTogglingNightLight: Boolean = false,
  val keepScreenAwake: Boolean = KeepScreenAwakePolicy.DEFAULT_ENABLED,
  val keepScreenAwakeMinBatteryPercent: Int = KeepScreenAwakePolicy.DEFAULT_MIN_BATTERY_PERCENT,
  val notificationsEnabled: Boolean = true,
  val mutedNotificationApps: Set<String> = emptySet(),
  val notificationHistory: List<DesktopNotification> = emptyList(),
  val hasUnreadNotifications: Boolean = false,
  val audioState: AudioState = AudioState(),
  val appsCatalog: AppsCatalogState = AppsCatalogState(),
  val windowsState: WindowsState = WindowsState(),
  val extensionsState: HostExtensionsState = HostExtensionsState(),
  val extensionVars: Map<String, Map<String, String>> = emptyMap(),
  val appWindowsSheetTile: MacroTile? = null,
  val selectedBatteryDeviceId: String? = null,
  val isRefreshingBattery: Boolean = false,
  val mediaArtworkBytes: ByteArray? = null,
  val mediaArtworkBytesId: String = "",
  val failedArtworkId: String = "",
  val pendingMediaSeekSeconds: Int = 0,
  val mediaSeekPulseKey: Int = 0,
  val macroTiles: ImmutableList<MacroTile> = persistentListOf(),
  val isEditDeckMode: Boolean = false,
  val appIconBytesById: Map<String, ByteArray> = emptyMap(),
  val lastPingMs: Long? = null,
  val executingTileId: String? = null,
  val pendingLockScreenConfirm: Boolean = false,
  val pendingConfirmExtensionTile: MacroTile? = null,
  val lastMessage: String = "",
  val banner: InAppBanner? = null,
) {
  val pinnedApps: List<MacroTile>
    get() = macroTiles.filter { it.isPinnedApp }

  val hasPinnedApps: Boolean
    get() = macroTiles.any { it.isPinnedApp }

  val pinnedDeckTiles: List<MacroTile>
    get() = macroTiles.filter { tile ->
      when {
        tile.isPinnedApp -> true
        tile.isPinnedExtension -> extensionsState.isExtensionEnabled(tile.extensionId)
        else -> false
      }
    }

  val hasPinnedDeckTiles: Boolean
    get() = pinnedDeckTiles.isNotEmpty()

  val hasAvailableExtensionTileActions: Boolean
    get() = extensionsState.extensions.any { it.isRunning && it.tileActions.isNotEmpty() }

  fun extensionVarValue(extensionId: String, key: String): String? {
    if (extensionId.isBlank() || key.isBlank()) return null
    return extensionVars[extensionId]?.get(key)
  }

  fun isExtensionTileActive(tile: MacroTile): Boolean =
    tile.isPinnedExtension &&
      extensionVarValue(tile.extensionId, tile.stateVar)?.equals("true", ignoreCase = true) == true

  fun extensionTileBadge(tile: MacroTile): String? =
    if (tile.isPinnedExtension && tile.badgeVar.isNotBlank()) {
      extensionVarValue(tile.extensionId, tile.badgeVar)?.takeIf { it.isNotBlank() }
    } else {
      null
    }

  fun findExtensionTileAction(tile: MacroTile): Pair<HostExtensionInfo, HostExtensionTileAction>? {
    if (!tile.isPinnedExtension) return null
    val ext = extensionsState.extensions.firstOrNull { it.id == tile.extensionId } ?: return null
    val action = ext.tileActions.firstOrNull { it.action == tile.action } ?: return null
    return ext to action
  }

  val isLockScreenExecuting: Boolean
    get() = executingTileId == DashboardViewModel.LOCK_SCREEN_TILE_ID

  val quickFocusEnabled: Boolean
    get() = extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)

  /**
   * Host-side extension gate for Notification Mirroring (distinct from the local user
   * preference [notificationsEnabled] toggle in Settings).
   */
  val notificationsExtensionEnabled: Boolean
    get() = extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_NOTIFICATIONS)

  val displayEnabled: Boolean
    get() = extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)

  val powerEnabled: Boolean
    get() = extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)

  val batteryEnabled: Boolean
    get() = extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)

  val webEnabled: Boolean
    get() = extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_WEB)

  fun matchingWindowsForTile(tile: MacroTile): List<DesktopWindow> {
    val desktopId = tile.desktopId.trim()
    if (!quickFocusEnabled || desktopId.isEmpty() || !windowsState.available) return emptyList()
    return windowsState.windows.filter { it.desktopId.equals(desktopId, ignoreCase = true) }
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is DashboardUiState) return false
    return connectionState == other.connectionState &&
      isLocalNetworkAvailable == other.isLocalNetworkAvailable &&
      volumeState == other.volumeState &&
      isDraggingVolume == other.isDraggingVolume &&
      mediaState == other.mediaState &&
      displayState == other.displayState &&
      batteryState == other.batteryState &&
      powerState == other.powerState &&
      isTogglingFan == other.isTogglingFan &&
      isCyclingPowerProfile == other.isCyclingPowerProfile &&
      isTogglingNightLight == other.isTogglingNightLight &&
      keepScreenAwake == other.keepScreenAwake &&
      keepScreenAwakeMinBatteryPercent == other.keepScreenAwakeMinBatteryPercent &&
      notificationsEnabled == other.notificationsEnabled &&
      mutedNotificationApps == other.mutedNotificationApps &&
      notificationHistory == other.notificationHistory &&
      hasUnreadNotifications == other.hasUnreadNotifications &&
      audioState == other.audioState &&
      appsCatalog == other.appsCatalog &&
      windowsState == other.windowsState &&
      extensionsState == other.extensionsState &&
      extensionVars == other.extensionVars &&
      appWindowsSheetTile == other.appWindowsSheetTile &&
      selectedBatteryDeviceId == other.selectedBatteryDeviceId &&
      isRefreshingBattery == other.isRefreshingBattery &&
      (mediaArtworkBytes?.contentEquals(other.mediaArtworkBytes) ?: (other.mediaArtworkBytes == null)) &&
      mediaArtworkBytesId == other.mediaArtworkBytesId &&
      failedArtworkId == other.failedArtworkId &&
      pendingMediaSeekSeconds == other.pendingMediaSeekSeconds &&
      mediaSeekPulseKey == other.mediaSeekPulseKey &&
      macroTiles == other.macroTiles &&
      isEditDeckMode == other.isEditDeckMode &&
      mapsContentEquals(appIconBytesById, other.appIconBytesById) &&
      lastPingMs == other.lastPingMs &&
      executingTileId == other.executingTileId &&
      pendingLockScreenConfirm == other.pendingLockScreenConfirm &&
      pendingConfirmExtensionTile == other.pendingConfirmExtensionTile &&
      lastMessage == other.lastMessage &&
      banner == other.banner
  }

  override fun hashCode(): Int {
    var result = connectionState.hashCode()
    result = 31 * result + isLocalNetworkAvailable.hashCode()
    result = 31 * result + volumeState.hashCode()
    result = 31 * result + isDraggingVolume.hashCode()
    result = 31 * result + mediaState.hashCode()
    result = 31 * result + displayState.hashCode()
    result = 31 * result + batteryState.hashCode()
    result = 31 * result + powerState.hashCode()
    result = 31 * result + isTogglingFan.hashCode()
    result = 31 * result + isCyclingPowerProfile.hashCode()
    result = 31 * result + isTogglingNightLight.hashCode()
    result = 31 * result + keepScreenAwake.hashCode()
    result = 31 * result + keepScreenAwakeMinBatteryPercent
    result = 31 * result + notificationsEnabled.hashCode()
    result = 31 * result + mutedNotificationApps.hashCode()
    result = 31 * result + notificationHistory.hashCode()
    result = 31 * result + hasUnreadNotifications.hashCode()
    result = 31 * result + audioState.hashCode()
    result = 31 * result + appsCatalog.hashCode()
    result = 31 * result + windowsState.hashCode()
    result = 31 * result + extensionsState.hashCode()
    result = 31 * result + extensionVars.hashCode()
    result = 31 * result + (appWindowsSheetTile?.hashCode() ?: 0)
    result = 31 * result + (selectedBatteryDeviceId?.hashCode() ?: 0)
    result = 31 * result + isRefreshingBattery.hashCode()
    result = 31 * result + (mediaArtworkBytes?.contentHashCode() ?: 0)
    result = 31 * result + mediaArtworkBytesId.hashCode()
    result = 31 * result + failedArtworkId.hashCode()
    result = 31 * result + pendingMediaSeekSeconds
    result = 31 * result + mediaSeekPulseKey
    result = 31 * result + macroTiles.hashCode()
    result = 31 * result + isEditDeckMode.hashCode()
    result = 31 * result + mapContentHashCode(appIconBytesById)
    result = 31 * result + (lastPingMs?.hashCode() ?: 0)
    result = 31 * result + (executingTileId?.hashCode() ?: 0)
    result = 31 * result + pendingLockScreenConfirm.hashCode()
    result = 31 * result + (pendingConfirmExtensionTile?.hashCode() ?: 0)
    result = 31 * result + lastMessage.hashCode()
    result = 31 * result + (banner?.hashCode() ?: 0)
    return result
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
