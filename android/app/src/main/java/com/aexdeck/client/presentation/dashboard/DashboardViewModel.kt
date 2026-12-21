package com.aexdeck.client.presentation.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aexdeck.client.data.local.AexDeckDatabase
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.domain.model.AppsCatalogState
import com.aexdeck.client.domain.model.AudioState
import com.aexdeck.client.domain.model.BatteryState
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.DesktopWindow
import com.aexdeck.client.domain.model.DisplayState
import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.HostExtensionInfo
import com.aexdeck.client.domain.model.HostExtensionTileAction
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.domain.model.MediaState
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.PowerState
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.domain.model.WindowsState
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.AudioRepository
import com.aexdeck.client.domain.repository.BatteryRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.DisplayRepository
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.repository.MediaRepository
import com.aexdeck.client.domain.repository.NotificationMirrorRepository
import com.aexdeck.client.domain.repository.PowerRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.domain.repository.WindowsRepository
import com.aexdeck.client.domain.usecase.DisconnectHostUseCase
import com.aexdeck.client.domain.usecase.FocusWindowUseCase
import com.aexdeck.client.domain.usecase.GetAppIconUseCase
import com.aexdeck.client.domain.usecase.GetAppsUseCase
import com.aexdeck.client.domain.usecase.GetAudioStateUseCase
import com.aexdeck.client.domain.usecase.GetBatteryStateUseCase
import com.aexdeck.client.domain.usecase.GetDisplayStateUseCase
import com.aexdeck.client.domain.usecase.GetMediaArtworkUseCase
import com.aexdeck.client.domain.usecase.GetPowerStateUseCase
import com.aexdeck.client.domain.usecase.GetWindowsUseCase
import com.aexdeck.client.domain.usecase.LaunchAppUseCase
import com.aexdeck.client.domain.usecase.MediaNextUseCase
import com.aexdeck.client.domain.usecase.MediaPreviousUseCase
import com.aexdeck.client.domain.usecase.MediaSeekRelativeUseCase
import com.aexdeck.client.domain.usecase.PingHostUseCase
import com.aexdeck.client.domain.usecase.RefreshBatteryStateUseCase
import com.aexdeck.client.domain.usecase.RefreshMediaUseCase
import com.aexdeck.client.domain.usecase.RefreshVolumeUseCase
import com.aexdeck.client.domain.usecase.SelectMediaPlayerUseCase
import com.aexdeck.client.domain.usecase.SendMacroUseCase
import com.aexdeck.client.domain.usecase.SetFanModeUseCase
import com.aexdeck.client.domain.usecase.SetNightLightUseCase
import com.aexdeck.client.domain.usecase.SetPowerProfileUseCase
import com.aexdeck.client.domain.usecase.SetVolumeUseCase
import com.aexdeck.client.domain.usecase.ToggleMediaPlayPauseUseCase
import com.aexdeck.client.domain.usecase.ToggleMicMuteUseCase
import com.aexdeck.client.domain.usecase.ToggleMuteUseCase
import com.aexdeck.client.domain.usecase.UnpinAppTileUseCase
import com.aexdeck.client.presentation.common.BannerSeverity
import com.aexdeck.client.presentation.common.InAppBannerController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject

@HiltViewModel
class DashboardViewModel @Inject constructor(
  private val connectionRepository: ConnectionRepository,
  private val macroRepository: MacroRepository,
  private val mediaRepository: MediaRepository,
  private val displayRepository: DisplayRepository,
  private val batteryRepository: BatteryRepository,
  private val powerRepository: PowerRepository,
  private val audioRepository: AudioRepository,
  private val appsRepository: AppsRepository,
  private val notificationMirrorRepository: NotificationMirrorRepository,
  private val preferencesRepository: PreferencesRepository,
  private val windowsRepository: WindowsRepository,
  private val pingHostUseCase: PingHostUseCase,
  private val disconnectHostUseCase: DisconnectHostUseCase,
  private val sendMacroUseCase: SendMacroUseCase,
  private val refreshVolumeUseCase: RefreshVolumeUseCase,
  private val setVolumeUseCase: SetVolumeUseCase,
  private val toggleMuteUseCase: ToggleMuteUseCase,
  private val refreshMediaUseCase: RefreshMediaUseCase,
  private val toggleMediaPlayPauseUseCase: ToggleMediaPlayPauseUseCase,
  private val mediaNextUseCase: MediaNextUseCase,
  private val mediaPreviousUseCase: MediaPreviousUseCase,
  private val mediaSeekRelativeUseCase: MediaSeekRelativeUseCase,
  private val selectMediaPlayerUseCase: SelectMediaPlayerUseCase,
  private val getMediaArtworkUseCase: GetMediaArtworkUseCase,
  private val getDisplayStateUseCase: GetDisplayStateUseCase,
  private val getBatteryStateUseCase: GetBatteryStateUseCase,
  private val refreshBatteryStateUseCase: RefreshBatteryStateUseCase,
  private val getPowerStateUseCase: GetPowerStateUseCase,
  private val setPowerProfileUseCase: SetPowerProfileUseCase,
  private val setFanModeUseCase: SetFanModeUseCase,
  private val setNightLightUseCase: SetNightLightUseCase,
  private val getAudioStateUseCase: GetAudioStateUseCase,
  private val toggleMicMuteUseCase: ToggleMicMuteUseCase,
  private val getAppsUseCase: GetAppsUseCase,
  private val launchAppUseCase: LaunchAppUseCase,
  private val getAppIconUseCase: GetAppIconUseCase,
  private val unpinAppTileUseCase: UnpinAppTileUseCase,
  private val getWindowsUseCase: GetWindowsUseCase,
  private val focusWindowUseCase: FocusWindowUseCase,
) : ViewModel() {

  private val _uiState = MutableStateFlow(
    run {
      val initialExt = connectionRepository.extensionsState.value
      DashboardUiState(
        connectionState = connectionRepository.connectionState.value,
        isLocalNetworkAvailable = connectionRepository.isLocalNetworkAvailable.value,
        volumeState = macroRepository.volumeState.value,
        mediaState = mediaRepository.mediaState.value,
        displayState = if (initialExt.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)) {
          displayRepository.displayState.value
        } else {
          DisplayState()
        },
        batteryState = if (initialExt.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)) {
          batteryRepository.batteryState.value
        } else {
          BatteryState()
        },
        powerState = if (initialExt.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)) {
          powerRepository.powerState.value
        } else {
          PowerState()
        },
        audioState = audioRepository.audioState.value,
        appsCatalog = appsRepository.appsCatalog.value,
        windowsState = if (initialExt.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) {
          windowsRepository.windowsState.value
        } else {
          WindowsState()
        },
        extensionsState = initialExt,
        extensionVars = connectionRepository.extensionVars.value,
        notificationHistory = notificationMirrorRepository.history.value,
        hasUnreadNotifications = notificationMirrorRepository.hasUnread.value,
      )
    },
  )
  val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()
  val pendingOpenNotificationHistory: StateFlow<Boolean> =
    notificationMirrorRepository.pendingOpenHistorySheet

  fun consumeOpenNotificationHistoryRequest() {
    notificationMirrorRepository.consumeOpenHistorySheetRequest()
  }

  private val bannerController = InAppBannerController(viewModelScope) { banner ->
    _uiState.update { current ->
      current.copy(
        banner = banner,
        lastMessage = banner?.message.orEmpty(),
      )
    }
  }

  fun dismissBanner() {
    bannerController.dismiss()
  }

  private var volumeDispatchJob: Job? = null
  private var volumeSettleJob: Job? = null
  private var volumeRefreshJob: Job? = null
  private var muteToggleJob: Job? = null
  private var micMuteJob: Job? = null
  private var nightLightToggleJob: Job? = null
  private var fanToggleJob: Job? = null
  private var powerProfileJob: Job? = null
  private var macroTileJob: Job? = null
  private var displaySyncJob: Job? = null
  private var powerSyncJob: Job? = null
  private var batterySyncJob: Job? = null
  private var batteryRefreshJob: Job? = null
  private var windowsSyncJob: Job? = null
  private var pingJob: Job? = null
  private var paceGateJob: Job? = null
  private var wakeDispatchWait: CompletableDeferred<Unit>? = null

  private var mediaArtworkJob: Job? = null
  private var mediaRefreshJob: Job? = null
  private var mediaPlayPauseJob: Job? = null
  private var mediaNextJob: Job? = null
  private var mediaPreviousJob: Job? = null
  private var mediaSelectPlayerJob: Job? = null
  private var seekDebounceJob: Job? = null
  private var seekDispatchJob: Job? = null
  private var seekBadgeClearJob: Job? = null
  private var pendingSeekDeltaSec: Int = 0
  private var queuedSeekDeltaSec: Int = 0
  private var seekTrackFingerprint: String = ""
  private var lastLoadedArtworkId: String = ""
  private var fallbackAttemptedArtworkId: String = ""

  private var desiredVolume: Int? = null
  private var lastConfirmedVolume: Int? = macroRepository.volumeState.value
    .takeIf { it.synced }
    ?.displayVolume
  private var isSliderPressed: Boolean = false
  private var isVolumeInteractionLocked: Boolean = false
  private var interactionGeneration: Long = 0L
  private val activeAppIconJobs = HashMap<String, Job>()
  private val unpinningTileIds = HashSet<String>()
  private var reorderPersistJob: Job? = null
  private var expectedReorderedTileIds: List<String>? = null

  init {
    viewModelScope.launch {
      macroRepository.ensureDefaultTiles()
      macroRepository.observeMacroTiles().collect { tiles ->
        val effectiveTiles = reconcileObservedTilesWithPendingReorder(tiles)
        _uiState.update { current ->
          val updatedTiles = applyDynamicTileSubtitles(effectiveTiles, current.displayState, current.appsCatalog)
          val hasVisibleDeck = updatedTiles.any { tile ->
            tile.isPinnedApp || (tile.isPinnedExtension && current.extensionsState.isExtensionEnabled(tile.extensionId))
          }
          current.copy(
            macroTiles = updatedTiles.toImmutableList(),
            isEditDeckMode = if (hasVisibleDeck) current.isEditDeckMode else false,
          )
        }
        ensurePinnedTileIconsLoaded(effectiveTiles)
      }
    }

    viewModelScope.launch {
      connectionRepository.connectionState.collect { state ->
        if (state !is ConnectionState.Connected) {
          resetVolumeInteractionState()
          resetMediaInteractionState()
          nightLightToggleJob?.cancel()
          nightLightToggleJob = null
          fanToggleJob?.cancel()
          fanToggleJob = null
          powerProfileJob?.cancel()
          powerProfileJob = null
          macroTileJob?.cancel()
          macroTileJob = null
          displaySyncJob?.cancel()
          displaySyncJob = null
          powerSyncJob?.cancel()
          powerSyncJob = null
          batterySyncJob?.cancel()
          batterySyncJob = null
          batteryRefreshJob?.cancel()
          batteryRefreshJob = null
          windowsSyncJob?.cancel()
          windowsSyncJob = null
          pingJob?.cancel()
          pingJob = null
          activeAppIconJobs.values.forEach { it.cancel() }
          activeAppIconJobs.clear()
          bannerController.dismiss()
          appsRepository.clearSessionCache()
          macroRepository.clearExtensionIconCache()
        }
        _uiState.update { current ->
          current.copy(
            connectionState = state,
            lastPingMs = if (state is ConnectionState.Connected) current.lastPingMs else null,
            isDraggingVolume = if (state is ConnectionState.Connected) current.isDraggingVolume else false,
            selectedBatteryDeviceId = if (state is ConnectionState.Connected) current.selectedBatteryDeviceId else null,
            isRefreshingBattery = if (state is ConnectionState.Connected) current.isRefreshingBattery else false,
            isTogglingFan = if (state is ConnectionState.Connected) current.isTogglingFan else false,
            isCyclingPowerProfile = if (state is ConnectionState.Connected) current.isCyclingPowerProfile else false,
            isTogglingNightLight = if (state is ConnectionState.Connected) current.isTogglingNightLight else false,
            executingTileId = if (state is ConnectionState.Connected) current.executingTileId else null,
            pendingLockScreenConfirm = if (state is ConnectionState.Connected) current.pendingLockScreenConfirm else false,
            pendingConfirmExtensionTile = if (state is ConnectionState.Connected) current.pendingConfirmExtensionTile else null,
            appIconBytesById = if (state is ConnectionState.Connected) current.appIconBytesById else emptyMap(),
            appWindowsSheetTile = if (state is ConnectionState.Connected) current.appWindowsSheetTile else null,
            isEditDeckMode = if (state is ConnectionState.Connected) current.isEditDeckMode else false,
          )
        }
        if (state is ConnectionState.Connected) {
          refreshVolume()
          refreshMedia()
          syncDisplaySummary()
          syncBatterySummary()
          syncPowerSummary()
          syncAudioSummary()
          syncAppsSummary()
          syncWindowsSummary()
        }
      }
    }

    viewModelScope.launch {
      connectionRepository.isLocalNetworkAvailable.collect { available ->
        _uiState.update { it.copy(isLocalNetworkAvailable = available) }
      }
    }

    viewModelScope.launch {
      connectionRepository.extensionsState.collect { extState ->
        val prevState = _uiState.value
        val prevQuickFocusEnabled = prevState.quickFocusEnabled
        val prevDisplayEnabled = prevState.displayEnabled
        val prevPowerEnabled = prevState.powerEnabled
        val prevBatteryEnabled = prevState.batteryEnabled

        val nextQuickFocusEnabled = extState.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)
        val nextDisplayEnabled = extState.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)
        val nextPowerEnabled = extState.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)
        val nextBatteryEnabled = extState.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)

        if (extState.synced && !nextQuickFocusEnabled) {
          windowsSyncJob?.cancel()
          windowsSyncJob = null
        }
        if (extState.synced && !nextDisplayEnabled) {
          displaySyncJob?.cancel()
          displaySyncJob = null
          nightLightToggleJob?.cancel()
          nightLightToggleJob = null
        }
        if (extState.synced && !nextPowerEnabled) {
          powerSyncJob?.cancel()
          powerSyncJob = null
          fanToggleJob?.cancel()
          fanToggleJob = null
          powerProfileJob?.cancel()
          powerProfileJob = null
        }
        if (extState.synced && !nextBatteryEnabled) {
          batterySyncJob?.cancel()
          batterySyncJob = null
          batteryRefreshJob?.cancel()
          batteryRefreshJob = null
        }

        _uiState.update { current ->
          val nextDisplayState = if (extState.synced && !nextDisplayEnabled) DisplayState() else current.displayState
          val nextBatteryState = if (extState.synced && !nextBatteryEnabled) BatteryState() else current.batteryState
          val nextPowerState = if (extState.synced && !nextPowerEnabled) PowerState() else current.powerState
          val nextWindowsState = if (extState.synced && !nextQuickFocusEnabled) WindowsState() else current.windowsState
          current.copy(
            extensionsState = extState,
            displayState = nextDisplayState,
            batteryState = nextBatteryState,
            powerState = nextPowerState,
            windowsState = nextWindowsState,
            macroTiles = if (extState.synced && !nextDisplayEnabled) {
              applyDynamicTileSubtitles(
                current.macroTiles,
                nextDisplayState,
                current.appsCatalog,
              ).toImmutableList()
            } else {
              current.macroTiles
            },
            appWindowsSheetTile = if (nextQuickFocusEnabled) current.appWindowsSheetTile else null,
            isTogglingNightLight = if (nextDisplayEnabled) current.isTogglingNightLight else false,
            isTogglingFan = if (nextPowerEnabled) current.isTogglingFan else false,
            isCyclingPowerProfile = if (nextPowerEnabled) current.isCyclingPowerProfile else false,
            selectedBatteryDeviceId = if (nextBatteryEnabled) current.selectedBatteryDeviceId else null,
            isRefreshingBattery = if (nextBatteryEnabled) current.isRefreshingBattery else false,
            pendingConfirmExtensionTile = current.pendingConfirmExtensionTile?.takeIf { tile ->
              extState.isExtensionEnabled(tile.extensionId)
            },
            isEditDeckMode = if (
              current.macroTiles.any { tile ->
                tile.isPinnedApp || (tile.isPinnedExtension && extState.isExtensionEnabled(tile.extensionId))
              }
            ) {
              current.isEditDeckMode
            } else {
              false
            },
          )
        }

        ensurePinnedTileIconsLoaded(_uiState.value.macroTiles)

        if (_uiState.value.connectionState is ConnectionState.Connected) {
          if (!prevQuickFocusEnabled && nextQuickFocusEnabled) {
            syncWindowsSummary()
          }
          if (!prevDisplayEnabled && nextDisplayEnabled) {
            syncDisplaySummary()
          }
          if (!prevPowerEnabled && nextPowerEnabled) {
            syncPowerSummary()
          }
          if (!prevBatteryEnabled && nextBatteryEnabled) {
            syncBatterySummary()
          }
        }
      }
    }

    viewModelScope.launch {
      connectionRepository.extensionVars.collect { varsMap ->
        _uiState.update { it.copy(extensionVars = varsMap) }
      }
    }

    viewModelScope.launch {
      macroRepository.volumeState.collect { remoteVolume ->
        // Prevent external Ubuntu audio events or delayed echoes from fighting active slider drags
        // or the post-release settle window.
        if (isVolumeInteractionLocked) return@collect
        lastConfirmedVolume = remoteVolume.displayVolume
        _uiState.update { current ->
          current.copy(volumeState = remoteVolume)
        }
      }
    }

    viewModelScope.launch {
      mediaRepository.mediaState.collect { remoteMedia ->
        val nextFingerprint = mediaTrackFingerprint(remoteMedia)
        if (
          !remoteMedia.hasActivePlayer ||
          !remoteMedia.canSeek ||
          (seekTrackFingerprint.isNotEmpty() && nextFingerprint != seekTrackFingerprint)
        ) {
          cancelPendingMediaSeek()
        }
        _uiState.update { current ->
          current.copy(mediaState = remoteMedia)
        }
        syncMediaArtwork(remoteMedia)
      }
    }

    viewModelScope.launch {
      displayRepository.displayState.collect { remoteDisplay ->
        if (!isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)) return@collect
        _uiState.update { current ->
          current.copy(
            displayState = remoteDisplay,
            macroTiles = applyDynamicTileSubtitles(
              current.macroTiles,
              remoteDisplay,
              current.appsCatalog,
            ).toImmutableList(),
          )
        }
      }
    }

    viewModelScope.launch {
      appsRepository.appsCatalog.collect { remoteApps ->
        _uiState.update { current ->
          current.copy(
            appsCatalog = remoteApps,
            macroTiles = applyDynamicTileSubtitles(
              current.macroTiles,
              current.displayState,
              remoteApps,
            ).toImmutableList(),
          )
        }
      }
    }

    viewModelScope.launch {
      batteryRepository.batteryState.collect { remoteBattery ->
        if (!isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)) return@collect
        _uiState.update { current ->
          val nextSelected = current.selectedBatteryDeviceId?.takeIf { selectedId ->
            remoteBattery.devices.any { it.id == selectedId }
          }
          current.copy(
            batteryState = remoteBattery,
            selectedBatteryDeviceId = nextSelected,
          )
        }
      }
    }

    viewModelScope.launch {
      audioRepository.audioState.collect { remoteAudio ->
        _uiState.update { it.copy(audioState = remoteAudio) }
      }
    }

    viewModelScope.launch {
      powerRepository.powerState.collect { remotePower ->
        if (!isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)) return@collect
        _uiState.update { it.copy(powerState = remotePower) }
      }
    }

    viewModelScope.launch {
      windowsRepository.windowsState.collect { remoteWindows ->
        if (!isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) return@collect
        _uiState.update { current ->
          val sheetTile = current.appWindowsSheetTile?.takeIf { tile ->
            remoteWindows.available &&
              remoteWindows.windows.any { it.desktopId.equals(tile.desktopId, ignoreCase = true) }
          }
          current.copy(
            windowsState = remoteWindows,
            appWindowsSheetTile = sheetTile,
          )
        }
        if (isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) {
          remoteWindows.focusedWindow?.iconId?.trim()?.takeIf { it.isNotEmpty() }?.let { iconId ->
            ensureSingleAppIconLoaded(iconId)
          }
        }
      }
    }

    viewModelScope.launch {
      preferencesRepository.preferences.collect { prefs ->
        _uiState.update { current ->
          current.copy(
            keepScreenAwake = prefs.keepScreenAwake,
            keepScreenAwakeMinBatteryPercent = prefs.keepScreenAwakeMinBatteryPercent,
            notificationsEnabled = prefs.notificationsEnabled,
            mutedNotificationApps = prefs.mutedNotificationApps,
          )
        }
      }
    }

    viewModelScope.launch {
      notificationMirrorRepository.history.collect { items ->
        _uiState.update { it.copy(notificationHistory = items) }
      }
    }

    viewModelScope.launch {
      notificationMirrorRepository.hasUnread.collect { unread ->
        _uiState.update { it.copy(hasUnreadNotifications = unread) }
      }
    }
  }

  private fun isExtensionEnabled(id: String): Boolean {
    val repoExt = connectionRepository.extensionsState.value
    if (repoExt.synced && !repoExt.isExtensionEnabled(id)) return false
    val uiExt = _uiState.value.extensionsState
    if (uiExt.synced && !uiExt.isExtensionEnabled(id)) return false
    return true
  }

  private fun syncDisplaySummary() {
    val extState = connectionRepository.extensionsState.value
    if (extState.synced && !extState.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)) {
      return
    }
    if (_uiState.value.extensionsState.synced && !_uiState.value.displayEnabled) {
      return
    }
    if (displaySyncJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        getDisplayStateUseCase()
      } finally {
        if (displaySyncJob === coroutineContext[Job]) {
          displaySyncJob = null
        }
      }
    }
    displaySyncJob = job
    job.start()
  }

  private fun syncBatterySummary() {
    val extState = connectionRepository.extensionsState.value
    if (extState.synced && !extState.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)) {
      return
    }
    if (_uiState.value.extensionsState.synced && !_uiState.value.batteryEnabled) {
      return
    }
    if (batterySyncJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val result = getBatteryStateUseCase()
        val batteryStillEnabled = _uiState.value.batteryEnabled &&
          connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)
        if (!result.success &&
          batteryStillEnabled &&
          !batteryRepository.batteryState.value.synced &&
          _uiState.value.connectionState is ConnectionState.Connected
        ) {
          _uiState.update { current ->
            if (!current.batteryEnabled) {
              current
            } else {
              current.copy(
                batteryState = current.batteryState.copy(available = false, synced = true),
              )
            }
          }
        }
      } finally {
        if (batterySyncJob === coroutineContext[Job]) {
          batterySyncJob = null
        }
      }
    }
    batterySyncJob = job
    job.start()
  }

  fun selectBatteryDevice(deviceId: String) {
    _uiState.update { current ->
      val next = when {
        current.selectedBatteryDeviceId == deviceId -> null
        current.batteryState.devices.any { it.id == deviceId } -> deviceId
        else -> null
      }
      current.copy(selectedBatteryDeviceId = next)
    }
  }

  fun clearSelectedBatteryDevice() {
    if (_uiState.value.selectedBatteryDeviceId != null) {
      _uiState.update { it.copy(selectedBatteryDeviceId = null) }
    }
  }

  fun refreshBattery() {
    if (!_uiState.value.batteryEnabled) return
    if (_uiState.value.isRefreshingBattery || batteryRefreshJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isRefreshingBattery = true) }
      try {
        val result = refreshBatteryStateUseCase()
        if (_uiState.value.connectionState !is ConnectionState.Connected || !_uiState.value.batteryEnabled) return@launch
        if (!result.success) {
          val isUnsupported = result.error.contains("not allowlisted", ignoreCase = true)
          _uiState.update { current ->
            current.copy(
              batteryState = if (isUnsupported || !batteryRepository.batteryState.value.synced) {
                current.batteryState.copy(available = false, synced = true)
              } else {
                current.batteryState
              },
            )
          }
          bannerController.show(
            message = result.error.ifBlank { "Unable to refresh battery status" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (batteryRefreshJob === coroutineContext[Job]) {
          batteryRefreshJob = null
          _uiState.update { it.copy(isRefreshingBattery = false) }
        }
      }
    }
    batteryRefreshJob = job
    job.start()
  }

  private fun syncAppsSummary() {
    viewModelScope.launch {
      getAppsUseCase()
      ensurePinnedTileIconsLoaded(_uiState.value.macroTiles)
    }
  }

  private fun syncAudioSummary() {
    viewModelScope.launch {
      getAudioStateUseCase()
    }
  }

  private fun syncPowerSummary() {
    val extState = connectionRepository.extensionsState.value
    if (extState.synced && !extState.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER)) {
      return
    }
    if (_uiState.value.extensionsState.synced && !_uiState.value.powerEnabled) {
      return
    }
    if (powerSyncJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        getPowerStateUseCase()
      } finally {
        if (powerSyncJob === coroutineContext[Job]) {
          powerSyncJob = null
        }
      }
    }
    powerSyncJob = job
    job.start()
  }

  private fun syncWindowsSummary() {
    val extState = connectionRepository.extensionsState.value
    if (extState.synced && !extState.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) {
      return
    }
    if (_uiState.value.extensionsState.synced && !_uiState.value.quickFocusEnabled) {
      return
    }
    if (windowsSyncJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val res = getWindowsUseCase()
        val quickFocusStillEnabled = _uiState.value.quickFocusEnabled &&
          connectionRepository.extensionsState.value.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)
        if (_uiState.value.connectionState !is ConnectionState.Connected || !quickFocusStillEnabled) return@launch
        if (!res.success) {
          val isUnsupported = res.error.contains("not allowlisted", ignoreCase = true)
          if (isUnsupported || !windowsRepository.windowsState.value.synced) {
            _uiState.update { current ->
              if (!current.quickFocusEnabled) {
                current
              } else {
                current.copy(
                  windowsState = current.windowsState.copy(
                    available = false,
                    setupRequired = false,
                    setupHint = if (isUnsupported) {
                      "Update the Ubuntu AEXDeck host to enable Quick Focus."
                    } else {
                      current.windowsState.setupHint
                    },
                    synced = true,
                  ),
                )
              }
            }
          }
        }
      } finally {
        if (windowsSyncJob === coroutineContext[Job]) {
          windowsSyncJob = null
        }
      }
    }
    windowsSyncJob = job
    job.start()
  }

  fun toggleFanMode() {
    val current = _uiState.value
    if (!current.powerEnabled) return
    if (current.isTogglingFan || fanToggleJob?.isActive == true) return
    val fan = current.powerState.fan
    if (!fan.supported) return
    if (fan.setupRequired) {
      bannerController.show(
        message = "Run sudo ./scripts/setup-fan-control.sh on Ubuntu to enable fan control",
        severity = BannerSeverity.INFO,
      )
      return
    }
    val nextMode = if (fan.isMaxBoost) FanMode.AUTO else FanMode.MAX
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isTogglingFan = true) }
      try {
        val res = setFanModeUseCase(nextMode)
        if (_uiState.value.connectionState !is ConnectionState.Connected || !_uiState.value.powerEnabled) return@launch
        if (res.success) {
          bannerController.show(
            message = "Fan mode: ${nextMode.label}",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Unable to toggle fan mode" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (fanToggleJob === coroutineContext[Job]) {
          fanToggleJob = null
          _uiState.update { it.copy(isTogglingFan = false) }
        }
      }
    }
    fanToggleJob = job
    job.start()
  }

  fun setKeepScreenAwake(enabled: Boolean) {
    _uiState.update { it.copy(keepScreenAwake = enabled) }
    viewModelScope.launch {
      preferencesRepository.setKeepScreenAwake(enabled)
    }
  }

  fun setKeepScreenAwakeMinBatteryPercent(percent: Int) {
    _uiState.update { it.copy(keepScreenAwakeMinBatteryPercent = percent) }
    viewModelScope.launch {
      preferencesRepository.setKeepScreenAwakeMinBatteryPercent(percent)
    }
  }

  fun setNotificationsEnabled(enabled: Boolean) {
    _uiState.update { it.copy(notificationsEnabled = enabled) }
    viewModelScope.launch {
      preferencesRepository.setNotificationsEnabled(enabled)
    }
  }

  fun muteNotificationApp(appName: String) {
    val clean = appName.trim()
    if (clean.isEmpty()) return
    notificationMirrorRepository.removeAppFromHistory(clean)
    viewModelScope.launch {
      preferencesRepository.setNotificationAppMuted(clean, true)
      bannerController.show(
        message = "Muted $clean notifications",
        severity = BannerSeverity.INFO,
      )
    }
  }

  fun unmuteNotificationApp(appName: String) {
    val clean = appName.trim()
    if (clean.isEmpty()) return
    viewModelScope.launch {
      preferencesRepository.setNotificationAppMuted(clean, false)
      bannerController.show(
        message = "Unmuted $clean notifications",
        severity = BannerSeverity.INFO,
      )
    }
  }

  fun markNotificationsRead() {
    notificationMirrorRepository.markAllRead()
  }

  fun clearNotificationHistory() {
    notificationMirrorRepository.clearHistory()
  }

  fun toggleNightLight() {
    val current = _uiState.value
    if (!current.displayEnabled) return
    if (current.isTogglingNightLight || nightLightToggleJob?.isActive == true) return
    val nightLight = current.displayState.nightLight
    if (!nightLight.supported) return
    val nextEnabled = !(nightLight.enabled || nightLight.active)
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isTogglingNightLight = true) }
      try {
        val res = setNightLightUseCase(enabled = nextEnabled)
        if (_uiState.value.connectionState !is ConnectionState.Connected || !_uiState.value.displayEnabled) return@launch
        if (res.success) {
          bannerController.show(
            message = if (nextEnabled) "Night Light enabled" else "Night Light disabled",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Unable to toggle Night Light" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (nightLightToggleJob === coroutineContext[Job]) {
          nightLightToggleJob = null
          _uiState.update { it.copy(isTogglingNightLight = false) }
        }
      }
    }
    nightLightToggleJob = job
    job.start()
  }

  fun cyclePowerProfile() {
    val current = _uiState.value
    if (!current.powerEnabled) return
    if (current.isCyclingPowerProfile || powerProfileJob?.isActive == true) return
    val nextProfile = nextPowerProfile(current.powerState) ?: return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(isCyclingPowerProfile = true) }
      try {
        val res = setPowerProfileUseCase(nextProfile)
        if (_uiState.value.connectionState !is ConnectionState.Connected || !_uiState.value.powerEnabled) return@launch
        if (res.success) {
          bannerController.show(
            message = "Power profile: ${nextProfile.label}",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Unable to switch power profile" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (powerProfileJob === coroutineContext[Job]) {
          powerProfileJob = null
          _uiState.update { it.copy(isCyclingPowerProfile = false) }
        }
      }
    }
    powerProfileJob = job
    job.start()
  }

  fun toggleMicMute() {
    if (micMuteJob?.isActive == true) return
    micMuteJob = viewModelScope.launch {
      try {
        val res = toggleMicMuteUseCase()
        if (_uiState.value.connectionState !is ConnectionState.Connected) return@launch
        if (res.success) {
          val muted = audioRepository.audioState.value.micMuted
          bannerController.show(
            message = if (muted) "Microphone muted" else "Microphone unmuted",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Unable to toggle microphone mute" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (micMuteJob === coroutineContext[Job]) {
          micMuteJob = null
        }
      }
    }
  }

  private fun ensurePinnedTileIconsLoaded(tiles: List<MacroTile>) {
    val extState = _uiState.value.extensionsState
    val activeIconIds = tiles
      .filter { tile ->
        tile.isPinnedApp || (tile.isPinnedExtension && extState.isExtensionEnabled(tile.extensionId))
      }
      .mapNotNullTo(HashSet()) { it.iconId.trim().takeIf { id -> id.isNotEmpty() } }
    extState.extensions
      .filter { it.isRunning && it.iconId.isNotBlank() }
      .forEach { activeIconIds.add(it.iconId.trim()) }
    if (isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) {
      _uiState.value.windowsState.focusedWindow?.iconId?.trim()?.takeIf { it.isNotEmpty() }?.let {
        activeIconIds.add(it)
      }
    }
    _uiState.update { current ->
      val pruned = current.appIconBytesById.filterKeys { it in activeIconIds }
      if (pruned.size != current.appIconBytesById.size) {
        current.copy(appIconBytesById = pruned)
      } else {
        current
      }
    }
    for (iconId in activeIconIds) {
      ensureSingleAppIconLoaded(iconId)
    }
  }

  fun ensureExtensionIconLoaded(iconId: String) {
    val cleanId = iconId.trim()
    if (cleanId.startsWith("ext-")) {
      ensureSingleAppIconLoaded(cleanId)
    }
  }

  private fun ensureSingleAppIconLoaded(iconId: String) {
    if (_uiState.value.connectionState !is ConnectionState.Connected) return
    if (iconId.isEmpty()) return
    if (_uiState.value.appIconBytesById.containsKey(iconId)) return

    val isExtensionIcon = iconId.startsWith("ext-")
    val cached = if (isExtensionIcon) {
      macroRepository.getCachedExtensionIconSync(iconId)
    } else {
      appsRepository.getCachedAppIconSync(iconId)
    }
    if (cached != null) {
      _uiState.update { current ->
        current.copy(appIconBytesById = capIconMap(current.appIconBytesById + (iconId to cached)))
      }
      return
    }

    if (activeAppIconJobs[iconId]?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val bytes = if (isExtensionIcon) {
          macroRepository.getExtensionIcon(iconId)
        } else {
          getAppIconUseCase(iconId)
        }
        if (bytes != null && bytes.isNotEmpty() && _uiState.value.connectionState is ConnectionState.Connected) {
          _uiState.update { current ->
            current.copy(appIconBytesById = capIconMap(current.appIconBytesById + (iconId to bytes)))
          }
        }
      } finally {
        if (activeAppIconJobs[iconId] === coroutineContext[Job]) {
          activeAppIconJobs.remove(iconId)
        }
      }
    }
    activeAppIconJobs[iconId] = job
    job.start()
  }

  private fun capIconMap(map: Map<String, ByteArray>): Map<String, ByteArray> {
    if (map.size <= MAX_UI_ICON_ENTRIES) return map
    return map.entries.toList().takeLast(MAX_UI_ICON_ENTRIES).associate { it.key to it.value }
  }

  fun toggleEditDeckMode() {
    _uiState.update { current ->
      if (!current.hasPinnedDeckTiles) {
        current.copy(isEditDeckMode = false)
      } else {
        current.copy(isEditDeckMode = !current.isEditDeckMode)
      }
    }
  }

  fun exitEditDeckMode() {
    if (_uiState.value.isEditDeckMode) {
      _uiState.update { it.copy(isEditDeckMode = false) }
    }
  }

  fun unpinTile(tile: MacroTile) {
    if (!tile.isDeckTile) return
    if (!unpinningTileIds.add(tile.id)) return
    reorderPersistJob?.cancel()
    reorderPersistJob = null
    expectedReorderedTileIds = null
    viewModelScope.launch {
      try {
        if (tile.isPinnedApp) {
          val desktopId = tile.desktopId.trim()
          if (desktopId.isEmpty()) return@launch
          unpinAppTileUseCase(desktopId)
        } else {
          macroRepository.unpinTileById(tile.id)
        }
        bannerController.show(
          message = "Unpinned ${tile.title}",
          severity = BannerSeverity.INFO,
        )
      } finally {
        unpinningTileIds.remove(tile.id)
      }
    }
  }

  fun pinExtensionTile(
    extension: HostExtensionInfo,
    action: HostExtensionTileAction,
    customTitle: String = action.label,
    paramsJson: String = "",
  ) {
    viewModelScope.launch {
      val resolvedTitle = customTitle.trim().ifBlank { action.label.ifBlank { action.action } }
      macroRepository.pinExtensionTile(
        extensionId = extension.id,
        action = action,
        title = resolvedTitle,
        paramsJson = paramsJson.trim(),
        iconId = extension.iconId,
      )
      bannerController.show(
        message = "Pinned $resolvedTitle",
        severity = BannerSeverity.SUCCESS,
      )
    }
  }

  fun updateExtensionTile(
    tile: MacroTile,
    title: String,
    paramsJson: String,
  ) {
    if (!tile.isPinnedExtension) return
    viewModelScope.launch {
      val resolvedTitle = title.trim().ifBlank { tile.title }
      macroRepository.updateExtensionTile(
        tileId = tile.id,
        title = resolvedTitle,
        paramsJson = paramsJson.trim(),
      )
      bannerController.show(
        message = "Updated $resolvedTitle",
        severity = BannerSeverity.SUCCESS,
      )
    }
  }

  private fun applyDynamicTileSubtitles(
    tiles: List<MacroTile>,
    displayState: DisplayState,
    appsCatalog: AppsCatalogState,
  ): List<MacroTile> {
    val liveDisplaySubtitle = displayState.dashboardSubtitle()
    val liveAppsSubtitle = appsCatalog.dashboardSubtitle()
    return tiles.map { tile ->
      when {
        tile.id == AexDeckDatabase.DISPLAY_TILE_ID || tile.action == AexDeckDatabase.ACTION_OPEN_DISPLAY ->
          tile.copy(subtitle = liveDisplaySubtitle)
        tile.id == AexDeckDatabase.APPS_TILE_ID || tile.action == AexDeckDatabase.ACTION_OPEN_APPS ->
          tile.copy(subtitle = liveAppsSubtitle)
        else -> tile
      }
    }
  }

  fun ping() {
    if (_uiState.value.connectionState !is ConnectionState.Connected) return
    if (pingJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val result = pingHostUseCase()
        if (_uiState.value.connectionState !is ConnectionState.Connected) return@launch
        result.fold(
          onSuccess = { rttMs ->
            _uiState.update { it.copy(lastPingMs = rttMs) }
            bannerController.show(
              message = "Pong received (${rttMs} ms)",
              severity = BannerSeverity.SUCCESS,
            )
          },
          onFailure = { err ->
            bannerController.show(
              message = "Ping failed: ${err.message}",
              severity = BannerSeverity.ERROR,
            )
          },
        )
      } finally {
        if (pingJob === coroutineContext[Job]) {
          pingJob = null
        }
      }
    }
    pingJob = job
    job.start()
  }

  fun disconnect() {
    viewModelScope.launch {
      resetVolumeInteractionState()
      resetMediaInteractionState()
      nightLightToggleJob?.cancel()
      nightLightToggleJob = null
      fanToggleJob?.cancel()
      fanToggleJob = null
      powerProfileJob?.cancel()
      powerProfileJob = null
      macroTileJob?.cancel()
      macroTileJob = null
      displaySyncJob?.cancel()
      displaySyncJob = null
      powerSyncJob?.cancel()
      powerSyncJob = null
      batterySyncJob?.cancel()
      batterySyncJob = null
      batteryRefreshJob?.cancel()
      batteryRefreshJob = null
      windowsSyncJob?.cancel()
      windowsSyncJob = null
      pingJob?.cancel()
      pingJob = null
      activeAppIconJobs.values.forEach { it.cancel() }
      activeAppIconJobs.clear()
      _uiState.update {
        it.copy(
          isDraggingVolume = false,
          isTogglingNightLight = false,
          isTogglingFan = false,
          isCyclingPowerProfile = false,
          isRefreshingBattery = false,
          executingTileId = null,
          pendingLockScreenConfirm = false,
          pendingConfirmExtensionTile = null,
          appIconBytesById = emptyMap(),
          appWindowsSheetTile = null,
        )
      }
      disconnectHostUseCase()
    }
  }

  fun onPinnedAppClick(tile: MacroTile) {
    onDeckTileClick(tile)
  }

  fun onDeckTileClick(tile: MacroTile) {
    if (_uiState.value.isEditDeckMode) {
      unpinTile(tile)
      return
    }
    if (tile.isPinnedExtension) {
      if (tile.requireConfirm) {
        if (_uiState.value.executingTileId != null || macroTileJob?.isActive == true) return
        _uiState.update { it.copy(pendingConfirmExtensionTile = tile) }
      } else {
        executeTile(tile)
      }
      return
    }
    if (!tile.isPinnedApp) {
      executeTile(tile)
      return
    }
    val matches = _uiState.value.matchingWindowsForTile(tile)
    when {
      matches.isEmpty() -> executeTile(tile)
      matches.size == 1 && !matches.first().focused -> focusPinnedAppWindow(tile, matches.first())
      else -> _uiState.update { it.copy(appWindowsSheetTile = tile) }
    }
  }

  fun dismissExtensionTileConfirmDialog() {
    val pending = _uiState.value.pendingConfirmExtensionTile ?: return
    if (_uiState.value.executingTileId == pending.id) return
    _uiState.update { it.copy(pendingConfirmExtensionTile = null) }
  }

  fun confirmExtensionTileExecution() {
    val tile = _uiState.value.pendingConfirmExtensionTile ?: return
    if (_uiState.value.executingTileId != null || macroTileJob?.isActive == true) return
    executeTile(tile)
    if (macroTileJob?.isActive != true) {
      _uiState.update { it.copy(pendingConfirmExtensionTile = null) }
    }
  }

  fun dismissAppWindowsSheet() {
    if (_uiState.value.appWindowsSheetTile != null) {
      _uiState.update { it.copy(appWindowsSheetTile = null) }
    }
  }

  fun focusWindowFromSheet(window: DesktopWindow) {
    val tile = _uiState.value.appWindowsSheetTile
    _uiState.update { it.copy(appWindowsSheetTile = null) }
    if (tile != null) {
      focusPinnedAppWindow(tile, window)
    } else {
      focusPinnedAppWindow(
        tile = MacroTile(
          id = "quick-focus-${window.id}",
          title = window.appName.ifBlank { window.title },
          subtitle = "",
          action = "window_focus",
          iconKey = "apps",
          position = 0,
          enabled = true,
        ),
        window = window,
      )
    }
  }

  fun launchNewWindowFromSheet(tile: MacroTile) {
    _uiState.update { it.copy(appWindowsSheetTile = null) }
    executeTile(tile)
  }

  private fun focusPinnedAppWindow(tile: MacroTile, window: DesktopWindow) {
    if (!isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) return
    if (_uiState.value.executingTileId != null || macroTileJob?.isActive == true) return
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(executingTileId = tile.id) }
      try {
        val res = focusWindowUseCase(window.id)
        if (_uiState.value.connectionState !is ConnectionState.Connected) return@launch
        if (res.success) {
          val label = window.appName.ifBlank { tile.title }
          bannerController.show(
            message = "Focused $label",
            severity = BannerSeverity.SUCCESS,
          )
        } else {
          bannerController.show(
            message = res.error.ifBlank { "Failed to focus ${tile.title}" },
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (macroTileJob === coroutineContext[Job]) {
          macroTileJob = null
          val isLockTile = tile.action == LOCK_SCREEN_ACTION || tile.id == LOCK_SCREEN_TILE_ID
          _uiState.update { current ->
            val next = if (current.executingTileId == tile.id) current.copy(executingTileId = null) else current
            if (isLockTile) next.copy(pendingLockScreenConfirm = false) else next
          }
        }
      }
    }
    macroTileJob = job
    job.start()
  }

  fun requestLockScreen() {
    if (_uiState.value.executingTileId != null || macroTileJob?.isActive == true) return
    _uiState.update { it.copy(pendingLockScreenConfirm = true) }
  }

  fun dismissLockScreenDialog() {
    if (_uiState.value.isLockScreenExecuting) return
    _uiState.update { it.copy(pendingLockScreenConfirm = false) }
  }

  fun confirmLockScreen() {
    if (!_uiState.value.pendingLockScreenConfirm) return
    if (_uiState.value.executingTileId != null || macroTileJob?.isActive == true) return
    lockScreen()
    if (macroTileJob?.isActive != true) {
      _uiState.update { it.copy(pendingLockScreenConfirm = false) }
    }
  }

  fun lockScreen() {
    val existing = _uiState.value.macroTiles.firstOrNull {
      it.action == LOCK_SCREEN_ACTION || it.id == LOCK_SCREEN_TILE_ID
    }
    val tile = existing ?: MacroTile(
      id = LOCK_SCREEN_TILE_ID,
      title = "Lock Screen",
      subtitle = "Instant Ubuntu lock",
      action = LOCK_SCREEN_ACTION,
      iconKey = "lock",
      position = 0,
      enabled = true,
    )
    executeTile(tile)
  }

  fun executeTile(tile: MacroTile) {
    if (!tile.enabled || tile.action.isBlank()) {
      bannerController.show(
        message = "${tile.title} is coming soon",
        severity = BannerSeverity.INFO,
      )
      return
    }
    if (_uiState.value.executingTileId != null || macroTileJob?.isActive == true) return

    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      _uiState.update { it.copy(executingTileId = tile.id) }
      try {
        if (tile.isPinnedApp) {
          val res = launchAppUseCase(tile.desktopId)
          if (_uiState.value.connectionState !is ConnectionState.Connected) return@launch
          val parsed = if (res.success && res.output.isNotBlank()) {
            AexDeckProtocol.parseAppLaunchResultJson(res.output)
          } else {
            null
          }
          val launched = res.success && parsed?.launched != false
          val message = when {
            launched -> "Launched ${parsed?.name?.ifBlank { tile.title } ?: tile.title}"
            res.error.contains("not found", ignoreCase = true) ->
              "${tile.title} not found on Ubuntu — open Apps to re-pin or unpin"
            else -> "Launch failed: ${res.error.ifBlank { tile.title }}"
          }
          bannerController.show(
            message = message,
            severity = if (launched) BannerSeverity.SUCCESS else BannerSeverity.ERROR,
          )
          return@launch
        }

        val paramsElement = if (tile.isPinnedExtension && tile.paramsJson.isNotBlank()) {
          runCatching { AexDeckProtocol.json.parseToJsonElement(tile.paramsJson) as? JsonObject }.getOrNull()
        } else {
          null
        }
        val res = sendMacroUseCase(macroId = tile.id, action = tile.action, params = paramsElement)
        if (_uiState.value.connectionState !is ConnectionState.Connected) return@launch
        bannerController.show(
          message = if (res.success) {
            "${tile.title} executed"
          } else {
            "${tile.title} failed: ${res.error}"
          },
          severity = if (res.success) BannerSeverity.SUCCESS else BannerSeverity.ERROR,
        )
      } finally {
        if (macroTileJob === coroutineContext[Job]) {
          macroTileJob = null
          val isLockTile = tile.action == LOCK_SCREEN_ACTION || tile.id == LOCK_SCREEN_TILE_ID
          _uiState.update { current ->
            val clearedExec = if (current.executingTileId == tile.id) current.copy(executingTileId = null) else current
            val clearedLock = if (isLockTile) clearedExec.copy(pendingLockScreenConfirm = false) else clearedExec
            if (clearedLock.pendingConfirmExtensionTile?.id == tile.id) {
              clearedLock.copy(pendingConfirmExtensionTile = null)
            } else {
              clearedLock
            }
          }
        }
      }
    }
    macroTileJob = job
    job.start()
  }

  fun reorderTiles(fromIndex: Int, toIndex: Int) {
    val current = _uiState.value.macroTiles.toMutableList()
    if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
    val moved = current.removeAt(fromIndex)
    current.add(toIndex, moved)
    commitReorderedTiles(current)
  }

  fun reorderPinnedApps(fromPinnedIndex: Int, toPinnedIndex: Int) {
    reorderDeckTiles(fromPinnedIndex, toPinnedIndex)
  }

  fun reorderDeckTiles(fromDeckIndex: Int, toDeckIndex: Int) {
    val current = _uiState.value.macroTiles
    val extState = _uiState.value.extensionsState
    val deckIndices = current.indices.filter { idx ->
      val tile = current[idx]
      tile.isPinnedApp || (tile.isPinnedExtension && extState.isExtensionEnabled(tile.extensionId))
    }
    if (
      fromDeckIndex !in deckIndices.indices ||
      toDeckIndex !in deckIndices.indices ||
      fromDeckIndex == toDeckIndex
    ) {
      return
    }
    val deckList = deckIndices.map { current[it] }.toMutableList()
    val moved = deckList.removeAt(fromDeckIndex)
    deckList.add(toDeckIndex, moved)

    val merged = current.toMutableList()
    deckIndices.forEachIndexed { idx, fullIdx ->
      merged[fullIdx] = deckList[idx]
    }
    commitReorderedTiles(merged)
  }

  private fun commitReorderedTiles(ordered: List<MacroTile>) {
    val reindexed = ordered.mapIndexed { idx, tile -> tile.copy(position = idx) }
    val orderedIds = reindexed.map { it.id }
    expectedReorderedTileIds = orderedIds
    _uiState.update { it.copy(macroTiles = reindexed.toImmutableList()) }

    reorderPersistJob?.cancel()
    reorderPersistJob = viewModelScope.launch {
      delay(TILE_REORDER_DEBOUNCE_MS)
      try {
        macroRepository.reorderMacroTiles(orderedIds)
      } finally {
        if (expectedReorderedTileIds == orderedIds) {
          expectedReorderedTileIds = null
        }
        if (reorderPersistJob === coroutineContext[Job]) {
          reorderPersistJob = null
        }
      }
    }
  }

  private fun reconcileObservedTilesWithPendingReorder(tiles: List<MacroTile>): List<MacroTile> {
    val expected = expectedReorderedTileIds ?: return tiles
    val observedIds = tiles.map { it.id }
    if (observedIds == expected) {
      expectedReorderedTileIds = null
      return tiles
    }
    if (observedIds.size == expected.size && observedIds.toSet() == expected.toSet()) {
      val byId = tiles.associateBy { it.id }
      return expected.mapIndexedNotNull { idx, id ->
        byId[id]?.copy(position = idx)
      }
    }
    reorderPersistJob?.cancel()
    reorderPersistJob = null
    expectedReorderedTileIds = null
    return tiles
  }

  fun refreshVolume() {
    if (volumeRefreshJob?.isActive == true) return
    volumeRefreshJob = viewModelScope.launch {
      try {
        val res = refreshVolumeUseCase()
        if (!res.success && _uiState.value.connectionState is ConnectionState.Connected) {
          _uiState.update {
            it.copy(volumeState = it.volumeState.copy(available = false, synced = true))
          }
        }
      } finally {
        if (volumeRefreshJob === coroutineContext[Job]) {
          volumeRefreshJob = null
        }
      }
    }
  }

  fun refreshMedia() {
    if (mediaRefreshJob?.isActive == true) return
    mediaRefreshJob = viewModelScope.launch {
      try {
        val res = refreshMediaUseCase()
        if (!res.success && _uiState.value.connectionState is ConnectionState.Connected) {
          _uiState.update {
            it.copy(mediaState = it.mediaState.copy(available = false, hasActivePlayer = false, synced = true))
          }
        }
      } finally {
        if (mediaRefreshJob === coroutineContext[Job]) {
          mediaRefreshJob = null
        }
      }
    }
  }

  fun toggleMediaPlayPause() {
    val media = _uiState.value.mediaState
    if (!media.available) {
      refreshMedia()
      return
    }
    if (!media.hasActivePlayer || !media.canTogglePlayPause) return
    if (mediaPlayPauseJob?.isActive == true) return

    mediaPlayPauseJob = viewModelScope.launch {
      try {
        val res = toggleMediaPlayPauseUseCase()
        if (!res.success && _uiState.value.connectionState is ConnectionState.Connected) {
          bannerController.show(
            message = "Media play/pause failed: ${res.error}",
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (mediaPlayPauseJob === coroutineContext[Job]) {
          mediaPlayPauseJob = null
        }
      }
    }
  }

  fun mediaNext() {
    if (_uiState.value.connectionState !is ConnectionState.Connected) return
    val media = _uiState.value.mediaState
    if (!media.hasActivePlayer || !media.canGoNext) return
    if (mediaNextJob?.isActive == true) return
    cancelPendingMediaSeek()

    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val res = mediaNextUseCase()
        if (!res.success && _uiState.value.connectionState is ConnectionState.Connected) {
          bannerController.show(
            message = "Next track failed: ${res.error}",
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (mediaNextJob === coroutineContext[Job]) {
          mediaNextJob = null
        }
      }
    }
    mediaNextJob = job
    job.start()
  }

  fun mediaPrevious() {
    if (_uiState.value.connectionState !is ConnectionState.Connected) return
    val media = _uiState.value.mediaState
    if (!media.hasActivePlayer || !media.canGoPrevious) return
    if (mediaPreviousJob?.isActive == true) return
    cancelPendingMediaSeek()

    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val res = mediaPreviousUseCase()
        if (!res.success && _uiState.value.connectionState is ConnectionState.Connected) {
          bannerController.show(
            message = "Previous track failed: ${res.error}",
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (mediaPreviousJob === coroutineContext[Job]) {
          mediaPreviousJob = null
        }
      }
    }
    mediaPreviousJob = job
    job.start()
  }

  fun mediaRewind10s() {
    accumulateMediaSeek(-MEDIA_SEEK_STEP_SECONDS)
  }

  fun mediaForward10s() {
    accumulateMediaSeek(MEDIA_SEEK_STEP_SECONDS)
  }

  private fun accumulateMediaSeek(deltaSeconds: Int) {
    val media = _uiState.value.mediaState
    if (!media.hasActivePlayer || !media.canSeek) return

    seekBadgeClearJob?.cancel()
    seekBadgeClearJob = null
    seekTrackFingerprint = mediaTrackFingerprint(media)
    pendingSeekDeltaSec = (pendingSeekDeltaSec + deltaSeconds)
      .coerceIn(-MAX_MEDIA_SEEK_DELTA_SECONDS, MAX_MEDIA_SEEK_DELTA_SECONDS)

    if (pendingSeekDeltaSec == 0) {
      // Opposite taps netted back to 0s -> cancel burst with zero RPCs sent.
      seekDebounceJob?.cancel()
      seekDebounceJob = null
      _uiState.update { it.copy(pendingMediaSeekSeconds = 0) }
      return
    }

    val displayDelta = pendingSeekDeltaSec
    _uiState.update { current ->
      current.copy(
        pendingMediaSeekSeconds = displayDelta,
        mediaSeekPulseKey = current.mediaSeekPulseKey + 1,
      )
    }

    seekDebounceJob?.cancel()
    seekDebounceJob = viewModelScope.launch {
      delay(MEDIA_SEEK_DEBOUNCE_MS)
      val commitSec = pendingSeekDeltaSec
      pendingSeekDeltaSec = 0
      seekDebounceJob = null
      if (commitSec == 0) return@launch

      queuedSeekDeltaSec = (queuedSeekDeltaSec + commitSec)
        .coerceIn(-MAX_MEDIA_SEEK_DELTA_SECONDS, MAX_MEDIA_SEEK_DELTA_SECONDS)
      ensureMediaSeekDispatchLoopRunning()
    }
  }

  private fun ensureMediaSeekDispatchLoopRunning() {
    if (seekDispatchJob?.isActive == true) return
    seekDispatchJob = viewModelScope.launch {
      try {
        while (queuedSeekDeltaSec != 0) {
          val batchSec = queuedSeekDeltaSec
          queuedSeekDeltaSec = 0
          val res = mediaSeekRelativeUseCase(batchSec.toLong() * 1_000_000L)
          if (!res.success && connectionRepository.connectionState.value is ConnectionState.Connected) {
            bannerController.show(
              message = "Seek failed: ${res.error}",
              severity = BannerSeverity.ERROR,
            )
          }
        }
      } finally {
        if (seekDispatchJob === coroutineContext[Job]) {
          seekDispatchJob = null
        }
      }

      // Hold the committed delta briefly for clean visual fade-out unless a new burst started.
      if (pendingSeekDeltaSec == 0 && queuedSeekDeltaSec == 0) {
        seekBadgeClearJob?.cancel()
        seekBadgeClearJob = viewModelScope.launch {
          delay(MEDIA_SEEK_BADGE_HOLD_MS)
          if (pendingSeekDeltaSec == 0 && queuedSeekDeltaSec == 0) {
            _uiState.update { it.copy(pendingMediaSeekSeconds = 0) }
          }
          seekBadgeClearJob = null
        }
      }
    }
  }

  private fun cancelPendingMediaSeek() {
    seekDebounceJob?.cancel()
    seekDebounceJob = null
    seekDispatchJob?.cancel()
    seekDispatchJob = null
    seekBadgeClearJob?.cancel()
    seekBadgeClearJob = null
    pendingSeekDeltaSec = 0
    queuedSeekDeltaSec = 0
    seekTrackFingerprint = ""
    if (_uiState.value.pendingMediaSeekSeconds != 0) {
      _uiState.update { it.copy(pendingMediaSeekSeconds = 0) }
    }
  }

  private fun mediaTrackFingerprint(media: MediaState): String =
    "${media.playerId}|${media.title}|${media.artist}"

  fun selectMediaPlayer(playerId: String) {
    if (playerId.isBlank() || playerId == _uiState.value.mediaState.playerId) return
    if (mediaSelectPlayerJob?.isActive == true) return
    cancelPendingMediaSeek()

    mediaSelectPlayerJob = viewModelScope.launch {
      try {
        val res = selectMediaPlayerUseCase(playerId)
        if (!res.success && _uiState.value.connectionState is ConnectionState.Connected) {
          bannerController.show(
            message = "Switch player failed: ${res.error}",
            severity = BannerSeverity.ERROR,
          )
        }
      } finally {
        if (mediaSelectPlayerJob === coroutineContext[Job]) {
          mediaSelectPlayerJob = null
        }
      }
    }
  }

  fun onMediaArtworkUrlLoadFailed(artworkId: String) {
    if (artworkId.isBlank() || artworkId == fallbackAttemptedArtworkId) return
    val current = _uiState.value.mediaState
    if (current.artworkId != artworkId) return
    fallbackAttemptedArtworkId = artworkId
    fetchMediaArtworkFromHost(artworkId)
  }

  private fun syncMediaArtwork(media: MediaState) {
    val id = media.artworkId
    if (!media.hasActivePlayer || id.isBlank()) {
      mediaArtworkJob?.cancel()
      mediaArtworkJob = null
      lastLoadedArtworkId = ""
      fallbackAttemptedArtworkId = ""
      if (
        _uiState.value.mediaArtworkBytes != null ||
        _uiState.value.mediaArtworkBytesId.isNotEmpty() ||
        _uiState.value.failedArtworkId.isNotEmpty()
      ) {
        _uiState.update {
          it.copy(mediaArtworkBytes = null, mediaArtworkBytesId = "", failedArtworkId = "")
        }
      }
      return
    }

    if (id == lastLoadedArtworkId) return
    lastLoadedArtworkId = id
    fallbackAttemptedArtworkId = ""
    if (_uiState.value.failedArtworkId.isNotEmpty()) {
      _uiState.update { it.copy(failedArtworkId = "") }
    }

    if (media.artworkInline || media.artworkUrl.isBlank()) {
      fetchMediaArtworkFromHost(id)
    } else {
      mediaArtworkJob?.cancel()
      mediaArtworkJob = null
      _uiState.update {
        it.copy(mediaArtworkBytes = null, mediaArtworkBytesId = "", failedArtworkId = "")
      }
    }
  }

  private fun fetchMediaArtworkFromHost(artworkId: String) {
    mediaArtworkJob?.cancel()
    mediaArtworkJob = viewModelScope.launch {
      val art = getMediaArtworkUseCase(artworkId)
      if (_uiState.value.mediaState.artworkId != artworkId) return@launch
      if (art != null && art.bytes.isNotEmpty()) {
        _uiState.update {
          it.copy(
            mediaArtworkBytes = art.bytes,
            mediaArtworkBytesId = artworkId,
            failedArtworkId = "",
          )
        }
      } else {
        _uiState.update {
          it.copy(
            mediaArtworkBytes = null,
            mediaArtworkBytesId = "",
            failedArtworkId = artworkId,
          )
        }
      }
    }
  }

  private fun resetMediaInteractionState() {
    cancelPendingMediaSeek()
    mediaArtworkJob?.cancel()
    mediaArtworkJob = null
    mediaRefreshJob?.cancel()
    mediaRefreshJob = null
    mediaPlayPauseJob?.cancel()
    mediaPlayPauseJob = null
    mediaNextJob?.cancel()
    mediaNextJob = null
    mediaPreviousJob?.cancel()
    mediaPreviousJob = null
    mediaSelectPlayerJob?.cancel()
    mediaSelectPlayerJob = null
    lastLoadedArtworkId = ""
    fallbackAttemptedArtworkId = ""
    if (
      _uiState.value.mediaArtworkBytes != null ||
      _uiState.value.mediaArtworkBytesId.isNotEmpty() ||
      _uiState.value.failedArtworkId.isNotEmpty()
    ) {
      _uiState.update {
        it.copy(mediaArtworkBytes = null, mediaArtworkBytesId = "", failedArtworkId = "")
      }
    }
  }

  fun onVolumeSliderChange(rawLevel: Int) {
    val level = rawLevel.coerceIn(0, 100)

    // Cancel any pending post-release settle timer immediately so an earlier drag can never
    // unlock or overwrite the new drag with a stale remote snapshot.
    volumeSettleJob?.cancel()
    volumeSettleJob = null

    interactionGeneration++
    isSliderPressed = true
    isVolumeInteractionLocked = true
    desiredVolume = level

    _uiState.update { current ->
      val currentVol = current.volumeState
      val confirmedNonZero = lastConfirmedVolume?.takeIf { it > 0 }
      val nextLastNonZero = when {
        level > 0 -> level
        confirmedNonZero != null -> confirmedNonZero
        currentVol.volume > 0 -> currentVol.volume
        else -> currentVol.lastNonZeroVolume
      }
      current.copy(
        isDraggingVolume = true,
        volumeState = currentVol.copy(
          volume = level,
          muted = level == 0,
          lastNonZeroVolume = nextLastNonZero,
          synced = true,
        ),
      )
    }

    ensureVolumeDispatchLoopRunning()
  }

  fun onVolumeSliderChangeFinished() {
    if (!isSliderPressed && !isVolumeInteractionLocked) return
    val settledLevel = _uiState.value.volumeState.displayVolume
    isSliderPressed = false
    desiredVolume = settledLevel

    // Wake up any coalesce wait immediately so the final settled value dispatches right away
    // without cancelling an in-flight RPC on the TLS stream.
    wakeDispatchWait?.complete(Unit)

    if (volumeDispatchJob?.isActive == true) {
      return
    }

    if (settledLevel != lastConfirmedVolume) {
      ensureVolumeDispatchLoopRunning()
    } else {
      desiredVolume = null
      scheduleVolumeSettle(interactionGeneration)
    }
  }

  fun toggleVolumeMute() {
    val current = _uiState.value.volumeState
    if (!current.available) {
      refreshVolume()
      return
    }

    volumeSettleJob?.cancel()
    volumeSettleJob = null
    val generation = ++interactionGeneration
    isSliderPressed = false
    desiredVolume = null
    wakeDispatchWait?.complete(Unit)
    isVolumeInteractionLocked = true

    val currentlyMuted = current.muted || current.volume == 0
    val optimisticNext = if (currentlyMuted) {
      val restore = current.lastNonZeroVolume.takeIf { it > 0 } ?: DEFAULT_FALLBACK_VOLUME
      current.copy(volume = restore, muted = false, lastNonZeroVolume = restore, synced = true)
    } else {
      val saved = current.volume.takeIf { it > 0 } ?: current.lastNonZeroVolume
      current.copy(muted = true, lastNonZeroVolume = saved, synced = true)
    }
    _uiState.update { it.copy(isDraggingVolume = false, volumeState = optimisticNext) }

    val inFlightVolumeDispatch = volumeDispatchJob
    muteToggleJob?.cancel()
    muteToggleJob = viewModelScope.launch {
      inFlightVolumeDispatch?.join()
      if (generation != interactionGeneration) return@launch
      val res = toggleMuteUseCase()
      if (generation != interactionGeneration) return@launch
      if (!res.success) {
        isVolumeInteractionLocked = false
        bannerController.show(
          message = "Volume toggle failed: ${res.error}",
          severity = BannerSeverity.ERROR,
        )
        refreshVolume()
      } else {
        val remote = macroRepository.volumeState.value
        if (res.output.isNotBlank() && remote.synced) {
          lastConfirmedVolume = remote.displayVolume
          _uiState.update { it.copy(volumeState = remote) }
        } else {
          lastConfirmedVolume = optimisticNext.displayVolume
        }
        scheduleVolumeSettle(generation)
      }
      muteToggleJob = null
    }
  }

  private fun ensureVolumeDispatchLoopRunning() {
    if (volumeDispatchJob?.isActive == true) return
    volumeDispatchJob = viewModelScope.launch {
      var lastDispatchFailed = false
      var lastDispatchError = ""
      while (true) {
        // If a previous dispatch happened within the minimum pace interval and the user is still
        // dragging, wait only for the remaining pace window (waking immediately on release).
        val activeGate = paceGateJob
        if (activeGate != null && activeGate.isActive && isSliderPressed) {
          val wakeSignal = CompletableDeferred<Unit>()
          wakeDispatchWait = wakeSignal
          try {
            select<Unit> {
              activeGate.onJoin { }
              wakeSignal.onAwait { }
            }
          } finally {
            if (wakeDispatchWait === wakeSignal) {
              wakeDispatchWait = null
            }
          }
        }

        val target = desiredVolume ?: break
        desiredVolume = null

        if (target == lastConfirmedVolume) {
          lastDispatchFailed = false
          lastDispatchError = ""
          continue
        }

        // Dispatch immediately on the leading edge (0ms artificial wait), while running the
        // minimum interval gate concurrently with the RPC. Fast RTTs stay smoothly paced without
        // flooding pactl, and slower RTTs (>= 25ms) send the next coalesced target with 0ms wait.
        paceGateJob?.cancel()
        paceGateJob = viewModelScope.launch { delay(VOLUME_MIN_DISPATCH_INTERVAL_MS) }

        val res = setVolumeUseCase(target)
        if (res.success) {
          lastConfirmedVolume = target
          lastDispatchFailed = false
          lastDispatchError = ""
          val remote = macroRepository.volumeState.value
          if (res.output.isNotBlank() && remote.synced && remote.displayVolume == target) {
            _uiState.update { current ->
              if (current.volumeState.displayVolume == target) {
                current.copy(
                  volumeState = current.volumeState.copy(
                    lastNonZeroVolume = remote.lastNonZeroVolume,
                    sinkName = remote.sinkName.ifBlank { current.volumeState.sinkName },
                  ),
                )
              } else {
                current
              }
            }
          }
        } else {
          lastDispatchFailed = true
          lastDispatchError = res.error
        }
      }

      if (!isSliderPressed && muteToggleJob?.isActive != true) {
        if (lastDispatchFailed) {
          isVolumeInteractionLocked = false
          _uiState.update { it.copy(isDraggingVolume = false) }
          if (_uiState.value.connectionState is ConnectionState.Connected) {
            bannerController.show(
              message = lastDispatchError.ifBlank { "Failed to update volume" },
              severity = BannerSeverity.ERROR,
            )
          }
          refreshVolume()
        } else {
          scheduleVolumeSettle(interactionGeneration)
        }
      }
    }
  }

  private fun scheduleVolumeSettle(expectedGeneration: Long) {
    volumeSettleJob?.cancel()
    volumeSettleJob = viewModelScope.launch {
      delay(VOLUME_SETTLE_GRACE_MS)
      if (expectedGeneration != interactionGeneration || isSliderPressed) return@launch
      isVolumeInteractionLocked = false
      _uiState.update { current ->
        val remote = macroRepository.volumeState.value
        val reconciled = if (
          remote.synced &&
          (!remote.available || remote.displayVolume == current.volumeState.displayVolume)
        ) {
          remote
        } else {
          current.volumeState
        }
        current.copy(
          isDraggingVolume = false,
          volumeState = reconciled,
        )
      }
      volumeSettleJob = null
    }
  }

  private fun resetVolumeInteractionState() {
    volumeDispatchJob?.cancel()
    volumeDispatchJob = null
    volumeSettleJob?.cancel()
    volumeSettleJob = null
    volumeRefreshJob?.cancel()
    volumeRefreshJob = null
    muteToggleJob?.cancel()
    muteToggleJob = null
    micMuteJob?.cancel()
    micMuteJob = null
    paceGateJob?.cancel()
    paceGateJob = null
    wakeDispatchWait?.cancel()
    wakeDispatchWait = null
    desiredVolume = null
    lastConfirmedVolume = null
    isSliderPressed = false
    isVolumeInteractionLocked = false
    interactionGeneration++
  }

  companion object {
    const val LOCK_SCREEN_TILE_ID = "macro-lock-screen"
    const val LOCK_SCREEN_ACTION = "lock_screen"
    private const val VOLUME_MIN_DISPATCH_INTERVAL_MS = 25L
    const val VOLUME_SETTLE_GRACE_MS = 220L
    const val DEFAULT_FALLBACK_VOLUME = 50
    const val MEDIA_SEEK_STEP_SECONDS = 10
    const val MAX_MEDIA_SEEK_DELTA_SECONDS = 3_600
    const val MEDIA_SEEK_DEBOUNCE_MS = 380L
    const val MEDIA_SEEK_BADGE_HOLD_MS = 280L
    const val TILE_REORDER_DEBOUNCE_MS = 120L
    private const val MAX_UI_ICON_ENTRIES = 96

    private val PROFILE_CYCLE_ORDER = listOf(
      PowerProfile.POWER_SAVER,
      PowerProfile.BALANCED,
      PowerProfile.PERFORMANCE,
    )

    fun nextPowerProfile(powerState: PowerState): PowerProfile? {
      if (!powerState.profileAvailable) return null
      val orderedAvailable = PROFILE_CYCLE_ORDER.filter { it in powerState.availableProfiles }
      if (orderedAvailable.size < 2) return null
      val currentIndex = orderedAvailable.indexOf(powerState.activeProfile)
      return if (currentIndex < 0) {
        orderedAvailable.first()
      } else {
        orderedAvailable[(currentIndex + 1) % orderedAvailable.size]
      }
    }
  }
}
