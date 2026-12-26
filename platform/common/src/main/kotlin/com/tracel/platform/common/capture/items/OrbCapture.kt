package com.tracel.platform.common.capture.items

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import java.util.*

/**
 * Experience points, booked as an item that is no material.
 */
public object Experience {
    public val KEY: ItemKey = ItemKey("EXPERIENCE")

    public fun isExperience(key: ItemKey): Boolean = key == KEY
}

/**
 * Experience orbs, booked just like ground items.
 */
public class OrbCapture(
    private val material: MaterialCapture,
    private val world: SelfManagedWorldGuard,
    private val spawns: SpawnGuard,
    private val whereabouts: GroundWhereabouts,
) {
    /**
     * An orb worth so many [points], [at] this point.
     */
    public class Orb(uuid: UUID, public val at: Place, public val points: Long) {
        internal val holder = HolderId.ItemEntity(uuid)
        internal val totals get() = mapOf(Experience.KEY to points)
    }

    public fun appeared(orb: Orb) {
        if (spawns.isSelfManagedSpawn || world.isRestoring) return
        noted(orb)
        material.found(natural(orb), orb.holder, orb.totals)
    }

    /**
     * [orb] becomes part of [other].
     */
    public fun merged(orb: Orb, other: Orb) {
        spawns.forget(orb.holder.uuid)
        noted(orb)
        noted(other)
        val deed = natural(orb)
        material.found(deed.unseen(), orb.holder, orb.totals)
        material.found(deed.unseen(), other.holder, other.totals)
        material.empty(deed, orb.holder, other.holder)
    }

    /**
     * [player] takes these [points] of [orb].
     */
    public fun picked(orb: Orb, player: UUID, points: Long = orb.points) {
        if (points <= 0L) return
        noted(orb)
        val by = HolderId.Player(player)
        val deed = Deed(CauseKind.PLAYER_ACTION, by, orb.at.block)
        // Through the ring the move could overtake the mint of its own pile
        material.found(deed.unseen(), orb.holder, orb.totals)
        material.book(deed, listOf(Flow(Experience.KEY, Quantity(points), orb.holder, by, FlowKind.MOVE)))
    }

    /**
     * [orb] went without anybody taking it.
     */
    public fun perished(orb: Orb, sink: SinkKind) {
        spawns.forget(orb.holder.uuid)
        if (world.isRestoring) return
        noted(orb)
        val deed = natural(orb)
        material.found(deed.unseen(), orb.holder, orb.totals)
        material.empty(deed, orb.holder, HolderId.Sink(sink))
    }

    private fun noted(orb: Orb) = whereabouts.remember(orb.holder.uuid, orb.at)

    private fun natural(orb: Orb) = Deed(CauseKind.NATURAL, at = orb.at.block)
}
