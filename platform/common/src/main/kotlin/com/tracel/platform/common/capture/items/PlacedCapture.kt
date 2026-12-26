package com.tracel.platform.common.capture.items

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.drop.BlockRelease
import com.tracel.platform.common.capture.material.drop.ReleasedCell
import com.tracel.platform.common.capture.material.drop.released
import com.tracel.platform.common.capture.material.flow.CREATIVE_SINK
import com.tracel.platform.common.capture.material.flow.CREATIVE_SOURCE
import com.tracel.platform.common.capture.material.flow.worldgenMintFlows
import com.tracel.platform.common.capture.material.holder
import com.tracel.platform.common.util.geometry.center
import java.util.*

/**
 * Items that became blocks, and blocks that become items again.
 */
public class PlacedCapture(private val material: MaterialCapture) {
    /**
     * A block that keeps items: whose they are, and where each lies.
     */
    public interface Chest {
        public val holder: HolderId.Block
        public val remainder: HolderId.Block?

        public fun slots(): Map<Int, Pair<ItemKey, Long>>

        public fun unload(): List<Fallen>
    }

    /**
     * [player] placed [item] [at] this place, with everything [carried] inside of it.
     */
    public fun placed(player: Pockets, item: ItemKey, at: BlockPos, carried: Map<ItemKey, Long>) {
        if (player.isLedgered) material.adjust(player.holder, item, -1L)
        material.move(
            deed = Deed(CauseKind.PLAYER_ACTION, player.holder),
            item = item,
            count = 1L,
            from = if (player.isLedgered) player.holder else CREATIVE_SOURCE,
            to = HolderId.PlacedBlock(at),
        )
        if (carried.isNotEmpty()) {
            material.opened(Deed(CauseKind.PLAYER_ACTION, player.holder, at), HolderId.Block(at), carried)
        }
    }

    /**
     * [player] is about to break the block [at] this place.
     */
    public fun broken(player: Pockets, at: BlockPos) {
        val deed = Deed(CauseKind.BLOCK_BREAK, player.holder)
        if (!player.isLedgered) return material.empty(deed, HolderId.PlacedBlock(at), CREATIVE_SINK)
        val _ = ReleasedCell.claim(at)
        material.releasing(deed, listOf(at.released))
    }

    /**
     * Before the game spills [chest], which is broken [at] this place, it is emptied:
     * the ledger would be read too late, and letting only known lots fall deleted chests
     * nobody had opened yet. [crater] goes with it.
     */
    public fun unloaded(chest: Chest, at: BlockPos, deed: Deed, crater: Set<BlockPos> = emptySet()) {
        material.layouts.capture(chest.holder, chest.slots())
        val removed = chest.unload()
        val other = chest.remainder
        val heir = other?.takeIf { it != chest.holder && it.pos !in crater }
        material.dropping(
            deed = deed,
            holder = chest.holder,
            at = at.center,
            removed = removed,
            shared = other != null,
            andThen = heir?.let { to -> { material.relocate(chest.holder, to) } },
        )
    }

    /**
     * The block [at] this place goes by itself, or because of [by], and falls out with
     * what is in its [chest].
     */
    public fun fell(at: BlockPos, by: UUID? = null, chest: HolderId.Block? = null) {
        if (!ReleasedCell.claim(at)) return
        material.releasing(
            deed = Deed(causeOr(by, CauseKind.NATURAL), by?.let(HolderId::Player), at),
            releases = listOfNotNull(at.released, chest?.let { BlockRelease(it, at) }),
        )
    }

    /**
     * The container [holder] [at] this place got its loot, [totals], because [by] opened it.
     */
    public fun looted(holder: HolderId, at: BlockPos?, totals: Map<ItemKey, Long>, by: UUID?) {
        for ([item, count] in totals) material.adjust(holder, item, count)
        material.book(
            deed = Deed(causeOr(by, CauseKind.NATURAL), by?.let(HolderId::Player), at),
            flows = worldgenMintFlows(totals, holder),
        )
    }
}
