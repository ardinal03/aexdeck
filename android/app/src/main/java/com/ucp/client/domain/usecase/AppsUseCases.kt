package com.ucp.client.domain.usecase

import com.ucp.client.domain.model.AppsCatalogState
import com.ucp.client.domain.model.DesktopApp
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.repository.AppsRepository
import com.ucp.client.domain.repository.MacroRepository
import javax.inject.Inject

class GetAppsUseCase @Inject constructor(
  private val appsRepository: AppsRepository,
  private val macroRepository: MacroRepository,
) {
  suspend operator fun invoke(): Result<AppsCatalogState> {
    val result = appsRepository.fetchApps(forceRefresh = false)
    result.getOrNull()?.let { catalog ->
      if (catalog.apps.isNotEmpty()) {
        macroRepository.syncPinnedAppMetadata(catalog.apps)
      }
    }
    return result
  }
}

class RefreshAppsUseCase @Inject constructor(
  private val appsRepository: AppsRepository,
  private val macroRepository: MacroRepository,
) {
  suspend operator fun invoke(): Result<AppsCatalogState> {
    val result = appsRepository.fetchApps(forceRefresh = true)
    result.getOrNull()?.let { catalog ->
      if (catalog.apps.isNotEmpty()) {
        macroRepository.syncPinnedAppMetadata(catalog.apps)
      }
    }
    return result
  }
}

class LaunchAppUseCase @Inject constructor(
  private val appsRepository: AppsRepository,
) {
  suspend operator fun invoke(desktopId: String): MacroResult =
    appsRepository.launchApp(desktopId)
}

class GetAppIconUseCase @Inject constructor(
  private val appsRepository: AppsRepository,
) {
  suspend operator fun invoke(iconId: String): ByteArray? =
    appsRepository.getAppIcon(iconId)
}

class PinAppTileUseCase @Inject constructor(
  private val macroRepository: MacroRepository,
) {
  suspend operator fun invoke(app: DesktopApp) =
    macroRepository.pinAppTile(app)
}

class UnpinAppTileUseCase @Inject constructor(
  private val macroRepository: MacroRepository,
) {
  suspend operator fun invoke(desktopId: String) =
    macroRepository.unpinAppTile(desktopId)
}
