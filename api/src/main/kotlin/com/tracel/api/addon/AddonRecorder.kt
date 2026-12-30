package com.tracel.api.addon

import com.tracel.api.Experimental
import com.tracel.api.actor.Actor
import com.tracel.api.item.ItemHolder
import com.tracel.api.world.BlockPlace
import java.util.*

/**
 * Writing down what the server reports to nobody.
 *
 * An addon never listens for raw events to log them; it tells `Tracel` here,
 * and `Tracel` keeps the order with everything else it captures.
 *
 * @since 1.0.x
 */
@Experimental
public interface AddonRecorder {
    /**
     * Runs [action] and writes down what it did to [holder]'s contents and, when one is
     * named, to [player]'s inventory, as one move by [player].
     *
     * Call it on the region thread that owns [player], or the holder's place without one:
     * both are read before and after [action], right there.
     *
     * @param holder the addon's container, from [RegisteredHolder.get]
     * @param player whose inventory takes part, or `null` when only the container changes.
     * @param action what moves the items.
     *
     * @return what [action] returned.
     *
     * @throws IllegalStateException when nobody registered [holder], or [player] is not online.
     */
    public fun <T> watching(holder: ItemHolder.Custom, player: UUID? = null, action: () -> T): T

    /**
     * A batch of block changes nobody will report, written down as [by]'s doing.
     * It also flushes on its own when the addon is disabled.
     *
     * @param by who did it; [Actor.Natural] cannot be named.
     *
     * @return an open batch, yours to close.
     *
     * @throws IllegalStateException when [by] cannot be named.
     */
    public fun batch(by: Actor): BlockBatch
}

/**
 * Block changes waiting to be written down.
 *
 * Safe to note from several threads.
 *
 * @since 1.0.x
 */
@Experimental
public interface BlockBatch : AutoCloseable {
    /**
     * [place] went from [before] to [after], both as `minecraft:lever[powered=true]`.
     *
     * A place noted twice is one change: the first before, the last after.
     *
     * @param place where the block is.
     * @param before what it was.
     * @param after what it became.
     */
    public fun block(place: BlockPlace, before: String, after: String)

    /**
     * Writes down everything noted so far.
     */
    public fun flush()

    /**
     * Flushes, and the batch is done: later notes are dropped.
     */
    override fun close()
}
