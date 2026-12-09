package com.ucp.client.di

import com.ucp.client.data.notifications.AndroidDesktopNotificationPoster
import com.ucp.client.data.notifications.DesktopNotificationPoster
import com.ucp.client.data.notifications.NotificationMirrorRepositoryImpl
import com.ucp.client.data.repository.AppsRepositoryImpl
import com.ucp.client.data.repository.AudioRepositoryImpl
import com.ucp.client.data.repository.BatteryRepositoryImpl
import com.ucp.client.data.repository.ConnectionRepositoryImpl
import com.ucp.client.data.repository.DiscoveryRepositoryImpl
import com.ucp.client.data.repository.DisplayRepositoryImpl
import com.ucp.client.data.repository.MacroRepositoryImpl
import com.ucp.client.data.repository.MediaRepositoryImpl
import com.ucp.client.data.repository.PowerRepositoryImpl
import com.ucp.client.data.repository.PreferencesRepositoryImpl
import com.ucp.client.data.repository.SavedHostRepositoryImpl
import com.ucp.client.data.repository.WebLinksRepositoryImpl
import com.ucp.client.domain.repository.AppsRepository
import com.ucp.client.domain.repository.AudioRepository
import com.ucp.client.domain.repository.BatteryRepository
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
import com.ucp.client.domain.repository.DisplayRepository
import com.ucp.client.domain.repository.MacroRepository
import com.ucp.client.domain.repository.MediaRepository
import com.ucp.client.domain.repository.NotificationMirrorRepository
import com.ucp.client.domain.repository.PowerRepository
import com.ucp.client.domain.repository.PreferencesRepository
import com.ucp.client.domain.repository.SavedHostRepository
import com.ucp.client.domain.repository.WebLinksRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {
  @Binds
  @Singleton
  abstract fun bindDiscoveryRepository(impl: DiscoveryRepositoryImpl): DiscoveryRepository

  @Binds
  @Singleton
  abstract fun bindConnectionRepository(impl: ConnectionRepositoryImpl): ConnectionRepository

  @Binds
  @Singleton
  abstract fun bindMacroRepository(impl: MacroRepositoryImpl): MacroRepository

  @Binds
  @Singleton
  abstract fun bindMediaRepository(impl: MediaRepositoryImpl): MediaRepository

  @Binds
  @Singleton
  abstract fun bindDisplayRepository(impl: DisplayRepositoryImpl): DisplayRepository

  @Binds
  @Singleton
  abstract fun bindBatteryRepository(impl: BatteryRepositoryImpl): BatteryRepository

  @Binds
  @Singleton
  abstract fun bindPowerRepository(impl: PowerRepositoryImpl): PowerRepository

  @Binds
  @Singleton
  abstract fun bindAppsRepository(impl: AppsRepositoryImpl): AppsRepository

  @Binds
  @Singleton
  abstract fun bindAudioRepository(impl: AudioRepositoryImpl): AudioRepository

  @Binds
  @Singleton
  abstract fun bindPreferencesRepository(impl: PreferencesRepositoryImpl): PreferencesRepository

  @Binds
  @Singleton
  abstract fun bindSavedHostRepository(impl: SavedHostRepositoryImpl): SavedHostRepository

  @Binds
  @Singleton
  abstract fun bindWebLinksRepository(impl: WebLinksRepositoryImpl): WebLinksRepository

  @Binds
  @Singleton
  abstract fun bindDesktopNotificationPoster(impl: AndroidDesktopNotificationPoster): DesktopNotificationPoster

  @Binds
  @Singleton
  abstract fun bindNotificationMirrorRepository(impl: NotificationMirrorRepositoryImpl): NotificationMirrorRepository
}
