package com.ucp.client.di

import com.ucp.client.data.repository.ConnectionRepositoryImpl
import com.ucp.client.data.repository.DiscoveryRepositoryImpl
import com.ucp.client.domain.repository.ConnectionRepository
import com.ucp.client.domain.repository.DiscoveryRepository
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
}
