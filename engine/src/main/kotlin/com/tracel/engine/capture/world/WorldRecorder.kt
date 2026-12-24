package com.tracel.engine.capture.world

import com.tracel.engine.log.WorldLog
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.world.ChangeSubject
import com.tracel.engine.model.world.WorldChange
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.engine.model.world.entity.EntityChange

/**
 * Turns what was captured into [WorldChange]s and appends them.
 */
public class WorldRecorder(
    private val log: WorldLog,
    private val nextSeqRange: suspend (Int) -> Seq,
) {
    /**
     * Records every edit of one event that actually changed something.
     *
     * @return how many it wrote.
     */
    public suspend fun record(edits: BlockEdits): Int = log.appendAll(edits, nextSeqRange)

    /**
     * Records one entity appearing, changing or going away.
     */
    public suspend fun record(change: EntityChange) {
        val shape = change.after ?: change.before
            ?: error("An entity change with neither a before nor an after says nothing.")
        log.append(
            WorldChange(
                seq = nextSeqRange(1),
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
