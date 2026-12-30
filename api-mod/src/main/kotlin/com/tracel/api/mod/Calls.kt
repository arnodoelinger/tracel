@file:JvmName("TracelMod")
@file:JvmMultifileClass

package com.tracel.api.mod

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
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.state.BlockState
import kotlin.time.Duration

/**
 * What happened to the block [at] of [world], newest first.
 *
 * @param world the world the block is in.
 * @param at where the block is.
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
    world: ServerLevel,
    at: BlockPos,
    last: Duration? = null,
    what: RecordFilter = RecordFilter(),
    build: ReadSpec.() -> Unit = {},
): History = read(
    where = LookupArea.of(world.place(at)),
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
    world: ServerLevel,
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
 * Whoever last changed the block [at] of [world], the world's own doings left out.
 *
 * Fails with [HistoryReadError.NotFound] when nobody has, and [HistoryReadError.Failed] when the
 * read broke.
 *
 * @param world the world the block is in.
 * @param at where the block is.
 *
 * @return who it was.
 *
 * @since 1.0.x
 */
public suspend fun HistoryReads.lastTouched(world: ServerLevel, at: BlockPos): Result<Actor, HistoryReadError> =
    lastTouched(world.place(at))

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
public fun RecordFilter.Builder.by(player: ServerPlayer): Unit = by(player.uuid)

/**
 * Whether records of [kind] are written in [world].
 *
 * @param world the world to ask about.
 * @param kind the kind of record.
 *
 * @since 1.0.x
 */
public fun LoggingRules.logs(world: ServerLevel, kind: RecordKind): Boolean = logs(world.id, kind)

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
public suspend fun <T> Rollbacks.borrow(world: ServerLevel, block: suspend BorrowedArea.() -> T): Result<T, RollbackError> =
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
    player: ServerPlayer,
    where: LookupArea,
    last: Duration? = null,
    what: RecordFilter = RecordFilter(),
    build: ReadSpec.() -> Unit = {},
): Result<Int, ScrubError> = scrub(
    player = player.uuid,
    where = where,
    last = last,
    what = what,
    build = build,
)

/**
 * Sets the block [at] of [world] to [state] and writes the change down.
 *
 * Fails with a [WriteError] when the write did not happen.
 *
 * @param world the world the block is in.
 * @param at where the block is.
 * @param state what to make of it.
 * @param by whose doing it is; the plugin's own when `null`.
 *
 * @since 1.0.x
 */
public suspend fun Attribution.set(
    world: ServerLevel,
    at: BlockPos,
    state: BlockState,
    by: Actor? = null,
): Result<Unit, WriteError> = world.place(at).set(BlockStateParser.serialize(state), by)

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
public suspend fun Attribution.give(player: ServerPlayer, stack: ItemStack, by: Actor? = null): Result<Int, WriteError> =
    give(player.uuid, stack.game, by)

/**
 * The block [at] of [world] went from [before] to [after].
 *
 * @param world the world the block is in.
 * @param at where the block is.
 * @param before what it was.
 * @param after what it became.
 *
 * @since 1.0.x
 */
public fun BlockBatch.block(
    world: ServerLevel,
    at: BlockPos,
    before: BlockState,
    after: BlockState,
): Unit = block(world.place(at), BlockStateParser.serialize(before), BlockStateParser.serialize(after))
