package com.ucp.client.data.repository

import android.content.Context
import com.ucp.client.data.crypto.Ed25519IdentityManager
import com.ucp.client.data.discovery.NsdDiscoveryDataSource
import com.ucp.client.data.discovery.UdpConnectRequestListener
import com.ucp.client.data.discovery.UdpDiscoveryDataSource
import com.ucp.client.data.local.MacroTileDao
import com.ucp.client.data.local.MacroTileEntity
import com.ucp.client.data.local.SavedHostDao
import com.ucp.client.data.local.SavedHostEntity
import com.ucp.client.data.local.UcpDatabase
import com.ucp.client.data.local.WebLinkDao
import com.ucp.client.data.local.WebLinkEntity
import com.ucp.client.data.network.NetworkMonitor
import com.ucp.client.data.preferences.AppPreferencesDataSource
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.data.remote.UcpTlsClient
import com.ucp.client.di.IoDispatcher
import com.ucp.client.domain.model.AppCategory
import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.AppsCatalogState
import com.ucp.client.domain.model.AudioState
import com.ucp.client.domain.model.BatteryState
import com.ucp.client.domain.model.ChromeProfile
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DesktopApp
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.DisplayState
import com.ucp.client.domain.model.FanMode
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.MacroTile
import com.ucp.client.domain.model.MediaArtwork
import com.ucp.client.domain.model.MediaState
import com.ucp.client.domain.model.PowerProfile
import com.ucp.client.domain.model.PowerState
import com.ucp.client.domain.model.SavedHost
import com.ucp.client.domain.model.SystemPowerAction
import com.ucp.client.domain.model.VolumeState
import com.ucp.client.domain.model.WebCategory
import com.ucp.client.domain.model.WebLink
import com.ucp.client.domain.model.WebOpenMode
import com.ucp.client.domain.model.WebProfilesCatalog
import com.ucp.client.domain.repository.AppsRepository
import com.ucp.client.domain.repository.AudioRepository
import com.ucp.client.domain.repository.BatteryRepository
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
import com.ucp.client.domain.repository.DisplayRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.repository.MediaRepository
import com.ucp.client.domain.repository.PowerRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.SavedHostRepository
import com.ucp.client.domain.repository.WebLinksRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.bouncycastle.util.encoders.Base64
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DiscoveryRepositoryImpl @Inject constructor(
  private val nsdDataSource: NsdDiscoveryDataSource,
  private val udpDataSource: UdpDiscoveryDataSource,
  private val udpConnectRequestListener: UdpConnectRequestListener,
) : DiscoveryRepository {
  override suspend fun discoverHosts(udpPort: Int, timeoutMs: Long): List<DiscoveredHost> =
    coroutineScope {
      val mdnsJob = async { nsdDataSource.discover(timeoutMs) }
      val udpJob = async { udpDataSource.discover(udpPort, timeoutMs) }

      val merged = linkedMapOf<String, DiscoveredHost>()
      (mdnsJob.await() + udpJob.await()).forEach { host ->
        val key = "${host.address}:${host.tcpPort}"
        val existing = merged[key]
        if (existing == null || (existing.hostId.isBlank() && host.hostId.isNotBlank())) {
          merged[key] = host
        }
      }
      merged.values.toList()
    }

  override fun observeHostWakeRequests(udpPort: Int): Flow<DiscoveredHost> =
    udpConnectRequestListener.listen(udpPort)
}

@Singleton
class ConnectionRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
  private val identityManager: Ed25519IdentityManager,
  private val networkMonitor: NetworkMonitor,
) : ConnectionRepository {
  override val connectionState: StateFlow<ConnectionState> = tlsClient.state
  override val isLocalNetworkAvailable: StateFlow<Boolean> = networkMonitor.isLocalNetworkAvailable

  @Volatile
  private var autoReconnectAllowed: Boolean = false

  override fun getDeviceIdentity(): DeviceIdentity = identityManager.getIdentity()

  override fun markManualDisconnect() {
    autoReconnectAllowed = false
  }

  override fun isAutoReconnectAllowed(): Boolean = autoReconnectAllowed

  override suspend fun connect(host: DiscoveredHost) {
    autoReconnectAllowed = true
    tlsClient.connect(host)
  }

  override suspend fun handleHostWake(host: DiscoveredHost): Boolean {
    if (host.hostId.isBlank()) return false
    autoReconnectAllowed = true
    return tlsClient.handleHostWake(host)
  }

  override suspend fun disconnect() = tlsClient.disconnect()

  override suspend fun ping(): Result<Long> = tlsClient.ping()
}

@Singleton
class MacroRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
  private val macroTileDao: MacroTileDao,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : MacroRepository {
  override val volumeState: StateFlow<VolumeState> = tlsClient.volumeState

  override fun observeMacroTiles(): Flow<List<MacroTile>> =
    macroTileDao.observeAll().map { list -> list.map { it.toDomain() } }

  override suspend fun ensureDefaultTiles() = withContext(ioDispatcher) {
    if (macroTileDao.count() == 0) {
      macroTileDao.upsertAll(UcpDatabase.DEFAULT_TILES)
    } else {
      macroTileDao.deleteById(UcpDatabase.OBSOLETE_MEDIA_TILE_ID)
      macroTileDao.activateTile(
        id = UcpDatabase.DISPLAY_TILE_ID,
        title = "Display",
        subtitle = "Brightness & Night Light",
        action = UcpDatabase.ACTION_OPEN_DISPLAY,
      )

      // Migrate legacy placeholder "slot-custom" -> active "slot-apps" in place,
      // or insert "slot-apps" if missing.
      val existingCustom = macroTileDao.getById(UcpDatabase.OBSOLETE_CUSTOM_TILE_ID)
      val existingApps = macroTileDao.getById(UcpDatabase.APPS_TILE_ID)
      if (existingCustom != null) {
        macroTileDao.deleteById(UcpDatabase.OBSOLETE_CUSTOM_TILE_ID)
        if (existingApps == null) {
          macroTileDao.upsert(
            MacroTileEntity(
              id = UcpDatabase.APPS_TILE_ID,
              title = "Apps",
              subtitle = "Launch Ubuntu apps",
              action = UcpDatabase.ACTION_OPEN_APPS,
              iconKey = "apps",
              position = existingCustom.position,
              enabled = true,
            ),
          )
        }
      } else if (existingApps == null) {
        val nextPos = macroTileDao.maxPosition() + 1
        macroTileDao.upsert(
          MacroTileEntity(
            id = UcpDatabase.APPS_TILE_ID,
            title = "Apps",
            subtitle = "Launch Ubuntu apps",
            action = UcpDatabase.ACTION_OPEN_APPS,
            iconKey = "apps",
            position = nextPos,
            enabled = true,
          ),
        )
      }
    }
  }

  override suspend fun reorderMacroTiles(orderedIds: List<String>) = withContext(ioDispatcher) {
    macroTileDao.updateOrder(orderedIds)
  }

  override suspend fun pinAppTile(app: DesktopApp) = withContext(ioDispatcher) {
    val cleanId = app.desktopId.trim()
    if (cleanId.isEmpty()) return@withContext
    val tileId = UcpDatabase.pinnedAppTileId(cleanId)
    val existing = macroTileDao.getById(tileId)
    val position = existing?.position ?: (macroTileDao.maxPosition() + 1)
    macroTileDao.upsert(
      MacroTileEntity(
        id = tileId,
        title = app.name.ifBlank { cleanId },
        subtitle = app.category.displayLabel,
        action = UcpDatabase.ACTION_APP_LAUNCH,
        iconKey = app.category.fallbackIconKey,
        position = position,
        enabled = true,
        desktopId = cleanId,
        iconId = app.iconId,
      ),
    )
  }

  override suspend fun unpinAppTile(desktopId: String) = withContext(ioDispatcher) {
    val cleanId = desktopId.trim()
    if (cleanId.isEmpty()) return@withContext
    macroTileDao.deletePinnedByDesktopId(cleanId)
  }

  override suspend fun syncPinnedAppMetadata(apps: List<DesktopApp>) = withContext(ioDispatcher) {
    if (apps.isEmpty()) return@withContext
    val byId = apps.associateBy { it.desktopId }
    val pinned = macroTileDao.getAll().filter { it.action == UcpDatabase.ACTION_APP_LAUNCH && it.desktopId.isNotBlank() }
    for (tile in pinned) {
      val fresh = byId[tile.desktopId] ?: continue
      val newTitle = fresh.name.ifBlank { tile.title }
      val newSub = fresh.category.displayLabel
      val newIconKey = fresh.category.fallbackIconKey
      val newIconId = fresh.iconId
      if (
        tile.title != newTitle ||
        tile.subtitle != newSub ||
        tile.iconKey != newIconKey ||
        tile.iconId != newIconId
      ) {
        macroTileDao.updatePinnedMetadata(
          desktopId = tile.desktopId,
          title = newTitle,
          subtitle = newSub,
          iconKey = newIconKey,
          iconId = newIconId,
        )
      }
    }
  }

  override suspend fun sendMacro(
    macroId: String,
    action: String,
    params: JsonElement?,
  ): MacroResult = tlsClient.sendMacro(macroId = macroId, action = action, params = params)

  override suspend fun refreshVolume(): MacroResult =
    tlsClient.sendMacro(macroId = "volume-get", action = "volume_get")

  override suspend fun setVolume(volume: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "volume-set",
      action = "volume_set",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.VolumeSetParamsDto(volume.coerceIn(0, 100)),
      ),
    )

  override suspend fun toggleMute(): MacroResult =
    tlsClient.sendMacro(macroId = "volume-toggle-mute", action = "volume_toggle_mute")
}

@Singleton
class MediaRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : MediaRepository {
  override val mediaState: StateFlow<MediaState> = tlsClient.mediaState

  private val artworkCacheLock = Any()
  private val artworkCache = LinkedHashMap<String, MediaArtwork>(MAX_ARTWORK_CACHE_ENTRIES, 0.75f, true)

  override suspend fun refreshMedia(): MacroResult =
    tlsClient.sendMacro(macroId = "media-get", action = "media_get")

  override suspend fun playPause(): MacroResult =
    tlsClient.sendMacro(macroId = "media-play-pause", action = "media_play_pause")

  override suspend fun next(): MacroResult =
    tlsClient.sendMacro(macroId = "media-next", action = "media_next")

  override suspend fun previous(): MacroResult =
    tlsClient.sendMacro(macroId = "media-previous", action = "media_previous")

  override suspend fun seekRelative(offsetUs: Long): MacroResult =
    tlsClient.sendMacro(
      macroId = "media-seek-relative",
      action = "media_seek_relative",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.MediaSeekRelativeParamsDto(offsetUs = offsetUs),
      ),
    )

  override suspend fun selectPlayer(playerId: String): MacroResult =
    tlsClient.sendMacro(
      macroId = "media-select-player",
      action = "media_select_player",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.MediaSelectPlayerParamsDto(playerId = playerId),
      ),
    )

  override suspend fun getArtwork(artworkId: String): MediaArtwork? {
    val cleanId = artworkId.trim()
    if (cleanId.isEmpty()) return null

    synchronized(artworkCacheLock) {
      artworkCache[cleanId]?.let { return it }
    }

    val res = tlsClient.sendMacro(
      macroId = "media-get-artwork",
      action = "media_get_artwork",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.MediaGetArtworkParamsDto(artworkId = cleanId),
      ),
    )
    if (!res.success || res.output.isBlank()) return null

    val dto = UcpProtocol.parseMediaArtworkJson(res.output) ?: return null
    val bytes = runCatching { Base64.decode(dto.dataBase64) }.getOrNull() ?: return null
    if (bytes.isEmpty()) return null

    val artwork = MediaArtwork(
      artworkId = dto.artworkId.ifBlank { cleanId },
      mimeType = dto.mimeType.ifBlank { "image/jpeg" },
      bytes = bytes,
    )
    synchronized(artworkCacheLock) {
      artworkCache[cleanId] = artwork
      while (artworkCache.size > MAX_ARTWORK_CACHE_ENTRIES) {
        val eldest = artworkCache.entries.firstOrNull()?.key ?: break
        artworkCache.remove(eldest)
      }
    }
    return artwork
  }

  private companion object {
    const val MAX_ARTWORK_CACHE_ENTRIES = 24
  }
}

@Singleton
class DisplayRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : DisplayRepository {
  override val displayState: StateFlow<DisplayState> = tlsClient.displayState

  override suspend fun getDisplay(): MacroResult =
    tlsClient.sendMacro(macroId = "display-get", action = "display_get")

  override suspend fun refreshDisplay(): MacroResult =
    tlsClient.sendMacro(macroId = "display-refresh", action = "display_refresh")

  override suspend fun setDisplayBrightness(displayId: String, brightness: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "display-set-brightness",
      action = "display_set_brightness",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.DisplaySetBrightnessParamsDto(
          displayId = displayId,
          brightness = brightness.coerceIn(0, 100),
        ),
      ),
    )

  override suspend fun setAllBrightness(brightness: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "display-set-brightness-all",
      action = "display_set_brightness",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.DisplaySetBrightnessParamsDto(
          target = "all",
          brightness = brightness.coerceIn(0, 100),
        ),
      ),
    )

  override suspend fun setNightLight(enabled: Boolean?, temperature: Int?): MacroResult =
    tlsClient.sendMacro(
      macroId = "display-set-night-light",
      action = "display_set_night_light",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.DisplaySetNightLightParamsDto(
          enabled = enabled,
          temperature = temperature,
        ),
      ),
    )
}

@Singleton
class BatteryRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : BatteryRepository {
  override val batteryState: StateFlow<BatteryState> = tlsClient.batteryState

  override suspend fun getBattery(): MacroResult =
    tlsClient.sendMacro(macroId = "battery-get", action = "battery_get")

  override suspend fun refreshBattery(): MacroResult =
    tlsClient.sendMacro(macroId = "battery-refresh", action = "battery_refresh")
}

@Singleton
class PowerRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : PowerRepository {
  override val powerState: StateFlow<PowerState> = tlsClient.powerState

  override suspend fun getPower(): MacroResult =
    tlsClient.sendMacro(macroId = "power-get", action = "power_get")

  override suspend fun refreshPower(): MacroResult =
    tlsClient.sendMacro(macroId = "power-refresh", action = "power_refresh")

  override suspend fun setPowerProfile(profile: PowerProfile): MacroResult =
    tlsClient.sendMacro(
      macroId = "power-set-profile-${profile.wireValue}",
      action = "power_set_profile",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.PowerSetProfileParamsDto(profile = profile.wireValue),
      ),
    )

  override suspend fun setFanMode(mode: FanMode): MacroResult =
    tlsClient.sendMacro(
      macroId = "fan-set-mode-${mode.wireValue}",
      action = "fan_set_mode",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.FanSetModeParamsDto(mode = mode.wireValue),
      ),
    )

  override suspend fun executePowerAction(action: SystemPowerAction): MacroResult =
    tlsClient.sendMacro(
      macroId = "power-action-${action.wireAction}",
      action = action.wireAction,
    )
}

@Singleton
class AudioRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
) : AudioRepository {
  override val audioState: StateFlow<AudioState> = tlsClient.audioState

  override suspend fun getAudio(): MacroResult =
    tlsClient.sendMacro(macroId = "audio-get", action = "audio_get")

  override suspend fun refreshAudio(): MacroResult =
    tlsClient.sendMacro(macroId = "audio-refresh", action = "audio_refresh")

  override suspend fun setDefaultSink(sinkName: String, moveStreams: Boolean): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-default-sink",
      action = "audio_set_default_sink",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetDefaultSinkParamsDto(sinkName = sinkName, moveStreams = moveStreams),
      ),
    )

  override suspend fun setDefaultSource(sourceName: String, moveStreams: Boolean): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-default-source",
      action = "audio_set_default_source",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetDefaultSourceParamsDto(sourceName = sourceName, moveStreams = moveStreams),
      ),
    )

  override suspend fun setMicVolume(volume: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-mic-volume",
      action = "audio_set_mic_volume",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetMicVolumeParamsDto(volume = volume.coerceIn(0, 100)),
      ),
    )

  override suspend fun toggleMicMute(): MacroResult =
    tlsClient.sendMacro(macroId = "audio-toggle-mic-mute", action = "audio_toggle_mic_mute")

  override suspend fun setMicMute(muted: Boolean): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-mic-mute",
      action = "audio_set_mic_mute",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetMicMuteParamsDto(muted = muted),
      ),
    )

  override suspend fun setAppVolume(streamId: Int, volume: Int): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-app-volume-$streamId",
      action = "audio_set_app_volume",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetAppVolumeParamsDto(streamId = streamId, volume = volume.coerceIn(0, 100)),
      ),
    )

  override suspend fun setAppMute(streamId: Int, muted: Boolean): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-set-app-mute-$streamId",
      action = "audio_set_app_mute",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioSetAppMuteParamsDto(streamId = streamId, muted = muted),
      ),
    )

  override suspend fun moveAppSink(streamId: Int, sinkName: String): MacroResult =
    tlsClient.sendMacro(
      macroId = "audio-move-app-sink-$streamId",
      action = "audio_move_app_sink",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AudioMoveAppSinkParamsDto(streamId = streamId, sinkName = sinkName),
      ),
    )
}

@Singleton
class AppsRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
  @ApplicationContext private val context: Context,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : AppsRepository {
  private val _appsCatalog = MutableStateFlow(AppsCatalogState())
  override val appsCatalog: StateFlow<AppsCatalogState> = _appsCatalog.asStateFlow()

  private val cacheLock = Any()
  private val memCache = LinkedHashMap<String, ByteArray>(MAX_MEM_ICON_ENTRIES, 0.75f, true)
  private val negativeCache = HashSet<String>()
  private val inFlightIcons = HashMap<String, CompletableDeferred<ByteArray?>>()
  // Serialize icon fetches to at most 1 waiting on UcpTlsClient.ioMutex so
  // interactive launch / volume / media commands stay responsive.
  private val iconFetchSemaphore = Semaphore(permits = 1)

  private val iconCacheDir: File by lazy {
    File(context.cacheDir, "app_icons").apply { mkdirs() }
  }

  override suspend fun fetchApps(forceRefresh: Boolean): Result<AppsCatalogState> {
    val action = if (forceRefresh) "apps_refresh" else "apps_list"
    val res = tlsClient.sendMacro(macroId = action.replace('_', '-'), action = action)
    if (!res.success) {
      return Result.failure(IllegalStateException(res.error.ifBlank { "Failed to load Ubuntu apps" }))
    }
    val dto = UcpProtocol.parseAppsCatalogJson(res.output)
      ?: return Result.failure(IllegalStateException("Invalid apps catalog response"))
    val state = AppsCatalogState(
      available = dto.available,
      updatedAtSec = dto.updatedAt,
      apps = dto.apps.map { entry ->
        DesktopApp(
          desktopId = entry.desktopId,
          name = entry.name.ifBlank { entry.desktopId },
          comment = entry.comment,
          category = AppCategory.fromWire(entry.category),
          isFavorite = entry.isFavorite,
          favoriteOrder = entry.favoriteOrder,
          iconId = entry.iconId,
          source = entry.source,
        )
      },
      synced = true,
    )
    if (forceRefresh) {
      synchronized(cacheLock) {
        negativeCache.clear()
      }
    }
    _appsCatalog.value = state
    return Result.success(state)
  }

  override suspend fun launchApp(desktopId: String): MacroResult {
    val cleanId = desktopId.trim()
    if (cleanId.isEmpty()) {
      return MacroResult(success = false, error = "Missing application ID")
    }
    return tlsClient.sendMacro(
      macroId = "app-launch-$cleanId",
      action = "app_launch",
      params = UcpProtocol.json.encodeToJsonElement(
        UcpProtocol.AppLaunchParamsDto(desktopId = cleanId),
      ),
    )
  }

  override fun getCachedAppIconSync(iconId: String): ByteArray? {
    val cleanId = sanitizeIconId(iconId) ?: return null
    synchronized(cacheLock) {
      return memCache[cleanId]
    }
  }

  override suspend fun getAppIcon(iconId: String): ByteArray? {
    val cleanId = sanitizeIconId(iconId) ?: return null

    synchronized(cacheLock) {
      memCache[cleanId]?.let { return it }
      if (cleanId in negativeCache) return null
    }

    // Tier 2: disk cache lookup (immutable by content-hashed iconId).
    val diskBytes = withContext(ioDispatcher) {
      val f = File(iconCacheDir, "$cleanId.png")
      if (f.isFile && f.length() in 1L..MAX_DISK_ICON_BYTES) {
        runCatching { f.readBytes() }.getOrNull()
      } else {
        null
      }
    }
    if (diskBytes != null && diskBytes.isNotEmpty()) {
      putMemCache(cleanId, diskBytes)
      return diskBytes
    }

    // Deduplicate concurrent fetches for the same iconId; if the leader is cancelled,
    // surviving waiters loop and retry becoming leader.
    while (true) {
      var leader = false
      val deferred: CompletableDeferred<ByteArray?> = synchronized(cacheLock) {
        memCache[cleanId]?.let { return it }
        if (cleanId in negativeCache) return null
        val existing = inFlightIcons[cleanId]
        if (existing != null) {
          existing
        } else {
          leader = true
          CompletableDeferred<ByteArray?>().also { inFlightIcons[cleanId] = it }
        }
      }

      if (!leader) {
        try {
          return deferred.await()
        } catch (e: CancellationException) {
          if (!currentCoroutineContext().isActive) {
            throw e
          }
          synchronized(cacheLock) {
            if (inFlightIcons[cleanId] === deferred) {
              inFlightIcons.remove(cleanId)
            }
          }
          continue
        }
      }

      try {
        var isExplicitlyMissing = false
        val fetched = iconFetchSemaphore.withPermit {
          val res = tlsClient.sendMacro(
            macroId = "app-icon-$cleanId",
            action = "app_get_icon",
            params = UcpProtocol.json.encodeToJsonElement(
              UcpProtocol.AppGetIconParamsDto(iconId = cleanId),
            ),
          )
          if (!res.success) {
            isExplicitlyMissing = isDefinitiveIconMissError(res.error)
            null
          } else if (res.output.isBlank()) {
            isExplicitlyMissing = true
            null
          } else {
            val dto = UcpProtocol.parseAppIconJson(res.output)
            val rawBase64 = dto?.dataBase64.orEmpty()
            if (dto == null || rawBase64.isBlank()) {
              isExplicitlyMissing = true
              null
            } else {
              val bytes = runCatching { Base64.decode(rawBase64) }.getOrNull()
              if (bytes == null || bytes.isEmpty()) {
                isExplicitlyMissing = true
                null
              } else {
                bytes
              }
            }
          }
        }

        if (fetched != null) {
          putMemCache(cleanId, fetched)
          withContext(ioDispatcher) {
            runCatching {
              val out = File(iconCacheDir, "$cleanId.png")
              out.writeBytes(fetched)
              pruneDiskCache()
            }
          }
        } else if (isExplicitlyMissing) {
          synchronized(cacheLock) {
            negativeCache.add(cleanId)
          }
        }
        deferred.complete(fetched)
        return fetched
      } catch (e: CancellationException) {
        synchronized(cacheLock) {
          if (inFlightIcons[cleanId] === deferred) {
            inFlightIcons.remove(cleanId)
          }
        }
        deferred.cancel(e)
        throw e
      } catch (e: Throwable) {
        deferred.complete(null)
        throw e
      } finally {
        synchronized(cacheLock) {
          if (inFlightIcons[cleanId] === deferred) {
            inFlightIcons.remove(cleanId)
          }
        }
      }
    }
  }

  private fun isDefinitiveIconMissError(error: String): Boolean =
    error.contains("not found", ignoreCase = true) ||
      error.contains("failed to rasterize", ignoreCase = true)

  override fun clearSessionCache() {
    _appsCatalog.value = AppsCatalogState()
    synchronized(cacheLock) {
      negativeCache.clear()
    }
  }

  private fun putMemCache(iconId: String, bytes: ByteArray) {
    synchronized(cacheLock) {
      memCache[iconId] = bytes
      while (memCache.size > MAX_MEM_ICON_ENTRIES) {
        val eldest = memCache.entries.firstOrNull()?.key ?: break
        memCache.remove(eldest)
      }
    }
  }

  private fun pruneDiskCache() {
    val files = iconCacheDir.listFiles()?.filter { it.isFile } ?: return
    if (files.size <= MAX_DISK_ICON_FILES) return
    files.sortedBy { it.lastModified() }
      .take(files.size - MAX_DISK_ICON_FILES)
      .forEach { it.delete() }
  }

  private fun sanitizeIconId(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > 64) return null
    if (!trimmed.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return null
    return trimmed
  }

  private companion object {
    const val MAX_MEM_ICON_ENTRIES = 96
    const val MAX_DISK_ICON_FILES = 128
    const val MAX_DISK_ICON_BYTES = 128L * 1024L
  }
}

@Singleton
class PreferencesRepositoryImpl @Inject constructor(
  private val dataSource: AppPreferencesDataSource,
) : PreferencesRepository {
  override val preferences: Flow<AppPreferences> = dataSource.preferencesFlow

  override suspend fun setDevMode(enabled: Boolean) = dataSource.setDevMode(enabled)

  override suspend fun setManualAddress(address: String) = dataSource.setManualAddress(address)

  override suspend fun setLinkDisplays(enabled: Boolean) = dataSource.setLinkDisplays(enabled)

  override suspend fun setSelectedChromeProfile(profileDir: String) =
    dataSource.setSelectedChromeProfile(profileDir)

  override suspend fun setLastWebOpenMode(openMode: String) =
    dataSource.setLastWebOpenMode(openMode)

  override suspend fun setWebLinksSeeded(seeded: Boolean) =
    dataSource.setWebLinksSeeded(seeded)
}

@Singleton
class WebLinksRepositoryImpl @Inject constructor(
  private val tlsClient: UcpTlsClient,
  private val webLinkDao: WebLinkDao,
  private val preferencesDataSource: AppPreferencesDataSource,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : WebLinksRepository {
  private val _profilesCatalog = MutableStateFlow(WebProfilesCatalog())
  override val profilesCatalog: StateFlow<WebProfilesCatalog> = _profilesCatalog.asStateFlow()

  override fun observeWebLinks(): Flow<List<WebLink>> =
    webLinkDao.observeAll().map { entities -> entities.map { it.toDomain() } }

  override suspend fun ensurePresetWebLinks() = withContext(ioDispatcher) {
    val prefs = preferencesDataSource.preferencesFlow.first()
    if (prefs.webLinksSeeded) return@withContext
    if (webLinkDao.count() == 0) {
      webLinkDao.upsertAll(UcpDatabase.presetWebLinks())
    }
    preferencesDataSource.setWebLinksSeeded(true)
  }

  override suspend fun upsertWebLink(link: WebLink) = withContext(ioDispatcher) {
    val position = if (link.position >= 0) link.position else (webLinkDao.maxPosition() + 1)
    val createdAt = if (link.createdAtMs > 0L) link.createdAtMs else System.currentTimeMillis()
    webLinkDao.upsert(
      WebLinkEntity(
        id = link.id,
        title = link.title.trim(),
        url = link.url.trim(),
        category = link.category.label,
        badgeText = link.resolvedBadgeText,
        badgeColorHex = link.badgeColorHex,
        position = position,
        createdAtMs = createdAt,
      ),
    )
  }

  override suspend fun deleteWebLink(id: String) = withContext(ioDispatcher) {
    webLinkDao.deleteById(id)
  }

  override suspend fun reorderWebLinks(orderedIds: List<String>) = withContext(ioDispatcher) {
    webLinkDao.updateOrder(orderedIds)
  }

  override suspend fun fetchChromeProfiles(): Result<WebProfilesCatalog> {
    val res = tlsClient.sendMacro(macroId = "web-profiles-get", action = "web_profiles_get")
    if (!res.success) {
      return Result.failure(IllegalStateException(res.error.ifBlank { "Failed to load Chrome profiles" }))
    }
    val dto = UcpProtocol.parseWebProfilesJson(res.output)
      ?: return Result.failure(IllegalStateException("Invalid Chrome profiles response from host"))
    val catalog = WebProfilesCatalog(
      chromeAvailable = dto.chromeAvailable,
      defaultBrowserFallback = dto.defaultBrowserFallback,
      profiles = dto.profiles.map { p ->
        ChromeProfile(
          profileDir = p.profileDir,
          name = p.name.ifBlank { p.profileDir },
          gaiaName = p.gaiaName,
          userName = p.userName,
          isLastUsed = p.isLastUsed,
        )
      },
      synced = true,
    )
    _profilesCatalog.value = catalog
    return Result.success(catalog)
  }

  override suspend fun openWebLink(
    url: String,
    profileDir: String,
    openMode: WebOpenMode,
  ): MacroResult = tlsClient.sendMacro(
    macroId = "web-open-url",
    action = "web_open_url",
    params = UcpProtocol.json.encodeToJsonElement(
      UcpProtocol.WebOpenUrlParamsDto(
        url = url,
        profileDir = profileDir,
        openMode = openMode.wireValue,
      ),
    ),
  )

  override fun clearSessionCache() {
    _profilesCatalog.value = WebProfilesCatalog()
  }
}

@Singleton
class SavedHostRepositoryImpl @Inject constructor(
  private val savedHostDao: SavedHostDao,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : SavedHostRepository {
  override fun observeSavedHosts(): Flow<List<SavedHost>> =
    savedHostDao.observeAll().map { entities -> entities.map { it.toDomain() } }

  override suspend fun getMostRecentHost(): SavedHost? = withContext(ioDispatcher) {
    savedHostDao.getMostRecent()?.toDomain()
  }

  override suspend fun saveConnectedHost(host: DiscoveredHost, hostId: String) = withContext(ioDispatcher) {
    val key = "${host.address}:${host.tcpPort}"
    savedHostDao.upsert(
      SavedHostEntity(
        hostKey = key,
        hostId = hostId.ifBlank { host.hostId },
        name = host.name.ifBlank { host.address },
        address = host.address,
        tcpPort = host.tcpPort,
        source = host.source,
        lastConnectedAtMs = System.currentTimeMillis(),
      ),
    )
  }

  override suspend fun removeSavedHost(address: String, tcpPort: Int) = withContext(ioDispatcher) {
    savedHostDao.deleteByKey("$address:$tcpPort")
  }
}

private fun MacroTileEntity.toDomain(): MacroTile = MacroTile(
  id = id,
  title = title,
  subtitle = subtitle,
  action = action,
  iconKey = iconKey,
  position = position,
  enabled = enabled,
  desktopId = desktopId,
  iconId = iconId,
)

private fun SavedHostEntity.toDomain(): SavedHost = SavedHost(
  hostId = hostId,
  name = name,
  address = address,
  tcpPort = tcpPort,
  source = source,
  lastConnectedAtMs = lastConnectedAtMs,
)

private fun WebLinkEntity.toDomain(): WebLink = WebLink(
  id = id,
  title = title,
  url = url,
  category = WebCategory.fromStored(category),
  badgeText = badgeText,
  badgeColorHex = badgeColorHex,
  position = position,
  createdAtMs = createdAtMs,
)
