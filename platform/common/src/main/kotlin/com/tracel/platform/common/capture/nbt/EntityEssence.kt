package com.tracel.platform.common.capture.nbt

import java.util.*

/**
 * What of a mob's `NBT` is worth keeping.
 */
public object EntityEssence {
    private val VOLATILE = setOf(
        "Pos", "Rotation", "Motion", "UUID", "WorldUUIDMost", "WorldUUIDLeast",
        "Paper.Origin", "Paper.OriginWorld", "Spigot.ticksLived", "Bukkit.Aware", "Bukkit.updateLevel",
        "Brain", "last_hurt_by_mob", "last_hurt_by_player", "ticks_since_last_hurt_by_mob", "HurtTime", "HurtByTimestamp",
        "DeathTime", "Fire", "Air", "fall_distance", "OnGround", "PortalCooldown", "FallFlying", "InWaterTime",
        "FreezingTime", "TicksFrozen", "current_impulse_context_reset_grace_time", "AbsorptionAmount",
    )

    private const val SPAWN_DICE = "minecraft:random_spawn_bonus"
    private const val REINFORCEMENT_DICE = "minecraft:spawn_reinforcements"

    /**
     * [gzipped] without what changes by itself and what the species has anyway,
     * going by [defaultOf] an attribute. `null` when it is not `NBT`.
     */
    public fun slim(gzipped: ByteArray, defaultOf: (String) -> Double?): ByteArray? {
        val kept = LinkedHashMap(Nbt.read(gzipped) ?: return null)
        kept.keys -= VOLATILE
        (kept["attributes"] as? NbtList)?.let { attributes ->
            val own = attributes.mapNotNull { if (it is NbtMap) trimmed(it, defaultOf) else it }
            if (own.isEmpty()) kept -= "attributes" else kept["attributes"] = NbtList(own)
        }
        return Nbt.write(kept)
    }

    /**
     * [gzipped] with the identity and place [slim] took off, where it has none.
     */
    public fun inflate(gzipped: ByteArray, uuid: UUID?, x: Double, y: Double, z: Double, yaw: Float, pitch: Float): ByteArray {
        val root = Nbt.read(gzipped) ?: return gzipped
        val whole = LinkedHashMap(root)
        if (uuid != null) whole.putIfAbsent("UUID", uuid.toInts())
        whole.putIfAbsent("Pos", NbtList(listOf(x, y, z)))
        whole.putIfAbsent("Rotation", NbtList(listOf(yaw, pitch)))
        whole.putIfAbsent("Motion", NbtList(listOf(0.0, 0.0, 0.0)))
        return if (whole.size == root.size) gzipped else Nbt.write(whole)
    }

    /**
     * The name a name tag gave, as plain text.
     */
    public fun customName(gzipped: ByteArray): String? = Nbt.read(gzipped)?.get("CustomName")?.let(::plain)

    private fun plain(component: Any): String = when (component) {
        is String -> component
        is NbtList -> component.joinToString("", transform = ::plain)
        // A list of both strings and compounds keeps its strings under an empty name
        is NbtMap -> listOfNotNull(component["text"] ?: component[""], component["extra"]).joinToString("", transform = ::plain)
        else -> ""
    }

    private fun trimmed(attribute: NbtMap, defaultOf: (String) -> Double?): NbtMap? {
        val id = attribute["id"] as? String
        if (id == REINFORCEMENT_DICE) return null
        val modifiers = (attribute["modifiers"] as? NbtList).orEmpty().filterNot { it is NbtMap && it["id"] == SPAWN_DICE }
        if (modifiers.isNotEmpty()) return NbtMap(attribute + ("modifiers" to NbtList(modifiers)))
        val base = attribute["base"] as? Double
        if (id != null && base != null && base == defaultOf(id)) return null
        return NbtMap(attribute - "modifiers")
    }

    private fun UUID.toInts() = intArrayOf(
        (mostSignificantBits ushr 32).toInt(), mostSignificantBits.toInt(),
        (leastSignificantBits ushr 32).toInt(), leastSignificantBits.toInt(),
    )
}
