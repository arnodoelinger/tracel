package com.tracel.platform.common.capture.material

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.util.geometry.Place
import java.util.*

/**
 * One stack, as far as the ledger cares.
 */
public interface Goods {
    public val key: ItemKey

    public val count: Long

    /**
     * So [many] of these, with everything inside a bundle or a crossbow counted too.
     */
    public fun totals(many: Long = count): Map<ItemKey, Long>
}

/**
 * [Goods] about to lie on the ground.
 */
public interface Fallen : Goods {
    /**
     * Drops them [at] this point. `null` if the world is not there any more.
     */
    public fun drop(at: Place): HolderId.ItemEntity?
}

/**
 * An inventory that belongs to somebody.
 */
public interface Stock {
    public val holder: HolderId

    public fun totals(): Map<ItemKey, Long>

    /**
     * What lies in which slot. `null` for an inventory whose order nobody remembers.
     */
    public fun slots(): Map<Int, Pair<ItemKey, Long>>? = null
}

/**
 * Something that lives in the world and walks about.
 */
public interface Body {
    public val uuid: UUID

    public val place: Place

    public val at: BlockPos get() = place.block

    /**
     * Runs [work] so many [ticks] on, wherever this is by then; [gone] if
     * it is not anymore.
     *
     * A flush waits for it.
     */
    public fun later(ticks: Long = 1L, gone: () -> Unit = {}, work: () -> Unit)
}

/**
 * A player and everything on them.
 */
public interface Pockets : Body {
    public val isLedgered: Boolean
    public val isCreative: Boolean
    public val isDead: Boolean
    public val opened: Stock?

    /**
     * All they hold: pockets, cursor, the open grid and the inputs of
     * an open anvil, loom or trade.
     */
    public fun totals(): Map<ItemKey, Long>
}

public val Pockets.holder: HolderId.Player get() = HolderId.Player(uuid)
