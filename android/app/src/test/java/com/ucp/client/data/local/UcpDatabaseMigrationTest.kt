package com.ucp.client.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UcpDatabaseMigrationTest {

  @Test
  fun `migration 1 to 2 adds desktopId and iconId columns to macro_tiles`() {
    val executedSql = mutableListOf<String>()
    val db = mockk<SupportSQLiteDatabase>(relaxed = true)
    val sqlSlot = slot<String>()
    every { db.execSQL(capture(sqlSlot)) } answers {
      executedSql += sqlSlot.captured
    }

    assertEquals(1, UcpDatabase.MIGRATION_1_2.startVersion)
    assertEquals(2, UcpDatabase.MIGRATION_1_2.endVersion)

    UcpDatabase.MIGRATION_1_2.migrate(db)

    assertEquals(2, executedSql.size)
    assertTrue(executedSql[0].contains("ALTER TABLE macro_tiles ADD COLUMN desktopId TEXT NOT NULL DEFAULT ''"))
    assertTrue(executedSql[1].contains("ALTER TABLE macro_tiles ADD COLUMN iconId TEXT NOT NULL DEFAULT ''"))
  }

  @Test
  fun `migration 2 to 3 creates web_links table with expected columns`() {
    val executedSql = mutableListOf<String>()
    val db = mockk<SupportSQLiteDatabase>(relaxed = true)
    val sqlSlot = slot<String>()
    every { db.execSQL(capture(sqlSlot)) } answers {
      executedSql += sqlSlot.captured
    }

    assertEquals(2, UcpDatabase.MIGRATION_2_3.startVersion)
    assertEquals(3, UcpDatabase.MIGRATION_2_3.endVersion)

    UcpDatabase.MIGRATION_2_3.migrate(db)

    verify(exactly = 1) { db.execSQL(any<String>()) }
    val ddl = executedSql.single()
    assertTrue(ddl.contains("CREATE TABLE IF NOT EXISTS `web_links`"))
    listOf("`id`", "`title`", "`url`", "`category`", "`badgeText`", "`badgeColorHex`", "`position`", "`createdAtMs`")
      .forEach { col ->
        assertTrue("Missing column $col in MIGRATION_2_3 DDL", ddl.contains(col))
      }
  }

  @Test
  fun `default tiles and preset web links have unique ids and contiguous positions`() {
    val tiles = UcpDatabase.DEFAULT_TILES
    assertEquals(tiles.size, tiles.map { it.id }.toSet().size)
    assertEquals(tiles.indices.toList(), tiles.map { it.position })

    val presets = UcpDatabase.presetWebLinks(nowMs = 1_700_000_000_000L)
    assertEquals(8, presets.size)
    assertEquals(presets.size, presets.map { it.id }.toSet().size)
    assertEquals(presets.indices.toList(), presets.map { it.position })
    assertTrue(presets.all { it.url.startsWith("https://") })
  }
}
