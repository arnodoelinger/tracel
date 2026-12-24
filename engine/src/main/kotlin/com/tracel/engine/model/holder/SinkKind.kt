package com.tracel.engine.model.holder

import com.tracel.annotations.Stored

/**
 * Why a unit left the ledger for good — i.e. where it was destroyed.
 */
@Stored
public enum class SinkKind {
    HAZARD,
    DESPAWN,
    BURN_FUEL,
    CRAFT_CONSUME,
    COMMAND,
    ROLLBACK_BURN,
    UNTRACKED_GAP,
    UNATTRIBUTED,
    CREATIVE,
}
