package io.wolftown.lauschig.history

import io.wolftown.lauschig.absapi.me.MeApi
import io.wolftown.lauschig.db.LauschigDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** A [LogbookRepository] on [this] database; offline unless [api] says otherwise, no covers. */
fun LauschigDatabase.logbookRepository(api: (serverId: String) -> Flow<MeApi?> = { flowOf(null) }) = LogbookRepository(
    api, historyDao(), sessionDao(), listeningSessionDao(), listenLogDao(), itemDao(), episodeDao(), chapterDao(),
    io = Dispatchers.Unconfined,
)
