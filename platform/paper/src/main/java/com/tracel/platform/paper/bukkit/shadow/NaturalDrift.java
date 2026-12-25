package com.tracel.platform.paper.bukkit.shadow;

import java.util.List;
import java.util.Set;

/**
 * What a world does to itself after it is generated, so that a block that drifted there is not
 * mistaken for one somebody put there.
 *
 * <p>Plants never count.
 */
final class NaturalDrift {
    private static final Set<String> GROUND = Set.of(
            "stone", "granite", "diorite", "andesite", "deepslate", "tuff", "calcite", "dirt", "coarse_dirt",
            "rooted_dirt", "gravel", "clay", "sand", "red_sand", "sandstone", "red_sandstone", "netherrack",
            "blackstone", "basalt", "smooth_basalt", "end_stone", "raw_iron_block", "raw_copper_block",
            "ancient_debris", "moss_block", "dripstone_block", "pointed_dripstone", "packed_ice", "icicle"
    );
    private static final Set<String> WET = Set.of(
            "air", "cave_air", "water", "lava", "bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass"
    );
    private static final Set<String> COOLED = Set.of(
            "obsidian", "cobblestone", "stone", "basalt", "magma_block", "brittle_ice"
    );
    private static final Set<String> COVERS = Set.of(
            "grass_block", "dirt", "mycelium", "podzol", "snow", "snow_block", "ice", "water"
    );
    private static final Set<String> FALLS = Set.of(
            "sand", "red_sand", "gravel", "water"
    );
    private static final Set<String> PLANTS = Set.of(
            "vine", "fern", "large_fern", "short_grass", "tall_grass", "short_dry_grass", "tall_dry_grass",
            "leaf_litter", "moss_carpet", "pink_petals", "wildflowers", "bush", "firefly_bush", "dead_bush",
            "sweet_berry_bush", "sugar_cane", "cactus", "bamboo", "cocoa", "pumpkin", "melon", "lily_pad",
            "glow_lichen", "hanging_roots", "spore_blossom", "cave_vines", "cave_vines_plant", "big_dripleaf",
            "big_dripleaf_stem", "small_dripleaf", "azalea", "flowering_azalea", "dandelion", "poppy", "blue_orchid",
            "allium", "azure_bluet", "oxeye_daisy", "cornflower", "lily_of_the_valley", "sunflower", "lilac",
            "rose_bush", "peony", "snow"
    );
    // Mineshafts are laid around caves, and which won depends on the order too
    private static final Set<String> SHAFT = Set.of(
            "rail", "cobweb", "spawner", "oak_planks", "oak_fence", "dark_oak_planks", "dark_oak_fence", "chain",
            "torch", "wall_torch"
    );
    private static final List<String> PLANT_ENDINGS = List.of(
            "_leaves", "_log", "_wood", "_sapling", "_mushroom", "_tulip", "_mushroom_block"
    );

    private NaturalDrift() { }

    /**
     * Whether a block that generation left as {@code was} and that now is {@code now} most likely
     * got there on its own.
     */
    static boolean isLikely(String was, String now) {
        String a = kindOf(was);
        String b = kindOf(now);
        // A cave cut through anything at all
        if (b.equals("cave_air")) return true;
        if (isOneOf(WET, a, b) || isOneOf(COVERS, a, b) || isOneOf(FALLS, a, b)) return true;
        return hasMovedGround(a, b) || hasCooled(a, b) || hasGrown(a, b) || isShaft(a, b);
    }

    private static boolean hasMovedGround(String a, String b) {
        if (isGround(a)) return isGround(b) || b.equals("water");
        return isGround(b) && (a.equals("cave_air") || a.equals("water"));
    }

    private static boolean hasCooled(String a, String b) {
        return (isFluid(a) || a.equals("cave_air")) && COOLED.contains(b) || isFluid(b) && COOLED.contains(a);
    }

    private static boolean hasGrown(String a, String b) {
        if (isPlant(a)) return isPlant(b) || isGround(b) || WET.contains(b);
        return isPlant(b) && (isGround(a) || a.equals("air") || a.equals("cave_air"));
    }

    private static boolean isShaft(String a, String b) {
        if (SHAFT.contains(a)) return SHAFT.contains(b) || isGround(b);
        return SHAFT.contains(b) && (a.equals("cave_air") || isGround(a));
    }

    private static boolean isOneOf(Set<String> kinds, String a, String b) {
        return kinds.contains(a) && kinds.contains(b);
    }

    private static boolean isGround(String kind) {
        return GROUND.contains(kind) || kind.endsWith("_ore");
    }

    private static boolean isFluid(String kind) {
        return kind.equals("water") || kind.equals("lava");
    }

    private static boolean isPlant(String kind) {
        return PLANTS.contains(kind) || PLANT_ENDINGS.stream().anyMatch(kind::endsWith);
    }

    // minecraft:oak_log[axis=y]
    private static String kindOf(String state) {
        int properties = state.indexOf('[');
        return state.substring(state.indexOf(':') + 1, properties < 0 ? state.length() : properties);
    }
}
