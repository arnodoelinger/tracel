package com.tracel.engine.item

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.creativeGains
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CreativeGainsTest {
    private val book = ItemKey("minecraft:writable_book")
    private val disc = ItemKey("minecraft:music_disc_cat")
    private val apple = ItemKey("minecraft:apple")

    @Test
    fun `only what came in counts, not what was already there`() {
        val gains = creativeGains(before = mapOf(apple to 2L), after = mapOf(apple to 2L, disc to 1L))

        assertEquals(mapOf(disc to 1L), gains)
    }

    @Test
    fun `a swap gave something back and is no creative gain`() {
        assertTrue(creativeGains(before = mapOf(apple to 1L), after = mapOf(book to 1L)).isEmpty())
    }
}
