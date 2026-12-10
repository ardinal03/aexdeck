package com.aexdeck.client

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import javax.inject.Provider
import timber.log.Timber

@HiltAndroidApp
class AexDeckApplication : Application(), ImageLoaderFactory {

  @Inject lateinit var imageLoaderProvider: Provider<ImageLoader>

  override fun onCreate() {
    super.onCreate()
    if (BuildConfig.DEBUG) {
      Timber.plant(Timber.DebugTree())
    }
  }

  override fun newImageLoader(): ImageLoader = imageLoaderProvider.get()
}
