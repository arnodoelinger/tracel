package com.tracel.platform.mod.server

import com.tracel.api.item.GameItem
import com.tracel.api.mod.game
import com.tracel.api.mod.id
import com.tracel.api.mod.stack
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.game.Host
import com.tracel.platform.mod.loader.LOADER
import net.minecraft.core.RegistryAccess
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import java.util.*

private val NOBODY = UUID(0, 0)

/**
 * A server with mods as [Host]. It has one thread for everything.
 */
internal class ModHost(private val server: MinecraftServer) : Host {
    override val registries: RegistryAccess get() = server.registryAccess()

    override fun idOf(level: ServerLevel): WorldId = WorldId(level.id)

    override fun stackOf(item: GameItem): ItemStack = item.stack

    override fun itemOf(stack: ItemStack): GameItem = stack.game

    override fun tickOf(level: ServerLevel): Long = level.gameTime

    override fun makerOf(entity: Entity): UUID? = LOADER.marked(entity)?.takeIf { it != NOBODY }

    override fun sign(entity: Entity, by: UUID?) = LOADER.mark(entity, by ?: NOBODY)

    override fun isDrawn(menu: AbstractContainerMenu): Boolean = false

    override fun owns(entity: Entity): Boolean = server.isSameThread

    override fun isHere(entity: Entity): Boolean = !entity.isRemoved

    override fun later(entity: Entity, ticks: Long, work: () -> Unit) = ModTicks.after(ticks) { if (isHere(entity)) work() }

    override fun linking(other: UUID?, work: () -> Boolean): Boolean = work()

    override suspend fun move(player: ServerPlayer, to: Vec3): Boolean =
        player.teleportTo(player.level(), to.x, to.y, to.z, emptySet(), player.yRot, player.xRot, true)
}
