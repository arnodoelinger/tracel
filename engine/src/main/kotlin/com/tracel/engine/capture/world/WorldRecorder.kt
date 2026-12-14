package com.tracel.engine.capture.world

import com.tracel.engine.log.WorldLog
import com.tracel.model.log.Seq
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.WorldChange
import com.tracel.model.world.block.BlockEdits
import com.tracel.model.world.entity.EntityChange
import com.tracel.model.world.entity.EntityShape

/**
 * Turns captured edits into [WorldChange]s and appends them.
 */
public class WorldRecorder(
    private val log: WorldLog,
    private val nextSeq: suspend () -> Seq,
    private val nextSeqRange: suspend (Int) -> Seq,
) {
    /**
     * Records every edit of one event that actually changed something.
     *
     * @return how many it wrote.
     */
    public suspend fun record(edits: BlockEdits): Int = log.appendAll(edits, nextSeqRange)

    /**
     * Appends one entity change.
     *
     * [EntityChange.at] is the block the entity occupied, passed rather than derived: an
     * [EntityShape] holds a position within a world and not which world, and guessing one
     * from the other is how an entity ends up filed under the overworld because that is
     * where most things are.
     */
    public suspend fun recordEntity(change: EntityChange) {
        val shape = change.after ?: change.before
            ?: error("An entity change with neither a before nor an after says nothing.")
        log.append(
            WorldChange(
                seq = nextSeq(),
                action = change.action,
                cause = change.cause,
                causedBy = change.causedBy,
                epochMillis = change.epochMillis,
                at = change.at,
                subject = ChangeSubject.Entity(change.entity, shape.type, change.before, change.after),
            )
        )
    }
}
