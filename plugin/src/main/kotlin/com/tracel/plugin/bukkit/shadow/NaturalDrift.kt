package com.tracel.plugin.bukkit.shadow

/**
 * What a world does to itself after it is generated, so that a block that drifted there is not
 * mistaken for one somebody put there.
 *
 * Plants never count: which tree grew in a thick forest depends on the order chunks were made, and that order is gone.
 * A pit a player digs is `air`, a cave the generator carves is `cave_air`: nobody places `cave_air`, so a cell that is
 * one now is the generator's, and digging stays visible.
 */
internal object NaturalDrift {
    private val GROUND = setOf(
        "stone", "granite", "diorite", "andesite", "deepslate", "tuff", "calcite", "dirt", "coarse_dirt", "rooted_dirt",
        "gravel", "clay", "sand", "red_sand", "sandstone", "red_sandstone", "netherrack", "blackstone", "basalt",
        "smooth_basalt", "end_stone", "raw_iron_block", "raw_copper_block", "ancient_debris", "moss_block",
        "dripstone_block", "pointed_dripstone",
    )
    private val WET = setOf(
        "air", "cave_air", "water", "lava", "bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass",
    )
    private val COOLED = setOf("obsidian", "cobblestone", "stone", "basalt", "magma_block")
    private val COVERS = setOf("grass_block", "dirt", "mycelium", "podzol", "snow", "snow_block", "ice", "water")
    private val FALLS = setOf("sand", "red_sand", "gravel", "water")
    private val PLANTS = setOf(
        "vine", "fern", "large_fern", "short_grass", "tall_grass", "short_dry_grass", "tall_dry_grass",
        "leaf_litter", "moss_carpet", "pink_petals", "wildflowers", "bush", "firefly_bush", "dead_bush",
        "sweet_berry_bush", "sugar_cane", "cactus", "bamboo", "cocoa", "pumpkin", "melon", "lily_pad", "glow_lichen",
        "hanging_roots", "spore_blossom", "cave_vines", "cave_vines_plant", "big_dripleaf", "big_dripleaf_stem",
        "small_dripleaf", "azalea", "flowering_azalea", "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet",
        "oxeye_daisy", "cornflower", "lily_of_the_valley", "sunflower", "lilac", "rose_bush", "peony", "snow",
    )
    // Mineshafts are laid around caves, and which won depends on the order too
    private val SHAFT = setOf(
        "rail", "cobweb", "spawner", "oak_planks", "oak_fence", "dark_oak_planks", "dark_oak_fence", "chain", "torch",
        "wall_torch",
    )
    private val PLANT_ENDINGS = listOf("_leaves", "_log", "_wood", "_sapling", "_mushroom", "_tulip", "_mushroom_block")

    /** Whether a block that generation left as [was] and that now is [now] most likely got there on its own. */
    fun drifted(was: String, now: String): Boolean {
        val a = kind(was)
        val b = kind(now)
        return (ground(a) && ground(b)) ||
                (a in WET && b in WET) ||
                (fluid(a) && b in COOLED) || (fluid(b) && a in COOLED) ||
                (a in COVERS && b in COVERS) ||
                (a in FALLS && b in FALLS) ||
                (plantOrAir(a) && plantOrAir(b)) ||
                (ground(a) && (b == "cave_air" || b == "water")) || (ground(b) && (a == "cave_air" || a == "water")) ||
                (plant(a) && ground(b)) || (ground(a) && plant(b)) ||
                (plant(a) && b in WET) || (a == "cave_air" && b in COOLED) ||
                (b in SHAFT && (a in SHAFT || a == "cave_air" || ground(a))) || (a in SHAFT && ground(b)) ||
                b == "cave_air"
    }

    private fun kind(data: String): String = data.substringBefore('[').substringAfter(':')

    private fun ground(kind: String): Boolean = kind in GROUND || kind.endsWith("_ore")

    private fun fluid(kind: String): Boolean = kind == "water" || kind == "lava"

    private fun plant(kind: String): Boolean = kind in PLANTS || PLANT_ENDINGS.any(kind::endsWith)

    private fun plantOrAir(kind: String): Boolean = plant(kind) || kind == "air" || kind == "cave_air"
}
