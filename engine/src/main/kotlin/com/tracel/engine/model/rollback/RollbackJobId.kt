package com.tracel.engine.model.rollback

/**
 * Identifies one rollback job. Also, the key for its escrow holder.
 */
@JvmInline
public value class RollbackJobId(public val raw: Long)
