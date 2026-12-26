package com.tracel.platform.game

import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.players.PlayerList
import net.minecraft.world.CompoundContainer
import net.minecraft.world.Container
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.equine.AbstractHorse
import net.minecraft.world.inventory.AbstractMountInventoryMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity
import net.minecraft.world.level.block.entity.BrushableBlockEntity
import net.minecraft.world.level.block.entity.LecternBlockEntity
import java.lang.reflect.Field
import java.lang.reflect.Method

private val chest = AbstractHorse::class.java.hidden("inventory")
private val refit = AbstractHorse::class.java.hiddenMethod("createInventory")
private val first = CompoundContainer::class.java.hidden("container1")
private val second = CompoundContainer::class.java.hidden("container2")
private val mount = AbstractMountInventoryMenu::class.java.hidden("mount")
private val fuel = BrewingStandBlockEntity::class.java.hidden("fuel")
private val buried = BrushableBlockEntity::class.java.hidden("item")
private val turn = LecternBlockEntity::class.java.hiddenMethod("setPage", Int::class.java)
private val fill = ExperienceOrb::class.java.hiddenMethod("setValue", Int::class.java)
private val left = ServerPlayer::class.java.hiddenMethod("setShoulderEntityLeft", CompoundTag::class.java)
private val right = ServerPlayer::class.java.hiddenMethod("setShoulderEntityRight", CompoundTag::class.java)
private val save = PlayerList::class.java.hiddenMethod("save", ServerPlayer::class.java)

/**
 * What it carries in its chest.
 */
internal val AbstractHorse.packed: SimpleContainer get() = chest.get(this) as SimpleContainer

/**
 * Makes room for a chest that was put on, or takes it away with the chest.
 */
internal fun AbstractHorse.refit() {
    val _ = refit.invoke(this)
}

internal val CompoundContainer.halves: List<Container> get() = listOf(first.get(this) as Container, second.get(this) as Container)

internal val AbstractMountInventoryMenu.mounted: LivingEntity get() = mount.get(this) as LivingEntity

internal var BrewingStandBlockEntity.charges: Int
    get() = fuel.getInt(this)
    set(many) = fuel.setInt(this, many)

/**
 * Puts [stack] where a brush would find it.
 */
internal fun BrushableBlockEntity.bury(stack: ItemStack) {
    buried.set(this, stack)
    setChanged()
}

internal fun LecternBlockEntity.turnTo(number: Int) {
    val _ = turn.invoke(this, number)
}

internal fun ExperienceOrb.holds(points: Int) {
    val _ = fill.invoke(this, points)
}

internal fun ServerPlayer.freeLeftShoulder() {
    val _ = left.invoke(this, CompoundTag())
}

internal fun ServerPlayer.freeRightShoulder() {
    val _ = right.invoke(this, CompoundTag())
}

internal fun PlayerList.write(player: ServerPlayer) {
    val _ = save.invoke(this, player)
}

private fun Class<*>.hidden(name: String): Field = getDeclaredField(name).apply { isAccessible = true }

private fun Class<*>.hiddenMethod(name: String, vararg takes: Class<*>): Method =
    getDeclaredMethod(name, *takes).apply { isAccessible = true }
