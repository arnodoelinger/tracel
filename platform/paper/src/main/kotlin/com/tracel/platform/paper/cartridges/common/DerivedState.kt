package com.tracel.platform.paper.cartridges.common

import com.tracel.platform.paper.bukkit.command.VANILLA_NAMESPACE

import com.tracel.annotations.Unstable

/**
 * Whether two block data strings differ at most in what the game works out from the neighbors:
 * fence sides, stair corners, snow on grass. Anything a hand can set must match.
 */
internal fun sameButDerived(a: String, b: String): Boolean =
    a == b || a.substringBefore('[') == b.substringBefore('[') && chosen(a) == chosen(b)

private val SIDES = setOf("north", "south", "east", "west")

@Unstable
private fun chosen(data: String): Set<String> {
    val name = data.substringBefore('[').removePrefix(VANILLA_NAMESPACE)
    val derived = buildSet {
        add("snowy")
        add("distance")
        if (name.endsWith("_stairs") || name.endsWith("rail")) add("shape")
        if (name.endsWith("_fence") || name.endsWith("_pane") || name.endsWith("_bars") || name == "tripwire") addAll(SIDES)
        if (name.endsWith("_wall")) addAll(SIDES + "up")
        if (name == "redstone_wire") addAll(SIDES + "power")
        if (name == "redstone_lamp") add("lit")
        if (name == "observer") add("powered")
    }
    return data.substringAfter('[', "").removeSuffix("]").split(',')
        .filterTo(HashSet()) { it.isNotEmpty() && it.substringBefore('=') !in derived }
}
