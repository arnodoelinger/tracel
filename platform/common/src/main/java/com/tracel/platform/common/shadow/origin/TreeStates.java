package com.tracel.platform.common.shadow.origin;

import com.tracel.platform.common.rollback.block.BlockTrait;
import com.tracel.platform.common.rollback.block.BlockTraitKt;

/**
 * What a block state, given by name, has to do with trees.
 */
final class TreeStates {
    private TreeStates() { }

    static boolean isPartOfTree(String state) {
        return is(state, BlockTrait.TREE);
    }

    static boolean isTrunk(String state) {
        return is(state, BlockTrait.LOG) || is(state, BlockTrait.MUSHROOM) && state.contains("stem");
    }

    static boolean isMushroom(String state) {
        return is(state, BlockTrait.MUSHROOM);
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
        if (is(now, BlockTrait.EARTH) && is(first, BlockTrait.EARTH)) return true;
        return givesWay(first) && givesWay(now) && !isPlaced(now);
    }

    // To a tree that grows
    private static boolean givesWay(String state) {
        return is(state, BlockTrait.AIR) || is(state, BlockTrait.TREE) || is(state, BlockTrait.SNOW) || is(state, BlockTrait.YIELDS);
    }

    private static boolean is(String state, BlockTrait trait) {
        return BlockTraitKt.traitsOf(state).contains(trait);
    }
}
