package com.tracel.platform.common.capture.items

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.material.*
import com.tracel.platform.common.capture.material.drop.BlockDrop
import com.tracel.platform.common.capture.material.drop.BlockRelease
import com.tracel.platform.common.capture.material.drop.HullDrop
import com.tracel.platform.common.capture.material.flow.DESTROYED_SINK

/**
 * What entities are made of and what they carry: boats, carts, frames, stands, saddled horses, mobs with a gift.
 */
public class HullCapture(
    private val material: MaterialCapture,
    private val world: SelfManagedWorldGuard,
    private val triggers: RedstoneTrigger,
    private val blockDrops: BlockDrop,
    private val hullDrops: HullDrop,
) {
    /**
     * An entity somebody put there, or one that carries something.
     */
    public interface Hull : Body {
        /**
         * The item it was, and becomes again if it [dropsSelf].
         */
        public val item: ItemKey?

        public val dropsSelf: Boolean

        /**
         * What it carries is lost with it.
         */
        public val isTrader: Boolean

        public val isGone: Boolean

        /**
         * `null` if it is nothing that carries.
         */
        public fun cargo(): Map<ItemKey, Long>?

        /**
         * Takes everything it carries off it.
         */
        public fun unload(): List<Fallen>
    }

    /**
     * [player] put [hull] there, which was [item] in their hand.
     */
    public fun placed(hull: Hull, player: Pockets, item: ItemKey) {
        val deltas = buildList {
            add(HolderDelta(hull.placed, item, 1L))
            if (player.isLedgered) add(HolderDelta(player.holder, item, -1L))
        }
        if (player.isLedgered) material.adjust(player.holder, item, -1L)
        material.changeNow(Deed(CauseKind.PLAYER_ACTION, player.holder, hull.at), deltas)
    }

    /**
     * [hull] came out of a dispenser, if one just let go of it.
     */
    public fun dispensed(hull: Hull) {
        if (world.isRestoring || !hull.dropsSelf) return
        val item = hull.item ?: return
        hull.later(CLAIM_DELAY_TICKS) {
            // Empty claim means no nearby release; minting there doubled a dispensed arrow
            if (!hull.isGone) {
                val _ = blockDrops.claim(hull.place, item, 1L, hull.placed)
            }
        }
    }

    /**
     * [hull] is about to go, on account of [by].
     */
    public fun destroyed(hull: Hull, by: HolderId? = HitActor.of(hull.uuid)) {
        // Restore must not log a destruction it is about to undo
        if (world.isRestoring) return
        val deed = Deed(if (by is HolderId.Block) CauseKind.DISPENSER else CauseKind.ENTITY_ACTION, by)
        val item = hull.item.takeIf { hull.dropsSelf }
        if (item != null) hullDrops.expect(hull.place, hull.placed, item, by)
        else material.empty(deed, hull.placed, DESTROYED_SINK)
        if (hull.isTrader) return material.empty(deed, hull.carrier, DESTROYED_SINK)
        unloaded(hull, deed)
    }

    /**
     * What [hull] carries falls out of it.
     */
    public fun unloaded(hull: Hull, deed: Deed) {
        if (hull.cargo() == null) return
        material.dropping(deed, hull.carrier, hull.place, hull.unload())
    }

    /**
     * Who is behind the end of [hull] when nobody is known to have hit it.
     */
    public fun blastedOrDispensed(hull: Hull): HolderId? =
        triggers.recentExplosionNear(hull.place) ?: triggers.recentDispenseNear(hull.place)

    /**
     * [hull] is about to drop what is inside it and lives on no more, killed by [killer].
     */
    public fun died(hull: Hull, killer: HolderId? = HitActor.of(hull.uuid)): Unit = material.releasing(
        deed = Deed(causeOr(killer, CauseKind.NATURAL), killer, hull.at),
        releases = listOf(BlockRelease(hull.carrier, hull.at)),
    )

    /**
     * [player] is about to give [hull] something or to take it.
     *
     * No seed: the differ already marks unseen holders as gaps, and a rebaseline would hide that drift.
     */
    public fun changing(hull: Hull, player: Pockets) {
        val carried = hull.cargo() ?: return
        material.opened(Deed(CauseKind.NATURAL, at = hull.at), hull.carrier, carried)
        material.reads.readOwed(player.uuid)
        hull.later {
            val now = hull.cargo().orEmpty()
            player.later { material.reads.reconcile(player, listOf(Carried(hull.carrier, now))) }
        }
    }

    private class Carried(override val holder: HolderId, private val totals: Map<ItemKey, Long>) : Stock {
        override fun totals() = totals
    }

    companion {
        private const val CLAIM_DELAY_TICKS = 4L
    }
}

private val Body.placed get() = HolderId.PlacedEntity(uuid)

private val Body.carrier get() = HolderId.Entity(uuid)
