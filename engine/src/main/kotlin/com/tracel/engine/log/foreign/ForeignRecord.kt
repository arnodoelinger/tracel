package com.tracel.engine.log.foreign

import com.tracel.model.cause.CauseKind
import com.tracel.model.event.EventKind
import com.tracel.model.flow.Flow
import com.tracel.model.holder.HolderId
import com.tracel.model.world.ActionKind
import com.tracel.model.world.BlockPos
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.block.BlockEdits

/**
 * Foreign history is what another plugin recorded, filed under this one's.
 *
 * It is older than anything recorded here and has to read that way in every index.
 */
public sealed interface ForeignRecord {
    /**
     * Block edits that happened together.
     */
    public data class Blocks(public val edits: BlockEdits) : ForeignRecord

    /**
     * One change to the world that stands alone: an entity gone, a block clicked.
     */
    public data class Change(
        public val action: ActionKind,
        public val cause: CauseKind,
        public val causedBy: HolderId?,
        public val epochMillis: Long,
        public val at: BlockPos,
        public val subject: ChangeSubject,
    ) : ForeignRecord

    /**
     * Items changing hands. There are no lots behind these: the ledger never saw them.
     */
    public data class Moved(
        public val cause: CauseKind,
        public val causedBy: HolderId?,
        public val epochMillis: Long,
        public val at: BlockPos?,
        public val flows: List<Flow>,
    ) : ForeignRecord

    /**
     * Something said or typed, or a session starting or ending.
     */
    public data class Happened(
        public val kind: EventKind,
        public val by: HolderId?,
        public val epochMillis: Long,
        public val at: BlockPos?,
        public val text: String?,
    ) : ForeignRecord
}
