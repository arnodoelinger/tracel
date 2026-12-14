package com.tracel.platform.paper.bukkit.bridge.entity

import org.bukkit.entity.Entity

/**
 * Every in-place setter, in an order that does not fight itself.
 */
internal object InPlaceStates {
    // Warning: do not change the order
    private val all: List<InPlaceState> = listOf(
        BaseEntityState,
        HangingState,
        ItemFrameState,
        PaintingArt,
        ArmorStandPose,
        LivingState,
        AgeableState,
        TameableState,
        SittableState,
        CollarState,
        WornEquipmentState,
    )

    /**
     * Apply all in-place states.
     */
    fun apply(live: Entity, ghost: Entity) {
        for (state in all) state.apply(live, ghost)
    }
}

/**
 * Copy one `Paper` capability from a deserialized ghost onto the hull that is
 * still standing.
 *
 * @see [Entity]
 */
internal fun interface InPlaceState {
    /**
     * Apply capability.
     */
    fun apply(live: Entity, ghost: Entity)
}
