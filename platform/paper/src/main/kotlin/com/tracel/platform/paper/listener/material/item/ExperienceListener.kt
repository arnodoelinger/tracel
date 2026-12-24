package com.tracel.platform.paper.listener.material.item

import com.destroystokyo.paper.event.entity.ExperienceOrbMergeEvent
import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent
import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.Quantity
import com.tracel.platform.paper.bukkit.bridge.entity.remember
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.item.Experience
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.listener.support.guard.SpawnGuard
import com.tracel.platform.paper.util.whereabouts.GroundWhereabouts
import org.bukkit.entity.ExperienceOrb
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.EntitySpawnEvent

/**
 * Experience orbs, booked just like ground items.
 */
class ExperienceListener(
    capture: EventCapture,
    private val groundWhereabouts: GroundWhereabouts,
    private val selfManagedSpawns: SpawnGuard,
    private val frozen: FreezeGuard,
) : TracelListener(capture) {

    @Observes
    fun onSpawn(event: EntitySpawnEvent) {
        val orb = event.entity as? ExperienceOrb ?: return
        if (selfManagedSpawns.isSelfManagedSpawn || restoring) return
        groundWhereabouts.remember(orb)
        material.found(Deed(CauseKind.NATURAL, at = orb.toBlockPos()), orb.holder(), orb.points())
    }

    @Observes
    fun onMerge(event: ExperienceOrbMergeEvent) {
        val source = event.mergeSource
        val target = event.mergeTarget
        selfManagedSpawns.forget(source.uniqueId)
        groundWhereabouts.remember(source)
        groundWhereabouts.remember(target)
        val deed = Deed(CauseKind.NATURAL, at = source.toBlockPos())
        material.found(deed.unseen(), source.holder(), source.points())
        material.found(deed.unseen(), target.holder(), target.points())
        material.empty(deed, source.holder(), target.holder())
    }

    @Observes(priority = Priority.HIGHEST)
    fun holdPickupWhileRestoring(event: PlayerPickupExperienceEvent) {
        frozen.cancelIfFrozen(event.experienceOrb.holder(), event)
    }

    @Observes
    fun onPickup(event: PlayerPickupExperienceEvent) {
        val orb = event.experienceOrb
        val points = orb.experience.toLong()
        if (points <= 0L) return
        groundWhereabouts.remember(orb)
        val player = HolderId.Player(event.player.uniqueId)
        val deed = Deed(CauseKind.PLAYER_ACTION, player, orb.toBlockPos())
        // Through the ring the move could overtake the mint of its own pile
        material.found(deed.unseen(), orb.holder(), orb.points())
        material.book(deed, listOf(Flow(Experience.KEY, Quantity(points), orb.holder(), player, FlowKind.MOVE)))
    }

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveEvent) {
        val orb = event.entity as? ExperienceOrb ?: return
        if (event.cause != EntityRemoveEvent.Cause.UNLOAD) selfManagedSpawns.forget(orb.uniqueId)
        if (restoring) return
        val sink = sinkFor(event.cause) ?: return
        groundWhereabouts.remember(orb)
        val deed = Deed(CauseKind.NATURAL, at = orb.toBlockPos())
        material.found(deed.unseen(), orb.holder(), orb.points())
        material.empty(deed, orb.holder(), HolderId.Sink(sink))
    }

    private fun ExperienceOrb.holder() = HolderId.ItemEntity(uniqueId)

    private fun ExperienceOrb.points() = mapOf(Experience.KEY to experience.toLong())

    private fun sinkFor(cause: EntityRemoveEvent.Cause): SinkKind? = when (cause) {
        EntityRemoveEvent.Cause.DESPAWN -> SinkKind.DESPAWN

        EntityRemoveEvent.Cause.EXPLODE,
        EntityRemoveEvent.Cause.HIT,
        EntityRemoveEvent.Cause.ENTER_BLOCK,
        EntityRemoveEvent.Cause.OUT_OF_WORLD,
        EntityRemoveEvent.Cause.DISCARD,
        EntityRemoveEvent.Cause.DEATH,
            -> SinkKind.UNATTRIBUTED

        else -> null
    }
}
