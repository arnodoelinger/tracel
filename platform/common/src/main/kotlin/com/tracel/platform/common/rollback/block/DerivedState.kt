package com.tracel.platform.common.rollback.block


import java.util.concurrent.ConcurrentHashMap

private const val VANILLA = "minecraft:"

private val resting = ConcurrentHashMap<String, String>()
private val PULSING = setOf("tripwire", "tripwire_hook", "detector_rail", "observer", "lectern", "lightning_rod")
private val SIDES = setOf("north", "south", "east", "west")

/**
 * Whether two block data strings differ at most in what the game works out from the neighbors:
 * fence sides, stair corners, snow on grass, the age of a fire.
 *
 * Anything a hand can set must match.
 */
public fun sameButDerived(a: String, b: String): Boolean =
    a == b || a.substringBefore('[') == b.substringBefore('[') && chosen(a) == chosen(b)

/**
 * [data] as it is once nobody presses, steps on or hits it.
 */
public fun atRest(data: String): String = resting.getOrPut(data) { rest(data) }

/**
 * Whether only a hand, a foot or a hit switches this: a lever, a button, a plate.
 *
 * Redstone never does.
 */
internal fun isTouched(data: String): Boolean =
    data.blockName.removePrefix(VANILLA).let { it == "lever" || momentary(it).isNotEmpty() }


private fun rest(data: String): String {
    var rested = data
    for ([property, rest] in momentary(data.blockName.removePrefix(VANILLA))) {
        rested = rested.replace(Regex("""(?<=[\[,])$property=\w+"""), "$property=$rest")
    }
    return rested
}

private fun momentary(name: String): Map<String, String> = when {
    name.endsWith("_weighted_pressure_plate") || name == "target" -> mapOf("power" to "0")
    name.endsWith("_button") || name.endsWith("_pressure_plate") || name in PULSING -> mapOf("powered" to "false")
    name.endsWith("sculk_sensor") -> mapOf("power" to "0", "sculk_sensor_phase" to "inactive")
    else -> emptyMap()
}

private fun chosen(data: String): Set<String> {
    val name = data.blockName.removePrefix(VANILLA)
    val derived = buildSet {
        add("snowy")
        add("distance")
        if (name.endsWith("_stairs") || name.endsWith("rail")) add("shape")
        if (name.endsWith("_fence") || name.endsWith("_pane") || name.endsWith("_bars") || name == "tripwire") addAll(SIDES)
        if (name.endsWith("_wall")) addAll(SIDES + "up")
        if (name == "redstone_wire") addAll(SIDES + "power")
        if (name == "redstone_lamp") add("lit")
        if (name == "fire") addAll(SIDES + "up" + "age")
        addAll(momentary(name).keys)
    }
    return data.substringAfter('[', "").removeSuffix("]").split(',')
        .filterTo(HashSet()) { it.isNotEmpty() && it.substringBefore('=') !in derived }
}
