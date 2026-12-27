package io.wolftown.lauschig.connection

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ConnectionModule {
    @Binds abstract fun networkInfo(impl: AndroidNetworkInfo): NetworkInfo
    @Binds abstract fun probe(impl: OkHttpReachabilityProbe): ReachabilityProbe
}

/** On its own, so that a test can replace the network and keep the permission check. */
@Module
@InstallIn(SingletonComponent::class)
abstract class LocalNetworkModule {
    @Binds abstract fun localNetworkPermission(impl: AndroidLocalNetworkPermission): LocalNetworkPermission

    companion object {
        @Provides @Singleton
        fun localAddressRule(network: NetworkInfo, permission: LocalNetworkPermission) =
            LocalAddressRule(network, permission, lookup = { withContext(Dispatchers.IO) { InetAddress.getAllByName(it).toList() } })
    }
}
