package com.tracel.platform.paper.server

import com.tracel.api.item.GameItem
import com.tracel.api.paper.game
import com.tracel.api.paper.stack
import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.util.concurrent.ThreadFlag
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.game.Host
import kotlinx.coroutines.future.await
import net.minecraft.core.RegistryAccess
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.*

private val MADE_BY = NamespacedKey("tracel", "made_by")

// Folia
private val tick = runCatching { Level::class.java.getMethod("getRedstoneGameTime") }.getOrNull()

/**
 * `Paper` and `Folia` as [Host].
 */
internal class PaperHost(private val plugin: Plugin, private val server: MinecraftServer) : Host {
    override val registries: RegistryAccess get() = server.registryAccess()

    override fun idOf(level: ServerLevel): WorldId = WorldId(level.bukkit.uid)

    override fun stackOf(item: GameItem): ItemStack = item.stack.handle

    override fun itemOf(stack: ItemStack): GameItem = stack.bukkit.game

    override fun tickOf(level: ServerLevel): Long = tick?.invoke(level) as Long? ?: level.gameTime

    override fun makerOf(entity: Entity): UUID? = runCatching {
        entity.bukkit.persistentDataContainer.get(MADE_BY, PersistentDataType.STRING)?.let(UUID::fromString)
    }.getOrNull()

    override fun sign(entity: Entity, by: UUID?) {
        if (by == null) return
        runCatching {
            entity.bukkit.persistentDataContainer.set(MADE_BY, PersistentDataType.STRING, by.toString())
        }.orLog(Tried.ENTITY)
    }

    override fun isDrawn(menu: AbstractContainerMenu): Boolean = menu.javaClass.name.startsWith("org.bukkit.")

    override fun owns(entity: Entity): Boolean = Bukkit.isOwnedByCurrentRegion(entity.bukkit)

    override fun isHere(entity: Entity): Boolean = entity.bukkit.isValid

    override fun later(entity: Entity, ticks: Long, work: () -> Unit) {
        entity.bukkit.scheduler.runDelayed(plugin, { work() }, null, ticks)
    }

    override fun linking(other: UUID?, work: () -> Boolean): Boolean {
        val elsewhere = other?.let(Bukkit::getEntity)?.let { !Bukkit.isOwnedByCurrentRegion(it) } ?: false
        return !elsewhere && SelfManagedLink.whileLinking(work)
    }

    override suspend fun move(player: ServerPlayer, to: Vec3): Boolean {
        val here = player.bukkit.location
        val there = Location(here.world, to.x, to.y, to.z, here.yaw, here.pitch)
        return player.bukkit.teleportAsync(there, PlayerTeleportEvent.TeleportCause.PLUGIN).await()
    }
}

/**
 * Marks a leash or mount change as ours, so listeners do not write a second
 * world-log row for a restore that is already applying the recorded link.
 */
internal object SelfManagedLink {
    private val active = ThreadFlag()

    val isOurs: Boolean get() = active.isSet

    /**
     * Runs [action] with [isOurs] set. Nested calls keep the outer flag.
     */
    fun <T> whileLinking(action: () -> T): T = active.during(action)
}
