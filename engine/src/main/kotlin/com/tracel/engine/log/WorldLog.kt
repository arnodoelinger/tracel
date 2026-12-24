package com.tracel.engine.log

import com.tracel.engine.log.lookup.HistoryWalk
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.log.lookup.WorldRows
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.ChangeSubject
import com.tracel.engine.model.world.EmptyCells
import com.tracel.engine.model.world.WorldChange
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdits

/**
 * The append-only record of the world's shape changing: every block and entity change ever made,
 * with who made it and why. The sibling of [TransactionLog], which records material moving.
 *
 * Nothing is edited or removed once appended. Changes come back newest first.
 */
public interface WorldLog {
    /**
     * Appends [change]. Throws if its sequence is already taken, because the log never overwrites.
     */
    public suspend fun append(change: WorldChange)

    /**
     * Appends one change for every edit in [edits] that actually changes its cell, each with its own
     * sequence from [nextSeqRange]. An edit whose shape stays the same writes nothing.
     *
     * Returns how many were written.
     */
    public suspend fun appendAll(edits: BlockEdits, nextSeqRange: suspend (Int) -> Seq): Int {
        var written = 0
        for ((at, before, after) in edits.edits) {
            if (before == after) continue
            append(
                WorldChange(
                    nextSeqRange(1), edits.action, edits.cause, edits.causedBy, edits.epochMillis, at,
                    ChangeSubject.Block(before, after),
                )
            )
            written++
        }
        return written
    }

    /**
     * Notes that the changes of one moment in [world] spread out from the point [x], [y], [z].
     */
    public suspend fun noteBurst(world: WorldId, epochMillis: Long, x: Double, y: Double, z: Double) {}

    /**
     * Notes which cells of [cubes] in [world] held nothing just before the changes of [epochMillis]:
     * a hint, like [noteBurst], a log may use to keep those changes smaller.
     */
    public suspend fun noteEmpty(world: WorldId, epochMillis: Long, cubes: List<EmptyCells>) {}

    /**
     * Whether [noteEmpty] would still keep the cube whose lowest corner is ([x], [y], [z]) at [epochMillis].
     *
     * Asked before the cube is read, so a log that keeps one map a day is not handed a hundred.
     */
    public fun wantsEmpty(world: WorldId, epochMillis: Long, x: Int, y: Int, z: Int): Boolean = true

    /**
     * What happened at [pos], newest first, at most [limit] of it.
     */
    public suspend fun at(pos: BlockPos, limit: Int = 100): List<WorldChange>

    /**
     * Changes that [filter] lets through, newest first, after its offset and up to its limit.
     */
    public suspend fun query(filter: LookupFilter): List<WorldChange>

    /**
     * What [filter] finds, newest first by millis then sequence, strictly below ([belowMillis], [belowSeq]):
     * one walk, read a batch at a time. Offset and limit mean nothing to it.
     */
    public suspend fun walk(
        filter: LookupFilter,
        belowMillis: Long = Long.MAX_VALUE,
        belowSeq: Long = Long.MAX_VALUE,
    ): HistoryWalk<WorldChange>

    /**
     * The same walk as [walk], in batches of [WorldRows]: a reader that only tells changes apart
     * skips making them.
     */
    public suspend fun walkRows(
        filter: LookupFilter,
        belowMillis: Long = Long.MAX_VALUE,
        belowSeq: Long = Long.MAX_VALUE,
    ): HistoryWalk<WorldRows> {
        val changes = walk(filter, belowMillis, belowSeq)
        return HistoryWalk { max -> changes.next(max).let { if (it.isEmpty()) emptyList() else listOf(WorldRows.of(it)) } }
    }

    /**
     * The first and the last change of every entity [filter] finds, newest first.
     */
    public suspend fun entityEnds(filter: LookupFilter): List<WorldChange>

    /**
     * Has [readers] go over the block changes any of [filters] picks, a tile at a time, many tiles at once.
     *
     * A [whole] tile comes with everything else that happened in it since the window opened.
     *
     * @return what [readers] made of each tile, in the order they lie in the world.
     */
    public suspend fun <T : Any> tiles(filters: List<LookupFilter>, whole: Boolean, readers: TileReaders<T>): List<T>

    public suspend fun queryTogether(
        transactions: TransactionLog,
        filter: LookupFilter,
        includeWorld: Boolean = true,
        structureEnds: Boolean = false,
        between: ((seq: Long, action: ActionKind) -> Unit)? = null,
    ): Pair<List<WorldChange>, List<Transaction>> {
        val world = if (!includeWorld) emptyList() else query(filter)
        return world to transactions.query(filter)
    }
}
