package com.ucp.client.data.repository

import com.ucp.client.data.local.UcpDatabase
import com.ucp.client.data.local.WebLinkDao
import com.ucp.client.data.local.WebLinkEntity
import com.ucp.client.data.preferences.AppPreferencesDataSource
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.data.remote.UcpTlsClient
import com.ucp.client.di.IoDispatcher
import com.ucp.client.domain.model.AppPreferences
import com.ucp.client.domain.model.ChromeProfile
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.WebCategory
import com.ucp.client.domain.model.WebLink
import com.ucp.client.domain.model.WebOpenMode
import com.ucp.client.domain.model.WebProfilesCatalog
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.WebLinksRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.encodeToJsonElement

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

  override suspend fun setManualDisconnect(disconnected: Boolean) =
    dataSource.setManualDisconnect(disconnected)

  override suspend fun setKeepScreenAwake(enabled: Boolean) =
    dataSource.setKeepScreenAwake(enabled)

  override suspend fun setKeepScreenAwakeMinBatteryPercent(percent: Int) =
    dataSource.setKeepScreenAwakeMinBatteryPercent(percent)

  override suspend fun setNotificationsEnabled(enabled: Boolean) =
    dataSource.setNotificationsEnabled(enabled)

  override suspend fun setNotificationAppMuted(appName: String, muted: Boolean) =
    dataSource.setNotificationAppMuted(appName, muted)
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
      profiles = dto.profiles.mapNotNull { p ->
        val cleanDir = p.profileDir.trim()
        if (cleanDir.isEmpty()) return@mapNotNull null
        ChromeProfile(
          profileDir = cleanDir,
          name = p.name.trim().ifBlank { cleanDir },
          gaiaName = p.gaiaName,
          userName = p.userName,
          isLastUsed = p.isLastUsed,
        )
      }.distinctBy { it.profileDir },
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
