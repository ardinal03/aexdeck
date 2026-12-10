package com.aexdeck.client.data.repository

import com.aexdeck.client.data.local.MacroTileDao
import com.aexdeck.client.data.local.MacroTileEntity
import com.aexdeck.client.data.local.AexDeckDatabase
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.data.remote.AexDeckTlsClient
import com.aexdeck.client.di.IoDispatcher
import com.aexdeck.client.domain.model.DesktopApp
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.MacroTile
import com.aexdeck.client.domain.model.MediaArtwork
import com.aexdeck.client.domain.model.MediaState
import com.aexdeck.client.domain.model.VolumeState
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.repository.MediaRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.bouncycastle.util.encoders.Base64

@Singleton
class MacroRepositoryImpl @Inject constructor(
  private val tlsClient: AexDeckTlsClient,
  private val macroTileDao: MacroTileDao,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : MacroRepository {
  override val volumeState: StateFlow<VolumeState> = tlsClient.volumeState

  override fun observeMacroTiles(): Flow<List<MacroTile>> =
    macroTileDao.observeAll().map { list -> list.map { it.toDomain() } }

  override suspend fun ensureDefaultTiles() = withContext(ioDispatcher) {
    if (macroTileDao.count() == 0) {
      macroTileDao.upsertAll(AexDeckDatabase.DEFAULT_TILES)
    } else {
      macroTileDao.deleteById(AexDeckDatabase.OBSOLETE_MEDIA_TILE_ID)
      macroTileDao.activateTile(
        id = AexDeckDatabase.DISPLAY_TILE_ID,
        title = "Display",
        subtitle = "Brightness & Night Light",
        action = AexDeckDatabase.ACTION_OPEN_DISPLAY,
      )

      // Migrate legacy placeholder "slot-custom" -> active "slot-apps" in place,
      // or insert "slot-apps" if missing.
      val existingCustom = macroTileDao.getById(AexDeckDatabase.OBSOLETE_CUSTOM_TILE_ID)
      val existingApps = macroTileDao.getById(AexDeckDatabase.APPS_TILE_ID)
      if (existingCustom != null) {
        macroTileDao.deleteById(AexDeckDatabase.OBSOLETE_CUSTOM_TILE_ID)
        if (existingApps == null) {
          macroTileDao.upsert(
            MacroTileEntity(
              id = AexDeckDatabase.APPS_TILE_ID,
              title = "Apps",
              subtitle = "Launch Ubuntu apps",
              action = AexDeckDatabase.ACTION_OPEN_APPS,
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
            id = AexDeckDatabase.APPS_TILE_ID,
            title = "Apps",
            subtitle = "Launch Ubuntu apps",
            action = AexDeckDatabase.ACTION_OPEN_APPS,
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
    val tileId = AexDeckDatabase.pinnedAppTileId(cleanId)
    val existing = macroTileDao.getById(tileId)
    val position = existing?.position ?: (macroTileDao.maxPosition() + 1)
    macroTileDao.upsert(
      MacroTileEntity(
        id = tileId,
        title = app.name.ifBlank { cleanId },
        subtitle = app.category.displayLabel,
        action = AexDeckDatabase.ACTION_APP_LAUNCH,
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
    val pinned = macroTileDao.getAll().filter { it.action == AexDeckDatabase.ACTION_APP_LAUNCH && it.desktopId.isNotBlank() }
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
      params = AexDeckProtocol.json.encodeToJsonElement(
        AexDeckProtocol.VolumeSetParamsDto(volume.coerceIn(0, 100)),
      ),
    )

  override suspend fun toggleMute(): MacroResult =
    tlsClient.sendMacro(macroId = "volume-toggle-mute", action = "volume_toggle_mute")
}

@Singleton
class MediaRepositoryImpl @Inject constructor(
  private val tlsClient: AexDeckTlsClient,
) : MediaRepository {
  override val mediaState: StateFlow<MediaState> = tlsClient.mediaState

  private val artworkCacheLock = Any()
  private val artworkCache = LinkedHashMap<String, MediaArtwork>(MAX_ARTWORK_CACHE_ENTRIES, 0.75f, true)
  private var artworkCacheBytes: Long = 0L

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
      params = AexDeckProtocol.json.encodeToJsonElement(
        AexDeckProtocol.MediaSeekRelativeParamsDto(offsetUs = offsetUs),
      ),
    )

  override suspend fun selectPlayer(playerId: String): MacroResult =
    tlsClient.sendMacro(
      macroId = "media-select-player",
      action = "media_select_player",
      params = AexDeckProtocol.json.encodeToJsonElement(
        AexDeckProtocol.MediaSelectPlayerParamsDto(playerId = playerId),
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
      params = AexDeckProtocol.json.encodeToJsonElement(
        AexDeckProtocol.MediaGetArtworkParamsDto(artworkId = cleanId),
      ),
    )
    if (!res.success || res.output.isBlank()) return null

    val dto = AexDeckProtocol.parseMediaArtworkJson(res.output) ?: return null
    if (dto.dataBase64.length > MAX_ARTWORK_ENTRY_BYTES * 2) return null
    val bytes = runCatching { Base64.decode(dto.dataBase64) }.getOrNull() ?: return null
    if (bytes.isEmpty() || bytes.size > MAX_ARTWORK_ENTRY_BYTES) return null

    val artwork = MediaArtwork(
      artworkId = dto.artworkId.ifBlank { cleanId },
      mimeType = dto.mimeType.ifBlank { "image/jpeg" },
      bytes = bytes,
    )
    synchronized(artworkCacheLock) {
      val previous = artworkCache.put(cleanId, artwork)
      if (previous != null) {
        artworkCacheBytes -= previous.bytes.size.toLong()
      }
      artworkCacheBytes += bytes.size.toLong()
      while (
        artworkCache.size > MAX_ARTWORK_CACHE_ENTRIES ||
        artworkCacheBytes > MAX_ARTWORK_CACHE_TOTAL_BYTES
      ) {
        val eldestKey = artworkCache.entries.firstOrNull()?.key ?: break
        val removed = artworkCache.remove(eldestKey)
        if (removed != null) {
          artworkCacheBytes -= removed.bytes.size.toLong()
        }
      }
      if (artworkCacheBytes < 0L) {
        artworkCacheBytes = 0L
      }
    }
    return artwork
  }

  private companion object {
    const val MAX_ARTWORK_CACHE_ENTRIES = 24
    const val MAX_ARTWORK_ENTRY_BYTES = 1 * 1024 * 1024
    const val MAX_ARTWORK_CACHE_TOTAL_BYTES = 8L * 1024L * 1024L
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
