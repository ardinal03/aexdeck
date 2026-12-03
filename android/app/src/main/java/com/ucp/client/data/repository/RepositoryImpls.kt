package com.ucp.client.data.repository

import com.ucp.client.data.crypto.Ed25519IdentityManager
import com.ucp.client.data.discovery.NsdDiscoveryDataSource
import com.ucp.client.data.discovery.UdpConnectRequestListener
import com.ucp.client.data.discovery.UdpDiscoveryDataSource
import com.ucp.client.data.local.MacroTileDao
import com.ucp.client.data.local.MacroTileEntity
import com.ucp.client.data.local.SavedHostDao
import com.ucp.client.data.local.SavedHostEntity
import com.ucp.client.data.local.UcpDatabase
import com.ucp.client.data.network.NetworkMonitor
import com.ucp.client.data.preferences.AppPreferencesDataSource
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.data.remote.UcpTlsClient
import com.ucp.client.di.IoDispatcher
import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.BatteryState
import com.ucp.client.domain.model.ConnectionState
import com.ucp.client.domain.model.DeviceIdentity
import com.ucp.client.domain.model.DiscoveredHost
import com.ucp.client.domain.model.DisplayState
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.MacroTile
import com.ucp.client.domain.model.MediaArtwork
import com.ucp.client.domain.model.MediaState
import com.ucp.client.domain.model.SavedHost
import com.ucp.client.domain.model.VolumeState
import com.ucp.client.domain.repository.BatteryRepository
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
import com.ucp.client.domain.repository.DisplayRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.repository.MediaRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.SavedHostRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.bouncycastle.util.encoders.Base64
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

  override fun getDeviceIdentity(): DeviceIdentity = identityManager.getIdentity()

  override suspend fun connect(host: DiscoveredHost) = tlsClient.connect(host)

  override suspend fun handleHostWake(host: DiscoveredHost): Boolean = tlsClient.handleHostWake(host)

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
    }
  }

  override suspend fun reorderMacroTiles(orderedIds: List<String>) = withContext(ioDispatcher) {
    macroTileDao.updateOrder(orderedIds)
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
class PreferencesRepositoryImpl @Inject constructor(
  private val dataSource: AppPreferencesDataSource,
) : PreferencesRepository {
  override val preferences: Flow<AppPreferences> = dataSource.preferencesFlow

  override suspend fun setDevMode(enabled: Boolean) = dataSource.setDevMode(enabled)

  override suspend fun setManualAddress(address: String) = dataSource.setManualAddress(address)

  override suspend fun setLinkDisplays(enabled: Boolean) = dataSource.setLinkDisplays(enabled)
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
)

private fun SavedHostEntity.toDomain(): SavedHost = SavedHost(
  hostId = hostId,
  name = name,
  address = address,
  tcpPort = tcpPort,
  source = source,
  lastConnectedAtMs = lastConnectedAtMs,
)
