package com.aexdeck.client.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import com.aexdeck.client.domain.model.MacroTile
import io.mockk.mockk
import io.mockk.verifyOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AexDeckDatabaseTest {

  @Test
  fun `database name uses clean aexdeck identifier`() {
    assertEquals("aexdeck_client.db", AexDeckDatabase.DB_NAME)
  }

  @Test
  fun `default tiles and preset web links have unique ids and contiguous positions`() {
    val tiles = AexDeckDatabase.DEFAULT_TILES
    assertEquals(tiles.size, tiles.map { it.id }.toSet().size)
    assertEquals(tiles.indices.toList(), tiles.map { it.position })

    val presets = AexDeckDatabase.presetWebLinks(nowMs = 1_700_000_000_000L)
    assertEquals(8, presets.size)
    assertEquals(presets.size, presets.map { it.id }.toSet().size)
    assertEquals(presets.indices.toList(), presets.map { it.position })
    assertTrue(presets.all { it.url.startsWith("https://") })
  }

  @Test
  fun `migration 1 to 2 adds all extension tile columns non-destructively`() {
    val migration = AexDeckDatabase.MIGRATION_1_2
    assertEquals(1, migration.startVersion)
    assertEquals(2, migration.endVersion)

    val db = mockk<SupportSQLiteDatabase>(relaxed = true)
    migration.migrate(db)

    verifyOrder {
      db.execSQL("ALTER TABLE macro_tiles ADD COLUMN extensionId TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE macro_tiles ADD COLUMN paramsJson TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE macro_tiles ADD COLUMN stateVar TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE macro_tiles ADD COLUMN badgeVar TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE macro_tiles ADD COLUMN accentKey TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE macro_tiles ADD COLUMN requireConfirm INTEGER NOT NULL DEFAULT 0")
      db.execSQL("ALTER TABLE macro_tiles ADD COLUMN confirmTitle TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE macro_tiles ADD COLUMN confirmBody TEXT NOT NULL DEFAULT ''")
    }
  }

  @Test
  fun `macro tile entity and domain preserve extension tile fields and classification`() {
    val entity = MacroTileEntity(
      id = AexDeckDatabase.pinnedExtensionTileId("pomodoro", "pomo_toggle", "abc12345"),
      title = "Focus 25m",
      subtitle = "Toggle Pomodoro",
      action = "pomo_toggle",
      iconKey = "timer",
      position = 3,
      enabled = true,
      iconId = "ext-0123456789abcdef",
      extensionId = "pomodoro",
      paramsJson = """{"minutes":25}""",
      stateVar = "running",
      badgeVar = "remaining",
      accentKey = "emerald",
      requireConfirm = true,
      confirmTitle = "Start?",
      confirmBody = "Start 25m session",
    )
    assertEquals("ext:pomodoro:pomo_toggle:abc12345", entity.id)
    assertEquals("pomodoro", entity.extensionId)
    assertEquals("""{"minutes":25}""", entity.paramsJson)
    assertTrue(entity.requireConfirm)

    val domain = MacroTile(
      id = entity.id,
      title = entity.title,
      subtitle = entity.subtitle,
      action = entity.action,
      iconKey = entity.iconKey,
      position = entity.position,
      enabled = entity.enabled,
      desktopId = entity.desktopId,
      iconId = entity.iconId,
      extensionId = entity.extensionId,
      paramsJson = entity.paramsJson,
      stateVar = entity.stateVar,
      badgeVar = entity.badgeVar,
      accentKey = entity.accentKey,
      requireConfirm = entity.requireConfirm,
      confirmTitle = entity.confirmTitle,
      confirmBody = entity.confirmBody,
    )
    assertFalse(domain.isPinnedApp)
    assertTrue(domain.isPinnedExtension)
    assertTrue(domain.isDeckTile)
  }
}
