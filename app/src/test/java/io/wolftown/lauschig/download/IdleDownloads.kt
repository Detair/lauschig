package io.wolftown.lauschig.download

import androidx.work.NetworkType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Downloads that never start and are never there. A test overrides only what it records. */
open class IdleDownloads : DownloadManager {
    override suspend fun enqueue(serverId: String, itemId: String, network: NetworkType?) {}
    override suspend fun cancel(serverId: String, itemId: String, deleteFiles: Boolean) {}
    override fun observe(serverId: String, itemId: String): Flow<DownloadProgress?> = flowOf(null)
}
