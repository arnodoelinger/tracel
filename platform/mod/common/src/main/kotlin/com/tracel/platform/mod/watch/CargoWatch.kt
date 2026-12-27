package com.tracel.platform.mod.watch

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.material.drop.BlockRelease
import com.tracel.platform.common.capture.material.drop.released
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.game.blame.cell
import com.tracel.platform.game.blame.pressed
import com.tracel.platform.game.blame.presser
import com.tracel.platform.game.blame.signalledBy
import com.tracel.platform.game.block.melts
import com.tracel.platform.game.cell
import com.tracel.platform.game.item.BlockStock
import com.tracel.platform.game.item.at
import com.tracel.platform.game.item.cargo
import com.tracel.platform.game.item.cargoAt
import com.tracel.platform.game.item.goods
import com.tracel.platform.game.item.holder
import com.tracel.platform.game.item.holderAt
import com.tracel.platform.game.item.level
import com.tracel.platform.game.item.stock
import com.tracel.platform.game.item.toItemKey
import com.tracel.platform.game.item.totals
import com.tracel.platform.mod.capture.items.*
import com.tracel.platform.mod.server.block.BlockSpot
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.golem.CopperGolem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.level.LevelAccessor
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.DispenserBlock
import net.minecraft.world.level.block.DropperBlock
import net.minecraft.world.level.block.entity.*
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.AABB
import java.util.function.Supplier
import com.tracel.engine.model.world.BlockPos as Cell

/**
 * Where the mixins report to about blocks as items, what blocks keep, and machines.
 */
internal object CargoWatch {
    /**
     * [player] uses what they hold on the block [at]: a book on a lectern,
     * a disc in a jukebox, meat over a fire.
     */
    @JvmStatic
    fun <T> using(player: ServerPlayer, at: BlockPos, work: Supplier<T>): T {
        val level = player.level()
        val tile = level.getBlockEntity(at)
        val now = ItemWatch.at(level)
        if (now != null && tile != null && tile !is BaseContainerBlockEntity && tile.cargo() != null) {
            val stock = BlockStock(level, at.immutable())
            now.hands.filling(
                player = now.pockets(player),
                stock = stock,
                at = stock.cell,
                before = stock.totals(),
            )
        }
        return work.get().also { HandWatch.changed(player) }
    }

    /**
     * [jukebox] is about to let its disc out.
     */
    @JvmStatic
    fun ejecting(jukebox: JukeboxBlockEntity) {
        val click = Acting.main as? Act.Using ?: return
        val now = ItemWatch.at(jukebox.level ?: return) ?: return
        if (jukebox.theItem.isEmpty) return
        val stock = BlockStock(click.player.level(), jukebox.blockPos)
        now.hands.ejected(
            player = now.pockets(click.player),
            stock = stock,
            at = stock.cell,
            disc = stock.totals(),
        )
    }

    /**
     * The block [at] stands now, and [stack] is about to have one less for it.
     */
    @JvmStatic
    fun placed(player: Entity?, stack: ItemStack, at: BlockPos) {
        if (player !is ServerPlayer) return
        val level = player.level()
        val now = ItemWatch.at(level, LoggingSettings::blocks) ?: return
        val shulker = level.getBlockEntity(at) as? ShulkerBoxBlockEntity
        now.placed.placed(
            player = now.pockets(player),
            item = stack.toItemKey(),
            at = level.cell(at),
            carried = (shulker as BlockEntity?)?.cargo()?.stacks()?.totals().orEmpty(),
        )
    }

    /**
     * [player] is about to break the block [at].
     */
    @JvmStatic
    fun breaking(player: ServerPlayer, at: BlockPos) {
        val level = player.level()
        val now = ItemWatch.at(level, LoggingSettings::blocks) ?: return
        val cell = level.cell(at)
        now.placed.broken(now.pockets(player), cell)
        now.emptied(level, at, Deed(CauseKind.BLOCK_BREAK, HolderId.Player(player.uuid), cell), player)
    }

    /**
     * An explosion of [by] takes [blocks] away.
     */
    fun cratered(level: ServerLevel, by: HolderId?, millis: Long, blocks: List<BlockPos>) {
        val now = ItemWatch.at(level, LoggingSettings::blocks) ?: return
        val crater = blocks.mapTo(HashSet(), level::cell)
        for (at in blocks) {
            now.emptied(
                level = level,
                at = at,
                deed = Deed(CauseKind.EXPLOSION, by, level.cell(at), millis),
                crater = crater,
            )
        }
        now.material.releasing(
            deed = Deed(CauseKind.EXPLOSION, by, millis = millis),
            releases = blocks.map { level.cell(it).released },
        )
    }

    /**
     * The block [at] falls apart into the items [work] drops.
     */
    @JvmStatic
    fun falling(level: LevelAccessor, at: BlockPos, state: BlockState, work: Runnable) {
        fell(level, at, state)
        GroundWatch.apart(work)
    }

    private fun fell(level: LevelAccessor, at: BlockPos, state: BlockState) {
        val now = ItemWatch.at(level as? ServerLevel ?: return, LoggingSettings::blocks) ?: return
        val spot = BlockSpot(level, at.immutable(), state)
        now.placed.fell(
            at = spot.at,
            by = if (state.melts(level, at)) null else TouchCell.causeOf(spot) ?: FluidCell.ownerOf(spot),
            chest = if (level.cargoAt(at) != null) level.holderAt(at) else null,
        )
    }

    /**
     * The piston [at] this place takes [blocks] one step in this [direction].
     */
    @JvmStatic
    fun pushed(level: Level, at: BlockPos, blocks: List<BlockPos>, direction: Direction) {
        val now = ItemWatch.at(level, LoggingSettings::blocks) ?: return
        level as ServerLevel
        now.pistons.moved(
            at = level.cell(at),
            blocks = blocks.map(level::cell),
            dx = direction.stepX,
            dy = direction.stepY,
            dz = direction.stepZ,
        )
    }

    /**
     * The dispenser or dropper [at] is about to let one of [stack] go.
     */
    @JvmStatic
    fun dispensing(level: ServerLevel, at: BlockPos, state: BlockState, stack: ItemStack) {
        val now = ItemWatch.at(level) ?: return
        if (stack.isEmpty) return
        val front = at.relative(state.getValue(DispenserBlock.FACING))
        val dropper = state.block is DropperBlock
        // That is a move like any of a hopper
        if (dropper && HopperBlockEntity.getContainerAt(level, front) != null) return
        val wearer = if (dropper) null
        else level.getEntitiesOfClass(LivingEntity::class.java, AABB(front)) { it.canEquipWithDispenser(stack) }.firstOrNull()
        now.machines.dispensed(
            at = level.cell(at),
            goods = stack.copyWithCount(1).goods(),
            dropper = dropper,
            by = level.signalledBy(at, state),
            wearer = wearer?.let { if (it is ServerPlayer) HolderId.Player(it.uuid) else HolderId.Entity(it.uuid) },
        )
    }

    /**
     * The crafter [at] made [product], and still has what it is made of.
     */
    @JvmStatic
    fun crafted(level: ServerLevel, at: BlockPos, state: BlockState, product: ItemStack) {
        val now = ItemWatch.at(level) ?: return
        val front = at.relative(state.getValue(BlockStateProperties.ORIENTATION).front())
        now.machines.crafted(
            at = level.cell(at),
            stock = BlockStock(level, at.immutable()),
            product = product.goods(),
            into = level.getBlockEntity(front)?.let { it as? Container }?.holder(),
            by = level.signalledBy(at, state),
        )
    }

    /**
     * [work] moves [stack] from one container into another and returns what is left of it.
     */
    @JvmStatic
    fun moving(from: Container?, into: Container, stack: ItemStack, work: Supplier<ItemStack>): ItemStack {
        if (RollbackWatch.frozen(from?.holder()) || RollbackWatch.frozen(into.holder())) return stack
        // Its own crafts are told of apart
        if (ItemWatch.live == null || from == null || from is CrafterBlockEntity) return work.get()
        val before = stack.copy()
        val left = work.get()
        val moved = before.count - left.count
        if (moved <= 0) return left
        val source = from.stock() ?: return left
        val target = into.stock() ?: return left
        val now = ItemWatch.at(into.world ?: from.world ?: return left) ?: return left
        now.machines.moved(
            at = into.cell ?: from.cell ?: return left,
            from = source,
            into = target,
            goods = before.copyWithCount(moved).goods(),
        )
        return left
    }

    /**
     * The composter [at] takes [stack] in.
     */
    @JvmStatic
    fun composted(level: LevelAccessor, at: BlockPos, stack: ItemStack) {
        if (stack.isEmpty) return
        val now = ItemWatch.at(level as? ServerLevel ?: return) ?: return
        now.machines.composted(level.cell(at), stack.goods())
    }

    /**
     * The furnace, fire or stand [at] made something of what it has.
     */
    @JvmStatic
    fun cooked(level: Level, at: BlockPos) = worked(level, at, CauseKind.CRAFT)

    /**
     * The furnace [at] burns another piece of fuel.
     */
    @JvmStatic
    fun fuelled(level: Level, at: BlockPos) = worked(level, at, CauseKind.NATURAL)

    /**
     * [who] opens the chest [at].
     */
    @JvmStatic
    fun opening(who: LivingEntity, level: Level, at: BlockPos) {
        looked(who, level, at)
        if (who !is CopperGolem) return
        val now = ItemWatch.at(level) ?: return
        val chest = BlockStock(level as ServerLevel, at.immutable())
        now.machines.golemOpened(
            golem = who.uuid,
            at = chest.cell,
            chest = chest,
            hand = listOf(who.mainHandItem).totals(),
        )
    }

    /**
     * [who] leaves the chest [at].
     */
    @JvmStatic
    fun closing(who: LivingEntity, level: Level, at: BlockPos) {
        looked(who, level, at)
        if (who !is CopperGolem) return
        val now = ItemWatch.at(level) ?: return
        val chest = BlockStock(level as ServerLevel, at.immutable())
        now.machines.golemClosed(chest.cell, chest) { golem ->
            (level.getEntity(golem) as? CopperGolem)?.let { listOf(it.mainHandItem).totals() }
        }
    }

    /**
     * [jukebox] went on to the next disc of the chest above.
     */
    @JvmStatic
    fun advanced(jukebox: JukeboxBlockEntity) {
        val level = jukebox.level as? ServerLevel ?: return
        val now = ItemWatch.at(level) ?: return
        val player = BlockStock(level, jukebox.blockPos)
        now.material.automation.settleLater(player.cell, CauseKind.MACHINE, player, BlockStock(level, jukebox.blockPos.above()))
    }

    /**
     * [work] rolls loot into [container].
     */
    @JvmStatic
    fun looted(container: Container, work: Runnable) {
        val now = ItemWatch.at(container.world ?: return work.run())
        val holder = container.holder()
        if (now == null || holder == null) return work.run()
        val before = container.cargo().stacks().totals()
        work.run()
        val added = container.cargo().stacks().totals()
            .mapValues { [key, count] -> count - (before[key] ?: 0L) }
            .filterValues { it > 0L }
        if (added.isNotEmpty()) now.placed.looted(
            holder = holder,
            at = container.cell,
            totals = added,
            by = Acting.player?.uuid,
        )
    }

    /**
     * The vault or trial spawner [at] throws [loot] out.
     */
    @JvmStatic
    fun rewarded(level: ServerLevel, at: BlockPos, loot: List<ItemStack>) {
        val now = ItemWatch.at(level) ?: return
        val cell = level.cell(at)
        val totals = loot.totals()
        if (totals.isEmpty()) return
        now.material.releasing(Deed(CauseKind.NATURAL, at = cell), listOf(BlockRelease(HolderId.Block(cell), cell, totals)))
    }

    private fun worked(level: Level, at: BlockPos, cause: CauseKind) {
        val now = ItemWatch.at(level) ?: return
        level as ServerLevel
        val here = at.immutable()
        now.machines.cooked(level.cell(here), cause) { BlockStock(level, here).takeIf { it.tile != null } }
    }

    // A shulker box goes with all it has, everything else spills
    private fun ItemCapture.emptied(
        level: ServerLevel,
        at: BlockPos,
        deed: Deed,
        player: ServerPlayer? = null,
        crater: Set<Cell> = emptySet(),
    ) {
        val cell = level.cell(at)
        val tile = level.getBlockEntity(at) ?: return
        if (tile !is ShulkerBoxBlockEntity) {
            chest(level, at)?.let { placed.unloaded(it, cell, deed, crater) }
            return
        }
        val state = tile.blockState
        val drops = Block.getDrops(
            state,
            level,
            at,
            tile,
            player,
            player?.mainHandItem ?: ItemStack.EMPTY,
        )
        val box = drops.firstOrNull { it.item === state.block.asItem() } ?: return
        material.packedShulker(
            deed = deed,
            at = cell,
            product = box.toItemKey(),
            box = BlockStock(level, at.immutable()),
        )
    }

    private fun looked(who: LivingEntity, level: Level, at: BlockPos) {
        if (level is ServerLevel && level.getBlockState(at).isSignalSource) level.pressed(at, who.presser)
    }

    private val Container.cell get() = (this as? Entity)?.cell ?: at?.let { level?.cell(it) }

    private val Container.world: Level? get() = (this as? Entity)?.level() ?: level
}
