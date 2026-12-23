package com.tracel.platform.paper.cartridges.entity

internal const val FALLING_BLOCK_SUFFIX: String = ":falling_block"

/**
 * Entities that hang on a block and fall off when it goes.
 */
internal enum class HangingEntity(val id: String, val dropsWhenBlockReturns: Boolean = false) {
    ITEM_FRAME("item_frame"),
    GLOW_ITEM_FRAME("glow_item_frame"),
    PAINTING("painting", dropsWhenBlockReturns = true),

    ;

    companion {
        val ids: Set<String> = entries.mapTo(HashSet()) { it.id }
        val knockedOffIds: Set<String> = entries.filter { it.dropsWhenBlockReturns }.mapTo(HashSet()) { it.id }
    }
}
