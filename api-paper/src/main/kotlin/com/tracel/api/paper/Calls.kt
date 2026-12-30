@file:JvmName("TracelPaper")
@file:JvmMultifileClass

package com.tracel.api.paper

import com.tracel.api.actor.Actor
import com.tracel.api.addon.BlockBatch
import com.tracel.api.history.History
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.ItemFlow
import com.tracel.api.history.LoggingRules
import com.tracel.api.history.ReadSpec
import com.tracel.api.history.RecordFilter
import com.tracel.api.history.RecordKind
import com.tracel.api.item.ItemKind
import com.tracel.api.result.Result
import com.tracel.api.rollback.BorrowedArea
import com.tracel.api.rollback.RollbackError
import com.tracel.api.rollback.Rollbacks
import com.tracel.api.scrub.ScrubError
import com.tracel.api.scrub.Scrubbing
import com.tracel.api.world.LookupArea
import com.tracel.api.write.Attribution
import com.tracel.api.write.WriteError
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import kotlin.time.Duration

/**
 * What happened to [block], newest first.
 *
 * @param block the block to ask about.
 * @param last how far back to go, or `null` for the very beginning.
 * @param what which records to read.
 * @param build narrows it further.
 *
 * @return a lazy view of what was found.
 *
 * @throws IllegalArgumentException when [last] is not positive.
 *
 * @since 1.0.x
 */
public fun HistoryReads.read(
    block: Block,
    last: Duration? = null,
    what: RecordFilter = RecordFilter(),
    build: ReadSpec.() -> Unit = {},
): History = read(
    where = block.area,
    last = last,
    what = what,
    build = build,
)

/**
 * What happened in all of [world], newest first.
 *
 * @param world the world to read.
 * @param last how far back to go, or `null` for the very beginning.
 * @param what which records to read.
 * @param build narrows it further.
 *
 * @return a lazy view of what was found.
 *
 * @throws IllegalArgumentException when [last] is not positive.
 *
 * @since 1.0.x
 */
public fun HistoryReads.read(
    world: World,
    last: Duration? = null,
    what: RecordFilter = RecordFilter(),
    build: ReadSpec.() -> Unit = {},
): History = read(
    where = world.area,
    last = last,
    what = what,
    build = build,
)

/**
 * Whoever last changed [block], the world's own doings left out.
 *
 * Fails with [HistoryReadError.NotFound] when nobody has, and [HistoryReadError.Failed]
 * when the read broke.
 *
 * @param block the block to ask about.
 *
 * @return who it was.
 *
 * @since 1.0.x
 */
public suspend fun HistoryReads.lastTouched(block: Block): Result<Actor, HistoryReadError> = lastTouched(block.place)

/**
 * What kind of item [stack] is, as history names it.
 *
 * @param stack the stack to name; its count does not matter.
 *
 * @return its kind, the variant included.
 *
 * @since 1.0.x
 */
public fun HistoryReads.kindOf(stack: ItemStack): ItemKind = kindOf(stack.game)

/**
 * Where an item like [stack] last came into being.
 *
 * Fails with [HistoryReadError.NotFound] when it never appeared, and [HistoryReadError.Failed] when
 * the read broke.
 *
 * @param stack the item to look for; its count does not matter.
 *
 * @return the move that brought it into being.
 *
 * @since 1.0.x
 */
public suspend fun HistoryReads.origin(stack: ItemStack): Result<ItemFlow, HistoryReadError> = origin(kindOf(stack))

/**
 * Only what [player] did.
 *
 * @param player who did it.
 *
 * @since 1.0.x
 */
public fun RecordFilter.Builder.by(player: Player): Unit = by(player.uniqueId)

/**
 * Whether records of [kind] are written in [world].
 *
 * @param world the world to ask about.
 * @param kind the kind of record.
 *
 * @since 1.0.x
 */
public fun LoggingRules.logs(world: World, kind: RecordKind): Boolean = logs(world.uid, kind)

/**
 * Runs [block] with all of [world] borrowed.
 *
 * Fails as [Rollbacks.borrow] does.
 *
 * @param world where the rollbacks inside may reach.
 * @param block what to do while the world is borrowed.
 *
 * @return what [block] returned.
 *
 * @since 1.0.x
 */
public suspend fun <T> Rollbacks.borrow(world: World, block: suspend BorrowedArea.() -> T): Result<T, RollbackError> =
    borrow(world.area, block)

/**
 * Lets [player] scroll through what happened inside [where].
 *
 * Fails as [Scrubbing.scrub] does.
 *
 * @param player who gets to see it.
 * @param where the area to show, in the player's world.
 * @param last how far back to go, or `null` for all of history.
 * @param what which changes to show.
 * @param build narrows it further.
 *
 * @return how many steps there are to scroll.
 *
 * @throws IllegalArgumentException when [last] is not positive.
 *
 * @since 1.0.x
 */
public suspend fun Scrubbing.scrub(
    player: Player,
    where: LookupArea,
    last: Duration? = null,
    what: RecordFilter = RecordFilter(),
    build: ReadSpec.() -> Unit = {},
): Result<Int, ScrubError> = scrub(
    player = player.uniqueId,
    where = where,
    last = last,
    what = what,
    build = build,
)

/**
 * Sets [block] to [data] and writes the change down.
 *
 * Fails with a [WriteError] when the write did not happen.
 *
 * @param block the block to set.
 * @param data what to make of it.
 * @param by whose doing it is; the plugin's own when `null`.
 *
 * @since 1.0.x
 */
public suspend fun Attribution.set(block: Block, data: BlockData, by: Actor? = null): Result<Unit, WriteError> =
    block.place.set(data.asString, by)

/**
 * Puts [stack] into the inventory of [player]. Answers how many did not fit.
 *
 * Fails with a [WriteError], [WriteError.Offline] when the player has left.
 *
 * @param player who gets it.
 * @param stack the stack to give, its count included.
 * @param by whose doing it is; the plugin's own when `null`.
 *
 * @return how many did not fit, `0` when all did.
 *
 * @since 1.0.x
 */
public suspend fun Attribution.give(player: Player, stack: ItemStack, by: Actor? = null): Result<Int, WriteError> =
    give(player.uniqueId, stack.game, by)

/**
 * [block] went from [before] to [after].
 *
 * @param block the block to ask about.
 * @param before what it was.
 * @param after what it became.
 *
 * @since 1.0.x
 */
public fun BlockBatch.block(block: Block, before: BlockData, after: BlockData): Unit =
    block(block.place, before.asString, after.asString)
