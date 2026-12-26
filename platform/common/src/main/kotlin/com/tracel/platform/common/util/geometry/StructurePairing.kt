package com.tracel.platform.common.util.geometry

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import java.util.concurrent.ConcurrentHashMap

// The way to the other half, by block data. Empty for what stands alone
private val ways = ConcurrentHashMap<String, String>()

/**
 * @return the other half of the two-block object [shape] is part of, or `null`
 * if it stands alone.
 */
public fun structuralPartnerOf(at: BlockPos, shape: BlockShape): BlockPos? =
    ways.computeIfAbsent(shape.data.value) { wayFrom(it.blockProperties()).orEmpty() }.takeIf { it.isNotEmpty() }?.let(at::towards)

private fun wayFrom(props: Map<String, String>): String? {
    // Stairs and slabs call theirs top and bottom
    when (props["half"]) {
        "upper" -> return "down"
        "lower" -> return "up"
    }
    val facing = props["facing"] ?: return null
    return when {
        props["part"] == "head" -> facing.opposite()
        props["part"] == "foot" -> facing
        props["type"] == "left" -> facing.clockwise()
        props["type"] == "right" -> facing.counterClockwise()
        // Only the head of a piston can be short
        "short" in props -> facing.opposite()
        props["extended"] == "true" -> facing
        else -> null
    }
}

private fun BlockPos.towards(direction: String): BlockPos = when (direction) {
    "north" -> copy(z = z - 1)
    "south" -> copy(z = z + 1)
    "east" -> copy(x = x + 1)
    "west" -> copy(x = x - 1)
    "up" -> copy(y = y + 1)
    "down" -> copy(y = y - 1)
    else -> this
}

private fun String.opposite(): String = when (this) {
    "north" -> "south"
    "south" -> "north"
    "east" -> "west"
    "west" -> "east"
    "up" -> "down"
    "down" -> "up"
    else -> this
}

private fun String.clockwise(): String = when (this) {
    "north" -> "east"
    "east" -> "south"
    "south" -> "west"
    "west" -> "north"
    else -> this
}

private fun String.counterClockwise(): String = when (this) {
    "north" -> "west"
    "west" -> "south"
    "south" -> "east"
    "east" -> "north"
    else -> this
}

private fun String.blockProperties(): Map<String, String> {
    val start = indexOf('[')
    if (start < 0) return emptyMap()
    val end = lastIndexOf(']')
    if (end <= start) return emptyMap()
    return substring(start + 1, end).split(',').mapNotNull { pair ->
        val eq = pair.indexOf('=')
        if (eq < 0) null else pair.substring(0, eq) to pair.substring(eq + 1)
    }.toMap()
}
