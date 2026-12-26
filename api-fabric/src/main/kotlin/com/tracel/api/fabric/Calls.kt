@file:JvmName("TracelFabric")
@file:JvmMultifileClass

package com.tracel.api.fabric

import com.tracel.api.Unstable
import com.tracel.api.actor.Actor
import com.tracel.api.addon.BlockBatch
import com.tracel.api.history.History
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.ItemFlow
import com.tracel.api.history.LoggingRules
import com.tracel.api.history.Reading
import com.tracel.api.history.RecordKind
import com.tracel.api.history.What
import com.tracel.api.item.ItemKind
import com.tracel.api.result.Res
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
 * @since 1.0.x
 */
@Unstable
public fun HistoryReads.read(
    world: ServerLevel,
    at: BlockPos,
    last: Duration? = null,
    what: What = What(),
    build: Reading.() -> Unit = {},
): History = read(
    where = LookupArea.of(world.place(at)),
    last = last,
    what = what,
    build = build,
)

/**
 * What happened in all of [world], newest first.
 *
 * @since 1.0.x
 */
@Unstable
public fun HistoryReads.read(
    world: ServerLevel,
    last: Duration? = null,
    what: What = What(),
    build: Reading.() -> Unit = {},
): History = read(
    where = world.area,
    last = last,
    what = what,
    build = build,
)

/**
 * Whoever last changed the block [at] of [world], the world's own doings left out.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun HistoryReads.lastTouched(world: ServerLevel, at: BlockPos): Res<Actor, HistoryReadError> =
    lastTouched(world.place(at))

/**
 * What kind of item [stack] is, as history names it.
 *
 * @since 1.0.x
 */
@Unstable
public fun HistoryReads.kindOf(stack: ItemStack): ItemKind = kindOf(stack.game)

/**
 * Where an item like [stack] last came into being.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun HistoryReads.origin(stack: ItemStack): Res<ItemFlow, HistoryReadError> = origin(kindOf(stack))

/**
 * Only what [player] did.
 *
 * @since 1.0.x
 */
@Unstable
public fun What.Builder.by(player: ServerPlayer): Unit = by(player.uuid)

/**
 * Whether records of [kind] are written in [world].
 *
 * @since 1.0.x
 */
@Unstable
public fun LoggingRules.logs(world: ServerLevel, kind: RecordKind): Boolean = logs(world.id, kind)

/**
 * Runs [block] with all of [world] borrowed.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun <T> Rollbacks.borrow(world: ServerLevel, block: suspend BorrowedArea.() -> T): Res<T, RollbackError> =
    borrow(world.area, block)

/**
 * Lets [player] scroll through what happened inside [where].
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun Scrubbing.scrub(
    player: ServerPlayer,
    where: LookupArea,
    last: Duration? = null,
    what: What = What(),
    build: Reading.() -> Unit = {},
): Res<Int, ScrubError> = scrub(
    player = player.uuid,
    where = where,
    last = last,
    what = what,
    build = build,
)

/**
 * Sets the block [at] of [world] to [state] and writes the change down.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun Attribution.set(
    world: ServerLevel,
    at: BlockPos,
    state: BlockState,
    by: Actor? = null,
): Res<Unit, WriteError> = world.place(at).set(BlockStateParser.serialize(state), by)

/**
 * Puts [stack] into the inventory of [player]. Answers how many did not fit.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun Attribution.give(player: ServerPlayer, stack: ItemStack, by: Actor? = null): Res<Int, WriteError> =
    give(player.uuid, stack.game, by)

/**
 * The block [at] of [world] went from [before] to [after].
 *
 * @since 1.0.x
 */
@Unstable
public fun BlockBatch.block(
    world: ServerLevel,
    at: BlockPos,
    before: BlockState,
    after: BlockState,
): Unit = block(world.place(at), BlockStateParser.serialize(before), BlockStateParser.serialize(after))
