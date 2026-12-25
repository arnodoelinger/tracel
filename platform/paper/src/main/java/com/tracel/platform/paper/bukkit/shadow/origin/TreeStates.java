package com.tracel.platform.paper.bukkit.shadow.origin;

import com.tracel.platform.paper.bukkit.item.GameMaterialKt;
import com.tracel.platform.paper.cartridges.nature.TreeBlocksKt;
import org.bukkit.Material;
import org.bukkit.Tag;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a block state, given by name, has to do with trees.
 */
final class TreeStates {
    private static final Set<Material> GROUND =
            EnumSet.of(Material.DIRT, Material.GRASS_BLOCK, Material.PODZOL, Material.MYCELIUM);
    private static final Set<Material> MUSHROOM =
            EnumSet.of(Material.MUSHROOM_STEM, Material.RED_MUSHROOM_BLOCK, Material.BROWN_MUSHROOM_BLOCK);

    private static final Map<String, Material> MATERIALS = new ConcurrentHashMap<>();

    private TreeStates() { }

    static boolean isPartOfTree(String state) {
        return TreeBlocksKt.growsWithTrees(materialOf(state));
    }

    static boolean isTrunk(String state) {
        Material material = materialOf(state);
        return TreeBlocksKt.isLog(material) || material == Material.MUSHROOM_STEM;
    }

    static boolean isMushroom(String state) {
        return MUSHROOM.contains(materialOf(state));
    }

    /**
     * Whether a player put these leaves here.
     */
    static boolean isPlaced(String state) {
        return state.contains("persistent=true");
    }

    /**
     * Whether a tree coming or going may turn {@code now} back into {@code first}.
     */
    static boolean mayTurn(String now, String first) {
        if (GROUND.contains(materialOf(now)) && GROUND.contains(materialOf(first))) return true;
        return givesWay(first) && givesWay(now) && !isPlaced(now);
    }

    // To a tree that grows
    private static boolean givesWay(String state) {
        Material material = materialOf(state);
        return material.isAir() || TreeBlocksKt.growsWithTrees(material)
                || Tag.REPLACEABLE_BY_TREES.isTagged(material) || material == Material.SNOW;
    }

    private static Material materialOf(String state) {
        int properties = state.indexOf('[');
        String name = properties < 0 ? state : state.substring(0, properties);
        return MATERIALS.computeIfAbsent(name, it -> {
            Material known = GameMaterialKt.materialNamed(it);
            return known == null ? Material.AIR : known;
        });
    }
}
