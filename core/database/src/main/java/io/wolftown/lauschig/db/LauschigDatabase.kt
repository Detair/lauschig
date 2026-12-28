package io.wolftown.lauschig.db

import androidx.room.AutoMigration
import androidx.room.DeleteColumn
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import io.wolftown.lauschig.db.dao.AccountDataDao
import io.wolftown.lauschig.db.dao.AudioFileDao
import io.wolftown.lauschig.db.dao.CatalogDao
import io.wolftown.lauschig.db.dao.ChapterDao
import io.wolftown.lauschig.db.dao.DownloadDao
import io.wolftown.lauschig.db.dao.EpisodeDao
import io.wolftown.lauschig.db.dao.ExternalSeriesDao
import io.wolftown.lauschig.db.dao.ItemDao
import io.wolftown.lauschig.db.dao.LibraryDao
import io.wolftown.lauschig.db.dao.ProgressDao
import io.wolftown.lauschig.db.dao.SessionDao
import io.wolftown.lauschig.db.dao.TitleAudioDao
import io.wolftown.lauschig.db.dao.BookmarkDao
import io.wolftown.lauschig.db.dao.CollectionDao
import io.wolftown.lauschig.db.dao.HistoryDao
import io.wolftown.lauschig.db.dao.QueueDao
import io.wolftown.lauschig.db.dao.LocalLibraryDao
import io.wolftown.lauschig.db.dao.ListeningSessionDao
import io.wolftown.lauschig.db.dao.AchievementSeenDao
import io.wolftown.lauschig.db.dao.ListenLogDao
import io.wolftown.lauschig.db.entities.AudioFileEntity
import io.wolftown.lauschig.db.entities.BookmarkEntity
import io.wolftown.lauschig.db.entities.CollectionEntity
import io.wolftown.lauschig.db.entities.CollectionEntryEntity
import io.wolftown.lauschig.db.entities.HistorySessionEntity
import io.wolftown.lauschig.db.entities.QueueEntity
import io.wolftown.lauschig.db.entities.ChapterEntity
import io.wolftown.lauschig.db.entities.DownloadEntity
import io.wolftown.lauschig.db.entities.EpisodeEntity
import io.wolftown.lauschig.db.entities.ExternalSeriesEntity
import io.wolftown.lauschig.db.entities.ItemEntity
import io.wolftown.lauschig.db.entities.LibraryEntity
import io.wolftown.lauschig.db.entities.LocalSessionEntity
import io.wolftown.lauschig.db.entities.ProgressEntity
import io.wolftown.lauschig.db.entities.TitleAudioEntity
import io.wolftown.lauschig.db.entities.LocalFolderEntity
import io.wolftown.lauschig.db.entities.LocalTitleEntity
import io.wolftown.lauschig.db.entities.ListeningSessionEntity
import io.wolftown.lauschig.db.entities.AchievementSeenEntity
import io.wolftown.lauschig.db.entities.ListenLogEntity
import io.wolftown.lauschig.local.DeviceLibrary

/**
 * Drops columns nothing read, and has the details of every title fetched once more: those stored so far may hold files that
 * are excluded on the server, or file ids it no longer knows. What is stored stays until then, so nothing is missing offline.
 * Device titles have no server to ask; theirs come from the scan.
 */
@DeleteColumn(tableName = "episodes", columnName = "season")
@DeleteColumn(tableName = "episodes", columnName = "episode")
@DeleteColumn(tableName = "local_titles", columnName = "scannedAt")
class To13 : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE items SET detailsLoaded = 0 WHERE serverId != '${DeviceLibrary.SERVER_ID}'")
    }
}

@Database(
    entities = [
        LibraryEntity::class, ItemEntity::class, ChapterEntity::class, AudioFileEntity::class,
        ProgressEntity::class, LocalSessionEntity::class, DownloadEntity::class, EpisodeEntity::class,
        ExternalSeriesEntity::class, TitleAudioEntity::class,
        BookmarkEntity::class, QueueEntity::class, HistorySessionEntity::class, CollectionEntity::class, CollectionEntryEntity::class,
        LocalFolderEntity::class, LocalTitleEntity::class, ListeningSessionEntity::class, AchievementSeenEntity::class,
        ListenLogEntity::class,
    ],
    version = 13,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11), AutoMigration(from = 11, to = 12), AutoMigration(from = 12, to = 13, spec = To13::class)],
)
@TypeConverters(Converters::class)
abstract class LauschigDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun itemDao(): ItemDao
    abstract fun catalogDao(): CatalogDao
    abstract fun chapterDao(): ChapterDao
    abstract fun audioFileDao(): AudioFileDao
    abstract fun progressDao(): ProgressDao
    abstract fun sessionDao(): SessionDao
    abstract fun downloadDao(): DownloadDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun externalSeriesDao(): ExternalSeriesDao
    abstract fun titleAudioDao(): TitleAudioDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun queueDao(): QueueDao
    abstract fun historyDao(): HistoryDao
    abstract fun collectionDao(): CollectionDao
    abstract fun localLibraryDao(): LocalLibraryDao
    abstract fun listeningSessionDao(): ListeningSessionDao
    abstract fun achievementSeenDao(): AchievementSeenDao
    abstract fun accountDataDao(): AccountDataDao
    abstract fun listenLogDao(): ListenLogDao
}
