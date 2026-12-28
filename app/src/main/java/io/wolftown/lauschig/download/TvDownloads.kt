package io.wolftown.lauschig.download

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.wolftown.lauschig.db.dao.DownloadDao
import io.wolftown.lauschig.device.isTelevision
import io.wolftown.lauschig.diagnostics.Log
import javax.inject.Inject

/**
 * A television plays from the server only: it is short of space and has no page that shows or deletes downloads. Versions up
 * to 0.9 loaded every title that was played all the same. Those go at the start of the app; the listening progress, also
 * what has not reached the server yet, is kept elsewhere and stays. Without downloads this does nothing.
 */
class TvDownloads(
    private val isTelevision: () -> Boolean,
    private val rows: DownloadDao,
    private val manager: DownloadManager,
) {
    @Inject constructor(@ApplicationContext context: Context, rows: DownloadDao, manager: DownloadManager) :
        this(context::isTelevision, rows, manager)

    suspend fun removeAll() {
        if (!isTelevision()) return
        var removed = 0
        for (serverId in rows.serverIds()) {
            for (key in rows.keys(serverId)) {
                manager.cancel(serverId, key, deleteFiles = true)
                removed++
            }
        }
        if (removed > 0) Log.i("TvDownloads", "removed $removed downloads from this television")
    }
}
