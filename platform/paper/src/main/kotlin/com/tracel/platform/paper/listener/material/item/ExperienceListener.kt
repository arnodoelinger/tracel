package com.tracel.platform.paper.listener.material.item

import com.destroystokyo.paper.event.entity.ExperienceOrbMergeEvent
import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent
import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.items.OrbCapture
import com.tracel.platform.game.item.seen
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.session.cancelIfFrozen
import com.tracel.platform.paper.server.handle
import org.bukkit.entity.ExperienceOrb
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.EntitySpawnEvent
import net.minecraft.world.entity.ExperienceOrb as GameOrb

/**
 * Experience orbs, booked just like ground items.
 */
class ExperienceListener(
    capture: EventCapture,
    private val orbs: OrbCapture,
    private val selfManagedSpawns: SpawnGuard,
    private val frozen: FreezeGuard,
) : TracelListener(capture) {
    @Observes
    fun onSpawn(event: EntitySpawnEvent) {
        orbs.appeared((event.entity as? ExperienceOrb ?: return).seen)
    }

    @Observes
    fun onMerge(event: ExperienceOrbMergeEvent) = orbs.merged(event.mergeSource.seen, event.mergeTarget.seen)

    @Observes(priority = Priority.HIGHEST)
    fun holdPickupWhileRestoring(event: PlayerPickupExperienceEvent) {
        frozen.cancelIfFrozen(HolderId.ItemEntity(event.experienceOrb.uniqueId), event)
    }

    @Observes
    fun onPickup(event: PlayerPickupExperienceEvent) = orbs.picked(event.experienceOrb.seen, event.player.uniqueId)

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveEvent) {
        val orb = event.entity as? ExperienceOrb ?: return
        val sink = sinkFor(event.cause)
        if (sink != null) orbs.perished(orb.seen, sink)
        else if (event.cause != EntityRemoveEvent.Cause.UNLOAD) selfManagedSpawns.forget(orb.uniqueId)
    }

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

private val ExperienceOrb.seen: OrbCapture.Orb get() = (handle as GameOrb).seen
