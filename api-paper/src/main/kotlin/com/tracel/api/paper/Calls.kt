@file:JvmName("TracelPaper")
@file:JvmMultifileClass

package com.tracel.api.paper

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
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import kotlin.time.Duration

/**
 * What happened to [block], newest first.
 *
 * @since 1.0.x
 */
@Unstable
public fun HistoryReads.read(
    block: Block,
    last: Duration? = null,
    what: What = What(),
    build: Reading.() -> Unit = {},
): History = read(
    where = block.area,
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
    world: World,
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
 * Whoever last changed [block], the world's own doings left out.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun HistoryReads.lastTouched(block: Block): Res<Actor, HistoryReadError> = lastTouched(block.place)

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
public fun What.Builder.by(player: Player): Unit = by(player.uniqueId)

/**
 * Whether records of [kind] are written in [world].
 *
 * @since 1.0.x
 */
@Unstable
public fun LoggingRules.logs(world: World, kind: RecordKind): Boolean = logs(world.uid, kind)

/**
 * Runs [block] with all of [world] borrowed.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun <T> Rollbacks.borrow(world: World, block: suspend BorrowedArea.() -> T): Res<T, RollbackError> =
    borrow(world.area, block)

/**
 * Lets [player] scroll through what happened inside [where].
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun Scrubbing.scrub(
    player: Player,
    where: LookupArea,
    last: Duration? = null,
    what: What = What(),
    build: Reading.() -> Unit = {},
): Res<Int, ScrubError> = scrub(
    player = player.uniqueId,
    where = where,
    last = last,
    what = what,
    build = build,
)

/**
 * Sets [block] to [data] and writes the change down.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun Attribution.set(block: Block, data: BlockData, by: Actor? = null): Res<Unit, WriteError> =
    block.place.set(data.asString, by)

/**
 * Puts [stack] into the inventory of [player]. Answers how many did not fit.
 *
 * @since 1.0.x
 */
@Unstable
public suspend fun Attribution.give(player: Player, stack: ItemStack, by: Actor? = null): Res<Int, WriteError> =
    give(player.uniqueId, stack.game, by)

/**
 * [block] went from [before] to [after].
 *
 * @since 1.0.x
 */
@Unstable
public fun BlockBatch.block(block: Block, before: BlockData, after: BlockData): Unit =
    block(block.place, before.asString, after.asString)
