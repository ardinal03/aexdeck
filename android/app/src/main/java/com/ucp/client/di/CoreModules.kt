package com.ucp.client.di

import android.content.Context
import androidx.room.Room
import coil.ImageLoader
import com.ucp.client.BuildConfig
import com.ucp.client.data.local.MacroTileDao
import com.ucp.client.data.local.SavedHostDao
import com.ucp.client.data.local.UcpDatabase
import com.ucp.client.data.local.WebLinkDao
import com.ucp.client.data.protocol.UcpProtocol
import com.ucp.client.data.remote.UcpHostApi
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import timber.log.Timber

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
  fun provideUcpDatabase(@ApplicationContext context: Context): UcpDatabase =
    Room.databaseBuilder(context, UcpDatabase::class.java, UcpDatabase.DB_NAME)
      .addMigrations(UcpDatabase.MIGRATION_1_2, UcpDatabase.MIGRATION_2_3)
      .fallbackToDestructiveMigration()
      .build()

  @Provides
  fun provideSavedHostDao(db: UcpDatabase): SavedHostDao = db.savedHostDao()

  @Provides
  fun provideMacroTileDao(db: UcpDatabase): MacroTileDao = db.macroTileDao()

  @Provides
  fun provideWebLinkDao(db: UcpDatabase): WebLinkDao = db.webLinkDao()
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
  @Provides
  @Singleton
  fun provideJson(): Json = UcpProtocol.json

  @Provides
  @Singleton
  fun provideOkHttpClient(): OkHttpClient {
    val builder = OkHttpClient.Builder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .writeTimeout(10, TimeUnit.SECONDS)

    if (BuildConfig.DEBUG) {
      val logger = HttpLoggingInterceptor { message -> Timber.tag("OkHttp").d(message) }
      logger.level = HttpLoggingInterceptor.Level.BASIC
      builder.addInterceptor(logger)
    }
    return builder.build()
  }

  @Provides
  @Singleton
  fun provideRetrofit(okHttpClient: OkHttpClient, json: Json): Retrofit =
    Retrofit.Builder()
      .baseUrl("https://localhost/")
      .client(okHttpClient)
      .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
      .build()

  @Provides
  @Singleton
  fun provideUcpHostApi(retrofit: Retrofit): UcpHostApi =
    retrofit.create(UcpHostApi::class.java)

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
