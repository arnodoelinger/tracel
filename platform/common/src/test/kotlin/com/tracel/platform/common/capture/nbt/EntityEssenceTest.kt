package com.tracel.platform.common.capture.nbt

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.*
import java.util.zip.GZIPOutputStream

class EntityEssenceTest {
    private fun <T : Any> some(value: T?): T = value ?: throw AssertionError("expected a value.")

    private fun gzip(plain: ByteArray): ByteArray =
        ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(plain) } }.toByteArray()

    private fun map(vararg fields: Pair<String, Any>) = NbtMap(linkedMapOf(*fields))
    private fun list(vararg items: Any) = NbtList(items.toList())

    private fun attribute(id: String, base: Double, vararg modifiers: String): NbtMap {
        val plain = map("base" to base, "id" to id)
        if (modifiers.isEmpty()) return plain
        return NbtMap(plain + ("modifiers" to NbtList(modifiers.map { map("id" to it, "amount" to 0.03) })))
    }

    private fun zombie(): ByteArray = Nbt.write(
        map(
            "id" to "minecraft:zombie",
            "Health" to 17.5f,
            "CustomName" to "Bob",
            "Pos" to list(1.5, 64.0, 2.5),
            "Motion" to list(0.0, -0.08, 0.0),
            "Rotation" to list(10f, 20f),
            "UUID" to intArrayOf(1, 2, 3, 4),
            "Brain" to map("x" to 1.toByte()),
            "OnGround" to 1.toByte(),
            "attributes" to list(
                attribute("minecraft:movement_speed", 0.23),
                attribute("minecraft:spawn_reinforcements", 0.0117),
                attribute("minecraft:follow_range", 35.0, "minecraft:random_spawn_bonus"),
                attribute("minecraft:max_health", 40.0),
                attribute("minecraft:armor", 2.0, "plugin:armour_charm"),
            ),
            "BukkitValues" to map("other:tag" to "kept"),
            "Strange" to longArrayOf(7, 8),
        ),
    )

    private fun parse(gzipped: ByteArray): NbtMap = some(Nbt.read(gzipped))

    private fun attributes(gzipped: ByteArray): List<NbtMap> = (parse(gzipped)["attributes"] as NbtList).map { it as NbtMap }

    @Test
    fun `slimming cuts weather and keeps what a restore needs`() {
        val slim = some(EntityEssence.slim(zombie()) { id -> if (id == "minecraft:movement_speed") 0.23 else null })
        val names = parse(slim).keys.toList()
        assertEquals(
            listOf("id", "Health", "CustomName", "attributes", "BukkitValues", "Strange"), names,
            "position, motion, rotation, uuid, brain and ground state are gone, all else stays in order.",
        )
        assertArrayEquals(longArrayOf(7, 8), parse(slim)["Strange"] as LongArray)
    }

    private val species = mapOf("minecraft:movement_speed" to 0.23, "minecraft:follow_range" to 35.0)

    @Test
    fun `attributes keep only what is the player's or the plugin's`() {
        val slim = some(EntityEssence.slim(zombie()) { species[it] })
        val ids = attributes(slim).map { it["id"] }
        assertEquals(listOf("minecraft:max_health", "minecraft:armor"), ids)
    }

    @Test
    fun `a species that cannot say its defaults loses no attribute but the dice`() {
        val slim = some(EntityEssence.slim(zombie()) { null })
        val entries = attributes(slim)
        val ids = entries.map { it["id"] }
        assertEquals(listOf("minecraft:movement_speed", "minecraft:follow_range", "minecraft:max_health", "minecraft:armor"), ids)
        assertNull(entries[1]["modifiers"], "the dice modifier went and left no empty list.")
    }

    @Test
    fun `inflating puts back a uuid, a position, a facing and a standstill`() {
        val slim = some(EntityEssence.slim(zombie()) { null })
        val uuid = UUID(0x1122334455667788L, -0x1122334455667788L)
        val back = parse(EntityEssence.inflate(slim, uuid, 3.5, 70.0, -4.5, 90f, -5f))
        assertArrayEquals(intArrayOf(0x11223344, 0x55667788, -0x11223345, -0x55667788), back["UUID"] as IntArray)
        assertEquals(listOf(3.5, 70.0, -4.5), (back["Pos"] as NbtList).toList())
        assertEquals(listOf(90f, -5f), (back["Rotation"] as NbtList).toList())
        assertEquals(listOf(0.0, 0.0, 0.0), (back["Motion"] as NbtList).toList())
        assertEquals("Bob", back["CustomName"])
    }

    @Test
    fun `a blob that was never slimmed comes back as it came`() {
        val full = zombie()
        assertArrayEquals(full, EntityEssence.inflate(full, UUID(1, 2), 9.0, 9.0, 9.0, 1f, 1f))
    }

    @Test
    fun `what is not gzipped nbt is left to the caller`() {
        assertNull(EntityEssence.slim(ByteArray(40)) { null })
        val junk = gzip(byteArrayOf(10, 0, 0, 99, 1, 2, 3))
        assertNull(EntityEssence.slim(junk) { null })
        assertArrayEquals(junk, EntityEssence.inflate(junk, null, 0.0, 0.0, 0.0, 0f, 0f))
    }

    @Test
    fun `slimming makes a blob much smaller`() {
        val full = zombie()
        val slim = some(EntityEssence.slim(full) { null })
        assertTrue(slim.size < full.size)
    }
}
