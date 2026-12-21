package com.aexdeck.client.di

import android.content.Context
import androidx.room.Room
import coil.ImageLoader
import com.aexdeck.client.data.local.MacroTileDao
import com.aexdeck.client.data.local.SavedHostDao
import com.aexdeck.client.data.local.AexDeckDatabase
import com.aexdeck.client.data.local.WebLinkDao
import com.aexdeck.client.data.protocol.AexDeckProtocol
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DefaultDispatcher

@Module
@InstallIn(SingletonComponent::class)
object DispatchersModule {
  @Provides
  @IoDispatcher
  fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

  @Provides
  @DefaultDispatcher
  fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default
}

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
  @Provides
  @Singleton
  fun provideAexDeckDatabase(@ApplicationContext context: Context): AexDeckDatabase =
    Room.databaseBuilder(context, AexDeckDatabase::class.java, AexDeckDatabase.DB_NAME)
      .addMigrations(AexDeckDatabase.MIGRATION_1_2)
      .fallbackToDestructiveMigrationOnDowngrade()
      .build()

  @Provides
  fun provideSavedHostDao(db: AexDeckDatabase): SavedHostDao = db.savedHostDao()

  @Provides
  fun provideMacroTileDao(db: AexDeckDatabase): MacroTileDao = db.macroTileDao()

  @Provides
  fun provideWebLinkDao(db: AexDeckDatabase): WebLinkDao = db.webLinkDao()
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
  @Provides
  @Singleton
  fun provideJson(): Json = AexDeckProtocol.json

  @Provides
  @Singleton
  fun provideOkHttpClient(): OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .writeTimeout(10, TimeUnit.SECONDS)
      .build()

  @Provides
  @Singleton
  fun provideImageLoader(
    @ApplicationContext context: Context,
    okHttpClient: OkHttpClient,
  ): ImageLoader = ImageLoader.Builder(context)
    .okHttpClient(okHttpClient)
    .crossfade(true)
    .build()
}
