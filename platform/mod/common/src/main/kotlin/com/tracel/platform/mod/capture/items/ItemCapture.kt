package com.tracel.platform.mod.capture.items

import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.items.*
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.SnapshotEviction
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.game.item.rolledCargoAt
import com.tracel.platform.game.worldId
import com.tracel.platform.mod.server.items.BlockChest
import com.tracel.platform.mod.server.items.EntityHull
import com.tracel.platform.mod.server.items.PlayerPockets
import com.tracel.platform.mod.watch.Acting
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level

/**
 * Where everything about items goes, and how the game's own things look to it.
 */
internal class ItemCapture(
    val material: MaterialCapture,
    val hands: HandCapture,
    val ground: GroundCapture,
    val orbs: OrbCapture,
    val projectiles: ProjectileCapture,
    val hulls: HullCapture,
    val placed: PlacedCapture,
    val machines: MachineCapture,
    val pistons: PistonCapture,
    val spawns: SpawnGuard,
    val eviction: SnapshotEviction,
    private val drops: OwnDrops,
    private val world: SelfManagedWorldGuard,
    private val logging: (WorldId) -> LoggingSettings,
    private val pending: PendingCaptures,
) {
    fun logs(level: Level, what: (LoggingSettings) -> Boolean = LoggingSettings::items): Boolean =
        level is ServerLevel && level.server.isSameThread && !world.isRestoring && what(logging(level.worldId))

    fun pockets(player: ServerPlayer): Pockets = PlayerPockets(player, pending)

    fun hull(entity: Entity): HullCapture.Hull = EntityHull(entity, pending, drops)

    fun chest(level: ServerLevel, at: BlockPos): PlacedCapture.Chest? = level.rolledCargoAt(at, Acting.player)?.let {
        BlockChest(
            level = level,
            at = at,
            cargo = it,
            drops = drops,
        )
    }
}
