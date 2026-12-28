package com.tracel.platform.common.command.inventory

import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.rollback.items.Stack
import java.util.*

/**
 * What players carry and keep in their ender chests, as `/tracel see` asks for it.
 */
public interface InventoryDesk {
    /**
     * Shows [caller] a chest with what [player] has on them, or in their ender chest if [stash].
     *
     * @return what is there if it could not be shown, and `null` if it was.
     */
    public suspend fun show(
        caller: Caller,
        title: String,
        player: UUID,
        stash: Boolean,
        millis: Long?,
    ): List<Stack>?
}
