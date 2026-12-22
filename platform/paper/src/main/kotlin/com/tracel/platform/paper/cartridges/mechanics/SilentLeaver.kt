package com.tracel.platform.paper.cartridges.mechanics

/**
 * Blocks that go together with what held them, and no event says so.
 */
internal enum class SilentLeaver(val suffix: String) {
    RAIL("rail"),
    BED("_bed"),

    ;

    companion {
        /**
         * Whether the block with [id] is one.
         */
        fun has(id: String): Boolean = entries.any { id.endsWith(it.suffix) }
    }
}
