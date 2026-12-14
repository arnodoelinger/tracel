package com.tracel.platform.paper.cartridges.common

internal val COSMETIC_PROPERTIES: Set<String> = setOf(
    "snowy", "age", "moisture", "power", "powered", "lit", "unstable", "triggered",
    "occupied", "berries", "distance", "persistent", "bloom", "can_summon", "shrieking",
    "hatch", "eggs", "dusted", "delay", "locked", "level", "playlist_mode",
)

internal val COPPER_WEATHER_PREFIXES: List<String> = listOf("exposed_", "weathered_", "oxidized_")

/**
 * Ground that turns into other ground by itself.
 */
internal enum class GroundBlock(val id: String) {
    DIRT("dirt"),
    GRASS_BLOCK("grass_block"),
    MYCELIUM("mycelium"),
    PODZOL("podzol"),
    DIRT_PATH("dirt_path"),
    COARSE_DIRT("coarse_dirt"),
    ROOTED_DIRT("rooted_dirt");

    companion {
        val ids: Set<String> = entries.mapTo(HashSet()) { it.id }
    }
}

/**
 * What copper block [name] is.
 */
internal fun copperCore(name: String): String? {
    var s = name
    if (s.startsWith("waxed_")) s = s.removePrefix("waxed_")
    for (prefix in COPPER_WEATHER_PREFIXES) {
        if (s.startsWith(prefix)) s = s.removePrefix(prefix)
    }
    if (s == "copper_block") s = "copper"
    return s.takeIf { ("copper" in it || it == "lightning_rod") && "ore" !in it && it != "raw_copper_block" }
}
