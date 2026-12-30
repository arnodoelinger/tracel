package com.tracel.api.item


/**
 * Why items came out of nowhere.
 *
 * @since 1.0.x
 */
public enum class SourceKind {
    MOB_DROP,
    CRAFT,
    CREATIVE,
    COMMAND,
    WORLDGEN,
    ROLLBACK_MINT,
    UNTRACKED_GAP,
    UNATTRIBUTED,
    PLUGIN,
}
