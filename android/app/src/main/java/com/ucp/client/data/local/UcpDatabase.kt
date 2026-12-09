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

@Entity(tableName = "web_links")
data class WebLinkEntity(
  @PrimaryKey val id: String,
  val title: String,
  val url: String,
  val category: String,
  val badgeText: String,
  val badgeColorHex: Long,
  val position: Int,
  val createdAtMs: Long,
)

@Dao
interface SavedHostDao {
  @Query("SELECT * FROM saved_hosts ORDER BY lastConnectedAtMs DESC")
  fun observeAll(): Flow<List<SavedHostEntity>>

  @Query("SELECT * FROM saved_hosts ORDER BY lastConnectedAtMs DESC LIMIT 1")
  suspend fun getMostRecent(): SavedHostEntity?

  @Query("SELECT * FROM saved_hosts WHERE hostKey = :hostKey LIMIT 1")
  suspend fun getByKey(hostKey: String): SavedHostEntity?

  @Query("SELECT COUNT(*) FROM saved_hosts WHERE hostId = :hostId")
  suspend fun countByHostId(hostId: String): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(host: SavedHostEntity)

  @Query("DELETE FROM saved_hosts WHERE hostKey = :hostKey")
  suspend fun deleteByKey(hostKey: String)

  @Query("DELETE FROM saved_hosts WHERE hostId = :hostId AND hostKey != :keepKey")
  suspend fun deleteOtherEndpointsForHostId(hostId: String, keepKey: String)

  @Transaction
  suspend fun upsertAndDeduplicate(host: SavedHostEntity) {
    upsert(host)
    val id = host.hostId.trim()
    if (id.isNotEmpty()) {
      deleteOtherEndpointsForHostId(id, host.hostKey)
    }
  }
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

@Dao
interface WebLinkDao {
  @Query("SELECT * FROM web_links ORDER BY position ASC, createdAtMs ASC")
  fun observeAll(): Flow<List<WebLinkEntity>>

  @Query("SELECT * FROM web_links ORDER BY position ASC, createdAtMs ASC")
  suspend fun getAll(): List<WebLinkEntity>

  @Query("SELECT COUNT(*) FROM web_links")
  suspend fun count(): Int

  @Query("SELECT COALESCE(MAX(position), -1) FROM web_links")
  suspend fun maxPosition(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(link: WebLinkEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(links: List<WebLinkEntity>)

  @Query("DELETE FROM web_links WHERE id = :id")
  suspend fun deleteById(id: String)

  @Query("UPDATE web_links SET position = :position WHERE id = :id")
  suspend fun updatePosition(id: String, position: Int)

  @Transaction
  suspend fun updateOrder(orderedIds: List<String>) {
    orderedIds.forEachIndexed { index, id ->
      updatePosition(id = id, position = index)
    }
  }
}

@Database(
  entities = [SavedHostEntity::class, MacroTileEntity::class, WebLinkEntity::class],
  version = 3,
  exportSchema = true,
)
abstract class UcpDatabase : RoomDatabase() {
  abstract fun savedHostDao(): SavedHostDao
  abstract fun macroTileDao(): MacroTileDao
  abstract fun webLinkDao(): WebLinkDao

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

    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `web_links` (
            `id` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `url` TEXT NOT NULL,
            `category` TEXT NOT NULL,
            `badgeText` TEXT NOT NULL,
            `badgeColorHex` INTEGER NOT NULL,
            `position` INTEGER NOT NULL,
            `createdAtMs` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent(),
        )
      }
    }

    fun presetWebLinks(nowMs: Long = System.currentTimeMillis()): List<WebLinkEntity> = listOf(
      WebLinkEntity(
        id = "preset-youtube",
        title = "YouTube",
        url = "https://www.youtube.com",
        category = "Video",
        badgeText = "YT",
        badgeColorHex = 0xFFFF0000L,
        position = 0,
        createdAtMs = nowMs,
      ),
      WebLinkEntity(
        id = "preset-facebook",
        title = "Facebook",
        url = "https://www.facebook.com",
        category = "Social",
        badgeText = "FB",
        badgeColorHex = 0xFF1877F2L,
        position = 1,
        createdAtMs = nowMs + 1,
      ),
      WebLinkEntity(
        id = "preset-x",
        title = "X",
        url = "https://x.com",
        category = "Social",
        badgeText = "X",
        badgeColorHex = 0xFF111827L,
        position = 2,
        createdAtMs = nowMs + 2,
      ),
      WebLinkEntity(
        id = "preset-instagram",
        title = "Instagram",
        url = "https://www.instagram.com",
        category = "Social",
        badgeText = "IG",
        badgeColorHex = 0xFFE1306CL,
        position = 3,
        createdAtMs = nowMs + 3,
      ),
      WebLinkEntity(
        id = "preset-github",
        title = "GitHub",
        url = "https://github.com",
        category = "Work",
        badgeText = "GH",
        badgeColorHex = 0xFF334155L,
        position = 4,
        createdAtMs = nowMs + 4,
      ),
      WebLinkEntity(
        id = "preset-chatgpt",
        title = "ChatGPT",
        url = "https://chatgpt.com",
        category = "AI",
        badgeText = "CG",
        badgeColorHex = 0xFF10A37FL,
        position = 5,
        createdAtMs = nowMs + 5,
      ),
      WebLinkEntity(
        id = "preset-gemini",
        title = "Gemini",
        url = "https://gemini.google.com",
        category = "AI",
        badgeText = "GM",
        badgeColorHex = 0xFF4285F4L,
        position = 6,
        createdAtMs = nowMs + 6,
      ),
      WebLinkEntity(
        id = "preset-gmail",
        title = "Gmail",
        url = "https://mail.google.com",
        category = "Work",
        badgeText = "ML",
        badgeColorHex = 0xFFEA4335L,
        position = 7,
        createdAtMs = nowMs + 7,
      ),
    )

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
