package io.github.mclarkelauer.ghreleasesync.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import io.github.mclarkelauer.ghreleasesync.domain.model.VersionRetention
import kotlinx.coroutines.flow.Flow
import java.time.Instant

@Entity(
    tableName = "tracked_repos",
    indices = [Index(value = ["source", "owner", "name"], unique = true)],
)
data class TrackedRepoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val owner: String,
    val name: String,
    val assetFilter: String,
    val includePrereleases: Boolean,
    val autoDownload: Boolean,
    val retention: String,
    val lastSeenTag: String?,
    val lastCheckedAtEpochMs: Long?,
)

fun TrackedRepoEntity.toDomain() = TrackedRepo(
    id = id,
    source = SourceType.valueOf(source),
    owner = owner,
    name = name,
    assetFilter = assetFilter,
    includePrereleases = includePrereleases,
    autoDownload = autoDownload,
    retention = VersionRetention.valueOf(retention),
    lastSeenTag = lastSeenTag,
    lastCheckedAt = lastCheckedAtEpochMs?.let(Instant::ofEpochMilli),
)

fun TrackedRepo.toEntity() = TrackedRepoEntity(
    id = id,
    source = source.name,
    owner = owner,
    name = name,
    assetFilter = assetFilter,
    includePrereleases = includePrereleases,
    autoDownload = autoDownload,
    retention = retention.name,
    lastSeenTag = lastSeenTag,
    lastCheckedAtEpochMs = lastCheckedAt?.toEpochMilli(),
)

@Dao
interface TrackedRepoDao {
    @Query("SELECT * FROM tracked_repos ORDER BY owner, name")
    fun observeAll(): Flow<List<TrackedRepoEntity>>

    @Query("SELECT * FROM tracked_repos")
    suspend fun getAll(): List<TrackedRepoEntity>

    @Query("SELECT * FROM tracked_repos WHERE id = :id")
    suspend fun getById(id: Long): TrackedRepoEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(repo: TrackedRepoEntity): Long

    @Update
    suspend fun update(repo: TrackedRepoEntity)

    /** Writes only the result of a release check, so it cannot overwrite settings saved meanwhile. */
    @Query("UPDATE tracked_repos SET lastSeenTag = :lastSeenTag, lastCheckedAtEpochMs = :lastCheckedAtEpochMs WHERE id = :id")
    suspend fun updateCheckResult(id: Long, lastSeenTag: String?, lastCheckedAtEpochMs: Long)

    /** Writes only the user's per-repo settings, so it cannot overwrite a check result saved meanwhile. */
    @Query(
        "UPDATE tracked_repos SET assetFilter = :assetFilter, includePrereleases = :includePrereleases, " +
            "autoDownload = :autoDownload, retention = :retention WHERE id = :id",
    )
    suspend fun updateSettings(
        id: Long,
        assetFilter: String,
        includePrereleases: Boolean,
        autoDownload: Boolean,
        retention: String,
    )

    @Delete
    suspend fun delete(repo: TrackedRepoEntity)
}

@Database(entities = [TrackedRepoEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackedRepoDao(): TrackedRepoDao
}
