package com.aexdeck.client.domain.repository

import com.aexdeck.client.domain.model.AppPreferences
import com.aexdeck.client.domain.model.AppsCatalogState
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DesktopApp
import com.aexdeck.client.domain.model.DesktopNotification
import com.aexdeck.client.domain.model.DeviceIdentity
import com.aexdeck.client.domain.model.DiscoveredHost
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.HostExtensionTileAction
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.domain.model.MediaArtwork
import com.aexdeck.client.domain.model.MediaState
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.domain.model.SavedHost
import com.aexdeck.client.domain.model.SystemPowerAction
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.domain.model.WebLink
import com.aexdeck.client.domain.model.WebOpenMode
import com.aexdeck.client.domain.model.WebProfilesCatalog
import com.aexdeck.client.domain.model.WindowsState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement

interface DiscoveryRepository {
  suspend fun discoverHosts(udpPort: Int, timeoutMs: Long = 2_500L): List<DiscoveredHost>
  fun observeHostWakeRequests(udpPort: Int): Flow<DiscoveredHost>
}

interface ConnectionRepository {
  val connectionState: StateFlow<ConnectionState>
  val extensionsState: StateFlow<HostExtensionsState>
  val extensionVars: StateFlow<Map<String, Map<String, String>>>
  val isLocalNetworkAvailable: StateFlow<Boolean>
  val localNetworkChanges: StateFlow<Long>
  val lastDisconnectReason: StateFlow<String?>
  fun getDeviceIdentity(): DeviceIdentity
  fun markManualDisconnect()
  fun isAutoReconnectAllowed(): Boolean
  suspend fun connect(host: DiscoveredHost, suppressUnreachableError: Boolean = false)
  suspend fun handleHostWake(host: DiscoveredHost): Boolean
  suspend fun dropStaleConnectionForNetworkChange()
  fun promoteSuppressedError()
  suspend fun disconnect()
  suspend fun ping(): Result<Long>
}

interface MacroRepository {
  val volumeState: StateFlow<VolumeState>
  fun observeMacroTiles(): Flow<List<MacroTile>>
  suspend fun ensureDefaultTiles()
  suspend fun reorderMacroTiles(orderedIds: List<String>)
  suspend fun pinAppTile(app: DesktopApp)
  suspend fun unpinAppTile(desktopId: String)
  suspend fun pinExtensionTile(
    extensionId: String,
    action: HostExtensionTileAction,
    title: String = action.label,
    paramsJson: String = "",
    iconId: String = "",
  ): MacroTile
  suspend fun updateExtensionTile(
    tileId: String,
    title: String,
    paramsJson: String,
  )
  suspend fun unpinTileById(id: String)
  suspend fun getExtensionIcon(iconId: String): ByteArray?
  fun getCachedExtensionIconSync(iconId: String): ByteArray?
  fun clearExtensionIconCache() = Unit
  suspend fun syncPinnedAppMetadata(apps: List<DesktopApp>)
  suspend fun sendMacro(macroId: String, action: String, params: JsonElement? = null): MacroResult
  suspend fun refreshVolume(): MacroResult
  suspend fun setVolume(volume: Int): MacroResult
  suspend fun toggleMute(): MacroResult
}

interface AppsRepository {
  val appsCatalog: StateFlow<AppsCatalogState>
  suspend fun fetchApps(forceRefresh: Boolean = false): Result<AppsCatalogState>
  suspend fun launchApp(desktopId: String): MacroResult
  suspend fun getAppIcon(iconId: String): ByteArray?
  fun getCachedAppIconSync(iconId: String): ByteArray?
  fun clearSessionCache()
}

interface MediaRepository {
  val mediaState: StateFlow<MediaState>
  suspend fun refreshMedia(): MacroResult
  suspend fun playPause(): MacroResult
  suspend fun next(): MacroResult
  suspend fun previous(): MacroResult
  suspend fun seekRelative(offsetUs: Long): MacroResult
  suspend fun selectPlayer(playerId: String): MacroResult
  suspend fun getArtwork(artworkId: String): MediaArtwork?
}

interface DisplayRepository {
  val displayState: StateFlow<DisplayState>
  suspend fun getDisplay(): MacroResult
  suspend fun refreshDisplay(): MacroResult
  suspend fun setDisplayBrightness(displayId: String, brightness: Int): MacroResult
  suspend fun setAllBrightness(brightness: Int): MacroResult
  suspend fun setNightLight(enabled: Boolean? = null, temperature: Int? = null): MacroResult
}

interface BatteryRepository {
  val batteryState: StateFlow<BatteryState>
  suspend fun getBattery(): MacroResult
  suspend fun refreshBattery(): MacroResult
}

interface PowerRepository {
  val powerState: StateFlow<PowerState>
  suspend fun getPower(): MacroResult
  suspend fun refreshPower(): MacroResult
  suspend fun setPowerProfile(profile: PowerProfile): MacroResult
  suspend fun setFanMode(mode: FanMode): MacroResult
  suspend fun executePowerAction(action: SystemPowerAction): MacroResult
}

interface AudioRepository {
  val audioState: StateFlow<AudioState>
  suspend fun getAudio(): MacroResult
  suspend fun refreshAudio(): MacroResult
  suspend fun setDefaultSink(sinkName: String, moveStreams: Boolean = true): MacroResult
  suspend fun setDefaultSource(sourceName: String, moveStreams: Boolean = true): MacroResult
  suspend fun setMicVolume(volume: Int): MacroResult
  suspend fun toggleMicMute(): MacroResult
  suspend fun setMicMute(muted: Boolean): MacroResult
  suspend fun setAppVolume(streamId: Int, volume: Int): MacroResult
  suspend fun setAppMute(streamId: Int, muted: Boolean): MacroResult
  suspend fun moveAppSink(streamId: Int, sinkName: String): MacroResult
}

interface PreferencesRepository {
  val preferences: Flow<AppPreferences>
  suspend fun setDevMode(enabled: Boolean)
  suspend fun setManualAddress(address: String)
  suspend fun setLinkDisplays(enabled: Boolean)
  suspend fun setSelectedChromeProfile(profileDir: String)
  suspend fun setLastWebOpenMode(openMode: String)
  suspend fun setWebLinksSeeded(seeded: Boolean)
  suspend fun setManualDisconnect(disconnected: Boolean)
  suspend fun setKeepScreenAwake(enabled: Boolean)
  suspend fun setKeepScreenAwakeMinBatteryPercent(percent: Int)
  suspend fun setNotificationsEnabled(enabled: Boolean)
  suspend fun setNotificationAppMuted(appName: String, muted: Boolean)
}

interface NotificationMirrorRepository {
  val history: StateFlow<List<DesktopNotification>>
  val hasUnread: StateFlow<Boolean>
  val pendingOpenHistorySheet: StateFlow<Boolean>
  fun markAllRead()
  fun clearHistory()
  fun removeAppFromHistory(appName: String)
  fun clearForHostChange()
  fun requestOpenHistorySheet()
  fun consumeOpenHistorySheetRequest()
}

interface WebLinksRepository {
  val profilesCatalog: StateFlow<WebProfilesCatalog>
  fun observeWebLinks(): Flow<List<WebLink>>
  suspend fun ensurePresetWebLinks()
  suspend fun upsertWebLink(link: WebLink)
  suspend fun deleteWebLink(id: String)
  suspend fun reorderWebLinks(orderedIds: List<String>)
  suspend fun fetchChromeProfiles(): Result<WebProfilesCatalog>
  suspend fun openWebLink(url: String, profileDir: String, openMode: WebOpenMode): MacroResult
  fun clearSessionCache()
}

interface SavedHostRepository {
  fun observeSavedHosts(): Flow<List<SavedHost>>
  suspend fun getMostRecentHost(): SavedHost?
  suspend fun saveConnectedHost(host: DiscoveredHost, hostId: String)
  suspend fun removeSavedHost(address: String, tcpPort: Int)
}

interface WindowsRepository {
  val windowsState: StateFlow<WindowsState>
  suspend fun getWindows(): MacroResult
  suspend fun focusWindow(windowId: String): MacroResult
}
