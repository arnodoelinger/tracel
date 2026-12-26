package com.tracel.platform.mod.capture.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import com.tracel.platform.game.item.holder
import com.tracel.platform.game.origin
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack

private const val SPREAD = 0.25

/**
 * Drops `Tracel` spawns itself, so that whoever picks them up takes them
 * from the right holder.
 */
internal class OwnDrops(private val whereabouts: GroundWhereabouts, private val spawns: SpawnGuard) {
    fun drop(level: ServerLevel, stack: ItemStack, at: Place): HolderId.ItemEntity {
        fun spread() = level.random.nextDouble() * 2 * SPREAD - SPREAD
        val item = ItemEntity(level, at.x + spread(), at.y + spread(), at.z + spread(), stack)
        item.setDefaultPickUpDelay()
        spawns.whileSpawning { level.addFreshEntity(item) }
        spawns.track(item.uuid)
        whereabouts.remember(item.uuid, item.origin)
        return HolderId.ItemEntity(item.uuid)
    }
}
