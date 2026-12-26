package com.tracel.platform.common.capture.items

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.material.Goods
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.drop.*
import com.tracel.platform.common.capture.material.flow.CREATIVE_SINK
import com.tracel.platform.common.capture.material.flow.CREATIVE_SOURCE
import com.tracel.platform.common.capture.material.flow.DESTROYED_SINK
import com.tracel.platform.common.capture.material.holder
import com.tracel.platform.common.rollback.items.LEAD
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import java.util.*

/**
 * Items on the ground: where each came from, and where it went.
 *
 * [isLedgered] says whether a player who threw something has an account.
 */
public class GroundCapture(
    private val material: MaterialCapture,
    private val pending: PendingCaptures,
    private val world: SelfManagedWorldGuard,
    private val spawns: SpawnGuard,
    private val whereabouts: GroundWhereabouts,
    private val blockDrops: BlockDrop,
    private val hullDrops: HullDrop,
    private val framePops: FramePop,
    private val blockReleases: BlockReleaseQueue,
    private val isLedgered: (UUID) -> Boolean,
) {
    private val let = tickMap<UUID, Let>(LET_TICKS)
    private val sheared = tickSet<UUID>(SHEAR_TICKS)

    private class Let(val from: HolderId, val by: HolderId, val made: Boolean)

    /**
     * An item that just appeared [at] this point. [thrower] threw it, [owner] alone may take it.
     */
    public class Pile(
        public val uuid: UUID,
        public val at: Place,
        public val goods: Goods,
        public val thrower: UUID?,
        public val owner: UUID?,
        public val isFake: Boolean,
    ) {
        internal val ground = HolderId.ItemEntity(uuid)
        internal val millis = System.currentTimeMillis()
    }

    /**
     * What falls off [mob] for a while is its wool, and has its own release.
     */
    public fun sheared(mob: UUID): Unit = sheared.mark(mob)

    public fun isSheared(mob: UUID): Boolean = mob in sheared

    /**
     * The item [pile], about to appear, comes from this holder, on account of [by].
     * It [made] that itself, like an egg, or had it all along.
     */
    public fun letGo(pile: UUID, from: HolderId, by: HolderId = from, made: Boolean = false) {
        let.put(pile, Let(from, by, made))
    }

    public fun appeared(pile: Pile) {
        // Restore emptying a container dumps stacks as spawns; minting them dupes the ledger move
        if (spawns.isSelfManagedSpawn || world.isRestoring) return
        val run = CommandRun.current
        if (run != null && pile.thrower == null) {
            // Never real
            if (pile.isFake) return
            // What did not fit, addressed by the game to whom it was meant for
            if (pile.owner != null) return material.reads.spilled(
                deed = Deed(run.cause, run.who, pile.at.block),
                holder = pile.ground,
                totals = pile.goods.totals(),
            )
        }
        if (credited(pile) || outOfFrame(pile) || outOfHull(pile) || outOfBlock(pile)) return
        if (pile.thrower == null) natural(pile) else thrown(pile, pile.thrower)
    }

    /**
     * [player] took so [many] of [goods] from [pile], which is [emptied] or not.
     */
    public fun picked(
        pile: UUID,
        at: Place,
        goods: Goods,
        many: Long,
        player: Pockets,
        emptied: Boolean,
    ) {
        val tracked = spawns isTracked pile
        noted(pile, at, emptied)
        if (many <= 0L) return
        val deed = Deed(CauseKind.PLAYER_ACTION, player.holder, at.block)
        val counts = player.isLedgered || tracked
        for ([key, amount] in goods.totals(many)) {
            if (counts) material.adjust(player.holder, key, amount)
            material.move(deed, key, amount, HolderId.ItemEntity(pile), if (counts) player.holder else CREATIVE_SINK)
        }
    }

    /**
     * [mob] took so [many] of [goods] from [pile].
     */
    public fun pickedByMob(
        pile: UUID,
        at: Place,
        goods: Goods,
        many: Long,
        mob: UUID,
        emptied: Boolean,
    ) {
        noted(pile, at, emptied)
        if (many > 0L) moved(CauseKind.NATURAL, goods, many, HolderId.ItemEntity(pile), HolderId.Entity(mob))
    }

    /**
     * A hopper [into] took so [many] of [goods] from [pile].
     */
    public fun sucked(pile: UUID, at: Place, goods: Goods, many: Long, into: HolderId) {
        whereabouts.remember(pile, at)
        if (many <= 0L) return
        for ([key, amount] in goods.totals(many)) material.adjust(into, key, amount)
        moved(CauseKind.HOPPER, goods, many, HolderId.ItemEntity(pile), into)
    }

    /**
     * [pile] became part of [other].
     */
    public fun merged(pile: UUID, at: Place, other: UUID): Unit = left(pile, at, HolderId.ItemEntity(other))

    /**
     * Nobody wanted [pile] for so long that it went.
     */
    public fun despawned(pile: UUID, at: Place): Unit = left(pile, at, HolderId.Sink(SinkKind.DESPAWN))

    /**
     * [pile] went in a way that has no event of its own: a blast, lava, a cactus, the void, a command.
     */
    public fun perished(pile: UUID, sink: SinkKind) {
        spawns.forget(pile)
        if (!world.isRestoring) material.empty(Deed(CauseKind.NATURAL), HolderId.ItemEntity(pile), HolderId.Sink(sink))
    }

    /**
     * A piglin [at] this place keeps the [input] and throws the [outcome] back.
     */
    public fun bartered(piglin: UUID, at: BlockPos, input: Goods?, outcome: Map<ItemKey, Long>) {
        val holder = HolderId.Entity(piglin)
        if (input != null) {
            material.adjust(holder, input.key, -input.count)
            material.move(
                deed = Deed(CauseKind.NATURAL),
                item = input.key,
                count = input.count,
                from = holder,
                to = DESTROYED_SINK,
            )
        }
        if (outcome.isNotEmpty()) material.releasing(Deed(CauseKind.NATURAL, at = at), listOf(BlockRelease(holder, at, outcome)))
    }

    private fun noted(pile: UUID, at: Place, emptied: Boolean) {
        if (emptied) spawns.forget(pile)
        // Undo of pickup needs the floor coordinate
        whereabouts.remember(pile, at)
    }

    private fun left(pile: UUID, at: Place, to: HolderId) {
        spawns.forget(pile)
        // Coordinate only needed when the pile is gone; dying is rarer than spawn
        whereabouts.remember(pile, at)
        material.empty(Deed(CauseKind.NATURAL), HolderId.ItemEntity(pile), to)
    }

    private fun credited(pile: Pile): Boolean {
        val let = let.remove(pile.uuid) ?: return false
        // A lead is dropped just like an egg, but it was tied to the mob
        credit(pile, let.from, let.by, made = let.made && pile.goods.key != LEAD)
        return true
    }

    private fun outOfFrame(pile: Pile): Boolean {
        (val holder, val by) = framePops.take(pile.at, pile.goods.key) ?: return false
        material.adjust(holder, pile.goods.key, -pile.goods.count)
        credit(pile, holder, by ?: holder)
        return true
    }

    private fun outOfHull(pile: Pile): Boolean {
        (val holder, val by) = hullDrops.take(pile.at, pile.goods.key) ?: return false
        // Same PlacedEntity lot
        spawns.track(pile.uuid)
        toGround(
            pile = pile,
            from = holder,
            cause = when (by) {
                is HolderId.Player -> CauseKind.PLAYER_ACTION
                is HolderId.Block -> CauseKind.DISPENSER
                else -> CauseKind.ENTITY_ACTION
            },
            by = by,
        )
        return true
    }

    private fun outOfBlock(pile: Pile): Boolean {
        if (pile.thrower != null) return false
        val window = blockDrops.nearestToken(pile.at) ?: return false
        // Track before the 4-tick claim. Merge in that window kills the correlator UUID
        spawns.track(pile.uuid)
        blockReleases.hold(pile.ground, window)
        pending.later(pile.at.block, CLAIM_DELAY_TICKS) {
            try {
                val goods = pile.goods
                val claimed = blockDrops.claim(
                    at = pile.at,
                    itemKey = goods.key,
                    quantity = goods.count,
                    entity = pile.ground,
                    token = window,
                )
                val unclaimed = goods.count - claimed
                if (unclaimed > 0) minted(pile, mapOf(goods.key to unclaimed))
            } finally {
                blockReleases.claimed(window)
            }
        }
        return true
    }

    private fun natural(pile: Pile) {
        for ([key, amount] in pile.goods.totals()) minted(pile, mapOf(key to amount))
    }

    private fun minted(pile: Pile, totals: Map<ItemKey, Long>) = material.change(
        deed = Deed(CauseKind.NATURAL, millis = pile.millis),
        deltas = totals.map { [key, amount] -> HolderDelta(pile.ground, key, amount) },
    )

    private fun thrown(pile: Pile, thrower: UUID) {
        val goods = pile.goods
        val player = HolderId.Player(thrower)
        val outOf = ContainerDrop.take(thrower, goods.key)
        if (outOf != null) {
            material.adjust(outOf, goods.key, -goods.count)
            toGround(
                pile = pile,
                from = outOf,
                cause = CauseKind.PLAYER_ACTION,
                by = player,
            )
            return
        }
        if (CraftDrop.expecting(thrower)) {
            CraftDrop.add(thrower, HolderDelta(pile.ground, goods.key, goods.count))
            return
        }
        val ledgered = isLedgered(thrower)
        val deed = Deed(CauseKind.PLAYER_ACTION, player, pile.at.block, pile.millis)
        for ([key, amount] in goods.totals()) {
            // Bypass of diff(); without adjust a later click compares against a stale pre-drop snapshot
            if (ledgered) material.adjust(player, key, -amount)
            material.move(deed, key, amount, if (ledgered) player else CREATIVE_SOURCE, pile.ground)
        }
    }

    private fun credit(pile: Pile, from: HolderId, by: HolderId, made: Boolean = false) = toGround(
        pile = pile,
        from = from,
        cause = if (by is HolderId.Player) CauseKind.PLAYER_ACTION else CauseKind.ENTITY_ACTION,
        by = by,
        made = made,
    )

    private fun toGround(
        pile: Pile,
        from: HolderId,
        cause: CauseKind,
        by: HolderId?,
        made: Boolean = false,
    ) = material.changeNow(
        deed = Deed(cause, by, pile.at.block, pile.millis),
        deltas = listOf(
            HolderDelta(from, pile.goods.key, -pile.goods.count),
            HolderDelta(pile.ground, pile.goods.key, pile.goods.count),
        ),
        giver = from,
        made = made,
    )

    private fun moved(cause: CauseKind, goods: Goods, many: Long, from: HolderId, to: HolderId) {
        val deed = Deed(cause)
        for ([key, amount] in goods.totals(many)) material.move(deed, key, amount, from, to)
    }

    companion {
        private const val CLAIM_DELAY_TICKS = 4L
        private const val SHEAR_TICKS = 20L
        private const val LET_TICKS = 100L
    }
}
