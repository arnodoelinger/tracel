package com.tracel.platform.common.capture.items

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.material.LiveProjectile
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.drop.BlockDrop
import com.tracel.platform.common.capture.material.flow.CREATIVE_SINK
import com.tracel.platform.common.capture.material.flow.DESTROYED_SINK
import com.tracel.platform.common.capture.material.holder
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import java.util.*

/**
 * Arrows, pearls and whatever else flies: one in flight is the item [HolderId.PlacedEntity].
 */
public class ProjectileCapture(
    private val material: MaterialCapture,
    private val world: SelfManagedWorldGuard,
    private val whereabouts: GroundWhereabouts,
    private val blockDrops: BlockDrop,
) {
    /**
     * [shooter] let [projectile] fly, which is [item].
     */
    public fun shot(projectile: UUID, at: Place, item: ItemKey, shooter: Pockets) {
        if (world.isRestoring) return
        whereabouts.remember(projectile, at)
        // Creative throws cost nothing
        if (!shooter.isLedgered || shooter.isCreative) return
        val flying = HolderId.PlacedEntity(projectile)
        // Event-booked; differ must be told or the next inventory read reports the item leaving twice
        material.adjust(shooter.holder, item, -1L)
        material.changeNow(
            deed = Deed(CauseKind.PLAYER_ACTION, shooter.holder, at.block),
            deltas = listOf(HolderDelta(flying, item, 1L), HolderDelta(shooter.holder, item, -1L)),
        )
        LiveProjectile.add(projectile)
    }

    /**
     * A dispenser let [projectile] fly, if one just let go of [item].
     */
    public fun dispensed(projectile: UUID, at: Place, item: ItemKey) {
        if (world.isRestoring) return
        whereabouts.remember(projectile, at)
        if (blockDrops.claim(at, item, 1L, HolderId.PlacedEntity(projectile)) > 0L) LiveProjectile.add(projectile)
    }

    /**
     * [player] picks [projectile] up.
     */
    public fun picked(projectile: UUID, at: Place, item: ItemKey, player: Pockets) {
        if (world.isRestoring) return
        whereabouts.remember(projectile, at)
        if (player.isLedgered) {
            val _ = LiveProjectile.remove(projectile)
            material.adjust(player.holder, item, 1L)
        }
        material.move(
            deed = Deed(CauseKind.PLAYER_ACTION, player.holder),
            item = item,
            count = 1L,
            from = HolderId.PlacedEntity(projectile),
            to = if (player.isLedgered) player.holder else CREATIVE_SINK,
        )
    }

    /**
     * [projectile] is gone, and nobody has it.
     */
    public fun perished(projectile: UUID, at: Place) {
        if (world.isRestoring || !LiveProjectile.remove(projectile)) return
        whereabouts.remember(projectile, at)
        material.empty(Deed(CauseKind.NATURAL), HolderId.PlacedEntity(projectile), DESTROYED_SINK)
    }
}
