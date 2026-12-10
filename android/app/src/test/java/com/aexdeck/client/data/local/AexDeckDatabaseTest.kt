package com.aexdeck.client.data.local

import org.junit.Assert.assertEquals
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
}
