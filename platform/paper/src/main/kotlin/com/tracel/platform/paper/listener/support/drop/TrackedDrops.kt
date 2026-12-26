package com.tracel.platform.paper.listener.support.drop

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import com.tracel.platform.paper.bukkit.bridge.entity.remember
import org.bukkit.Location
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector

/**
 * Drops `Tracel` spawns itself, so that whoever picks them up takes them from the right holder.
 */
internal class TrackedDrops(private val groundWhereabouts: GroundWhereabouts, private val selfManagedSpawns: SpawnGuard) {
    fun drop(stack: ItemStack, at: Location, still: Boolean = false): HolderId.ItemEntity {
        val item = selfManagedSpawns.whileSpawning {
            if (still) at.world.dropItem(at, stack) { it.velocity = Vector() }
            else at.world.dropItemNaturally(at, stack)
        }

        // Track until pickup / rollback: blast merge swaps UUID, ledger names the dead one, diamonds stay
        selfManagedSpawns.track(item.uniqueId)
        // the vanished check asks from the global thread, blind to this region: without a hint the pile read as gone
        groundWhereabouts.remember(item)
        return HolderId.ItemEntity(item.uniqueId)
    }
}
