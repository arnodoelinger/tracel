package com.tracel.platform.paper.listener.material.item

import com.destroystokyo.paper.event.entity.ExperienceOrbMergeEvent
import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent
import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.platform.paper.bukkit.bridge.entity.remember
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.listener.support.guard.SpawnGuard
import com.tracel.platform.paper.bukkit.item.Experience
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
        material.toppedUp(orb.holder(), Experience.KEY, orb.experience.toLong(), orb.toBlockPos())
    }

    @Observes
    fun onMerge(event: ExperienceOrbMergeEvent) {
        val source = event.mergeSource
        val target = event.mergeTarget
        selfManagedSpawns.forget(source.uniqueId)
        groundWhereabouts.remember(source)
        groundWhereabouts.remember(target)
        material.releasedPile(
            CauseKind.NATURAL, null, Experience.KEY,
            source.holder(), source.experience.toLong(),
            target.holder(), target.experience.toLong(),
            source.toBlockPos(),
        )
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
        val at = orb.toBlockPos()
        val player = HolderId.Player(event.player.uniqueId)
        material.movedFromPile(CauseKind.PLAYER_ACTION, player, Experience.KEY, orb.holder(), player, points, at)
    }

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveEvent) {
        val orb = event.entity as? ExperienceOrb ?: return
        if (event.cause != EntityRemoveEvent.Cause.UNLOAD) selfManagedSpawns.forget(orb.uniqueId)
        if (restoring) return
        val sink = sinkFor(event.cause) ?: return
        groundWhereabouts.remember(orb)
        material.releasedPile(
            CauseKind.NATURAL, null, Experience.KEY,
            orb.holder(), orb.experience.toLong(),
            HolderId.Sink(sink), 0L,
            orb.toBlockPos(),
        )
    }

    private fun ExperienceOrb.holder() = HolderId.ItemEntity(uniqueId)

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
