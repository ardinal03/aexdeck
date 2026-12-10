package com.aexdeck.client.data.repository

import android.content.Context
import com.aexdeck.client.data.protocol.AexDeckProtocol
import com.aexdeck.client.data.remote.AexDeckTlsClient
import com.aexdeck.client.di.IoDispatcher
import com.aexdeck.client.domain.model.AppCategory
import com.aexdeck.client.domain.model.AppsCatalogState
import com.aexdeck.client.domain.model.DesktopApp
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.repository.AppsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.encodeToJsonElement
import org.bouncycastle.util.encoders.Base64

@Singleton
class AppsRepositoryImpl @Inject constructor(
  private val tlsClient: AexDeckTlsClient,
  @ApplicationContext private val context: Context,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : AppsRepository {
  private val _appsCatalog = MutableStateFlow(AppsCatalogState())
  override val appsCatalog: StateFlow<AppsCatalogState> = _appsCatalog.asStateFlow()

  private val cacheLock = Any()
  private val diskCacheLock = Any()
  private val fetchAppsMutex = Mutex()
  private val memCache = LinkedHashMap<String, ByteArray>(MAX_MEM_ICON_ENTRIES, 0.75f, true)
  private val negativeCache = LinkedHashSet<String>()
  private val inFlightIcons = HashMap<String, CompletableDeferred<ByteArray?>>()
  // Serialize icon fetches to at most 1 waiting on AexDeckTlsClient.ioMutex so
  // interactive launch / volume / media commands stay responsive.
  private val iconFetchSemaphore = Semaphore(permits = 1)

  private val iconCacheDir: File by lazy {
    File(context.cacheDir, "app_icons").apply { mkdirs() }
  }

  override suspend fun fetchApps(forceRefresh: Boolean): Result<AppsCatalogState> = fetchAppsMutex.withLock {
    val action = if (forceRefresh) "apps_refresh" else "apps_list"
    val res = tlsClient.sendMacro(macroId = action.replace('_', '-'), action = action)
    if (!res.success) {
      return@withLock Result.failure(IllegalStateException(res.error.ifBlank { "Failed to load Ubuntu apps" }))
    }
    val dto = AexDeckProtocol.parseAppsCatalogJson(res.output)
      ?: return@withLock Result.failure(IllegalStateException("Invalid apps catalog response"))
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
    synchronized(cacheLock) {
      negativeCache.clear()
    }
    _appsCatalog.value = state
    return@withLock Result.success(state)
  }

  override suspend fun launchApp(desktopId: String): MacroResult {
    val cleanId = desktopId.trim()
    if (cleanId.isEmpty()) {
      return MacroResult(success = false, error = "Missing application ID")
    }
    return tlsClient.sendMacro(
      macroId = "app-launch-$cleanId",
      action = "app_launch",
      params = AexDeckProtocol.json.encodeToJsonElement(
        AexDeckProtocol.AppLaunchParamsDto(desktopId = cleanId),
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
            params = AexDeckProtocol.json.encodeToJsonElement(
              AexDeckProtocol.AppGetIconParamsDto(iconId = cleanId),
            ),
          )
          if (!res.success) {
            isExplicitlyMissing = isDefinitiveIconMissError(res.error)
            null
          } else if (res.output.isBlank()) {
            isExplicitlyMissing = true
            null
          } else {
            val dto = AexDeckProtocol.parseAppIconJson(res.output)
            val rawBase64 = dto?.dataBase64.orEmpty()
            if (dto == null || rawBase64.isBlank()) {
              isExplicitlyMissing = true
              null
            } else if (rawBase64.length > MAX_DISK_ICON_BYTES * 2L) {
              null
            } else {
              val bytes = runCatching { Base64.decode(rawBase64) }.getOrNull()
              if (bytes == null || bytes.isEmpty()) {
                isExplicitlyMissing = true
                null
              } else if (bytes.size > MAX_DISK_ICON_BYTES) {
                null
              } else {
                bytes
              }
            }
          }
        }

        if (fetched != null && fetched.size <= MAX_DISK_ICON_BYTES) {
          putMemCache(cleanId, fetched)
          withContext(ioDispatcher) {
            synchronized(diskCacheLock) {
              runCatching {
                val out = File(iconCacheDir, "$cleanId.png")
                val tmp = File.createTempFile("$cleanId.", ".tmp", iconCacheDir)
                try {
                  tmp.writeBytes(fetched)
                  if (!tmp.renameTo(out)) {
                    if (out.exists()) {
                      out.delete()
                    }
                    if (!tmp.renameTo(out)) {
                      tmp.delete()
                    }
                  }
                } catch (e: Throwable) {
                  tmp.delete()
                  throw e
                }
                pruneDiskCache()
              }
            }
          }
        } else if (isExplicitlyMissing) {
          synchronized(cacheLock) {
            negativeCache.add(cleanId)
            while (negativeCache.size > MAX_NEGATIVE_CACHE_ENTRIES) {
              val eldest = negativeCache.firstOrNull() ?: break
              negativeCache.remove(eldest)
            }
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
    if (bytes.size > MAX_DISK_ICON_BYTES) return
    synchronized(cacheLock) {
      memCache[iconId] = bytes
      while (memCache.size > MAX_MEM_ICON_ENTRIES) {
        val eldest = memCache.entries.firstOrNull()?.key ?: break
        memCache.remove(eldest)
      }
    }
  }

  private fun pruneDiskCache() {
    val files = iconCacheDir.listFiles()?.filter { it.isFile && it.name.endsWith(".png") } ?: return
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
    const val MAX_NEGATIVE_CACHE_ENTRIES = 256
    const val MAX_DISK_ICON_FILES = 128
    const val MAX_DISK_ICON_BYTES = 128L * 1024L
  }
}
