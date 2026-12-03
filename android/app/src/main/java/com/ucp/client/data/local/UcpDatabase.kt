package com.ucp.client.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "saved_hosts")
data class SavedHostEntity(
  @PrimaryKey val hostKey: String,
  val hostId: String,
  val name: String,
  val address: String,
  val tcpPort: Int,
  val source: String,
  val lastConnectedAtMs: Long,
)

@Entity(tableName = "macro_tiles")
data class MacroTileEntity(
  @PrimaryKey val id: String,
  val title: String,
  val subtitle: String,
  val action: String,
  val iconKey: String,
  val position: Int,
  val enabled: Boolean,
  val desktopId: String = "",
  val iconId: String = "",
)

@Dao
interface SavedHostDao {
  @Query("SELECT * FROM saved_hosts ORDER BY lastConnectedAtMs DESC")
  fun observeAll(): Flow<List<SavedHostEntity>>

  @Query("SELECT * FROM saved_hosts ORDER BY lastConnectedAtMs DESC LIMIT 1")
  suspend fun getMostRecent(): SavedHostEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(host: SavedHostEntity)

  @Query("DELETE FROM saved_hosts WHERE hostKey = :hostKey")
  suspend fun deleteByKey(hostKey: String)
}

@Dao
interface MacroTileDao {
  @Query("SELECT * FROM macro_tiles ORDER BY position ASC")
  fun observeAll(): Flow<List<MacroTileEntity>>

  @Query("SELECT * FROM macro_tiles ORDER BY position ASC")
  suspend fun getAll(): List<MacroTileEntity>

  @Query("SELECT * FROM macro_tiles WHERE id = :id LIMIT 1")
  suspend fun getById(id: String): MacroTileEntity?

  @Query("SELECT COUNT(*) FROM macro_tiles")
  suspend fun count(): Int

  @Query("SELECT COALESCE(MAX(position), -1) FROM macro_tiles")
  suspend fun maxPosition(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(tile: MacroTileEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(tiles: List<MacroTileEntity>)

  @Query("UPDATE macro_tiles SET position = :position WHERE id = :id")
  suspend fun updatePosition(id: String, position: Int)

  @Query("DELETE FROM macro_tiles WHERE id = :id")
  suspend fun deleteById(id: String)

  @Query("DELETE FROM macro_tiles WHERE action = 'app_launch' AND desktopId = :desktopId")
  suspend fun deletePinnedByDesktopId(desktopId: String)

  @Query("UPDATE macro_tiles SET title = :title, subtitle = :subtitle, action = :action, enabled = 1 WHERE id = :id")
  suspend fun activateTile(id: String, title: String, subtitle: String, action: String)

  @Query(
    "UPDATE macro_tiles SET title = :title, subtitle = :subtitle, iconKey = :iconKey, iconId = :iconId " +
      "WHERE action = 'app_launch' AND desktopId = :desktopId",
  )
  suspend fun updatePinnedMetadata(
    desktopId: String,
    title: String,
    subtitle: String,
    iconKey: String,
    iconId: String,
  )

  @Transaction
  suspend fun updateOrder(orderedIds: List<String>) {
    orderedIds.forEachIndexed { index, id ->
      updatePosition(id = id, position = index)
    }
  }
}

@Database(
  entities = [SavedHostEntity::class, MacroTileEntity::class],
  version = 2,
  exportSchema = false,
)
abstract class UcpDatabase : RoomDatabase() {
  abstract fun savedHostDao(): SavedHostDao
  abstract fun macroTileDao(): MacroTileDao

  companion object {
    const val DB_NAME = "ucp_client.db"

    const val OBSOLETE_MEDIA_TILE_ID = "slot-media"
    const val OBSOLETE_CUSTOM_TILE_ID = "slot-custom"
    const val DISPLAY_TILE_ID = "slot-display"
    const val APPS_TILE_ID = "slot-apps"
    const val ACTION_OPEN_DISPLAY = "open_display"
    const val ACTION_OPEN_APPS = "open_apps"
    const val ACTION_APP_LAUNCH = "app_launch"

    fun pinnedAppTileId(desktopId: String): String = "app:$desktopId"

    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE macro_tiles ADD COLUMN desktopId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE macro_tiles ADD COLUMN iconId TEXT NOT NULL DEFAULT ''")
      }
    }

    val DEFAULT_TILES: List<MacroTileEntity> = listOf(
      MacroTileEntity(
        id = "macro-lock-screen",
        title = "Lock Screen",
        subtitle = "Instant Ubuntu lock",
        action = "lock_screen",
        iconKey = "lock",
        position = 0,
        enabled = true,
      ),
      MacroTileEntity(
        id = DISPLAY_TILE_ID,
        title = "Display",
        subtitle = "Brightness & Night Light",
        action = ACTION_OPEN_DISPLAY,
        iconKey = "display",
        position = 1,
        enabled = true,
      ),
      MacroTileEntity(
        id = APPS_TILE_ID,
        title = "Apps",
        subtitle = "Launch Ubuntu apps",
        action = ACTION_OPEN_APPS,
        iconKey = "apps",
        position = 2,
        enabled = true,
      ),
    )
  }
}
