package com.tracel.platform.paper.server

import com.tracel.platform.common.server.classes.ServerClass
import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.level.block.state.BlockState
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData
import org.bukkit.damage.DamageSource
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import net.minecraft.world.damagesource.DamageSource as GameDamage
import net.minecraft.world.entity.Entity as GameEntity
import net.minecraft.world.item.ItemStack as GameStack

private val server = ServerClass.CRAFT_SERVER.load().getMethod("getServer")
private val level = ServerClass.CRAFT_WORLD.load().getMethod("getHandle")
private val world = ServerLevel::class.java.getMethod("getWorld")
private val state = ServerClass.CRAFT_DATA.load().getMethod("getState")
private val entity = ServerClass.CRAFT_ENTITY.load().getMethod("getHandleRaw")
private val damage = ServerClass.CRAFT_DAMAGE.load().getMethod("getHandle")
private val wrapper = GameEntity::class.java.getMethod("getBukkitEntity")
private val container = ServerClass.CRAFT_INVENTORY.load().getMethod("getInventory")
private val stack = ServerClass.CRAFT_ITEM.load().getMethod("unwrap", ItemStack::class.java)
private val copy = ServerClass.CRAFT_ITEM.load().methods
    .first { it.name == "asBukkitCopy" && it.parameterTypes.single().isAssignableFrom(GameStack::class.java) }

internal val Server.handle: MinecraftServer get() = server.invoke(this) as MinecraftServer
internal val World.handle: ServerLevel get() = level.invoke(this) as ServerLevel
internal val Entity.handle: GameEntity get() = entity.invoke(this) as GameEntity
internal val Player.handle: ServerPlayer get() = entity.invoke(this) as ServerPlayer
internal val DamageSource.handle: GameDamage get() = damage.invoke(this) as GameDamage
internal val Inventory.handle: Container get() = container.invoke(this) as Container
internal val ItemStack.handle: GameStack get() = stack.invoke(null, this) as GameStack
internal val Block.at: BlockPos get() = BlockPos(x, y, z)
internal val Block.handle: BlockState get() = world.handle.getBlockState(at)
internal val BlockData.handle: BlockState get() = state.invoke(this) as BlockState
internal val ServerLevel.bukkit: World get() = world.invoke(this) as World
internal val GameEntity.bukkit: Entity get() = wrapper.invoke(this) as Entity
internal val GameStack.bukkit: ItemStack get() = copy.invoke(null, this) as ItemStack
