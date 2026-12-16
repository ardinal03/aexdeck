package com.aexdeck.client.di

import com.aexdeck.client.data.notifications.AndroidDesktopNotificationPoster
import com.aexdeck.client.data.notifications.DesktopNotificationPoster
import com.aexdeck.client.data.notifications.NotificationMirrorRepositoryImpl
import com.aexdeck.client.data.repository.AppsRepositoryImpl
import com.aexdeck.client.data.repository.AudioRepositoryImpl
import com.aexdeck.client.data.repository.BatteryRepositoryImpl
import com.aexdeck.client.data.repository.ConnectionRepositoryImpl
import com.aexdeck.client.data.repository.DiscoveryRepositoryImpl
import com.aexdeck.client.data.repository.DisplayRepositoryImpl
import com.aexdeck.client.data.repository.MacroRepositoryImpl
import com.aexdeck.client.data.repository.MediaRepositoryImpl
import com.aexdeck.client.data.repository.PowerRepositoryImpl
import com.aexdeck.client.data.repository.PreferencesRepositoryImpl
import com.aexdeck.client.data.repository.SavedHostRepositoryImpl
import com.aexdeck.client.data.repository.WebLinksRepositoryImpl
import com.aexdeck.client.data.repository.WindowsRepositoryImpl
import com.aexdeck.client.domain.repository.AppsRepository
import com.aexdeck.client.domain.repository.AudioRepository
import com.aexdeck.client.domain.repository.BatteryRepository
import com.aexdeck.client.domain.repository.ConnectionRepository
import com.aexdeck.client.domain.repository.DiscoveryRepository
import com.aexdeck.client.domain.repository.DisplayRepository
import com.aexdeck.client.domain.repository.MacroRepository
import com.aexdeck.client.domain.repository.MediaRepository
import com.aexdeck.client.domain.repository.NotificationMirrorRepository
import com.aexdeck.client.domain.repository.PowerRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import com.aexdeck.client.domain.repository.SavedHostRepository
import com.aexdeck.client.domain.repository.WebLinksRepository
import com.aexdeck.client.domain.repository.WindowsRepository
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

  @Binds
  @Singleton
  abstract fun bindWindowsRepository(impl: WindowsRepositoryImpl): WindowsRepository
}
