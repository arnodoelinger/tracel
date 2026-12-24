package com.tracel.engine.model.holder

import com.tracel.annotations.Stored

/**
 * Why a unit was minted — i.e. why it entered the ledger with no prior lot.
 */
@Stored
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
