package com.tracel.engine.rollback.structure


/**
 * A place of the world kept loaded until [release].
 */
public fun interface ChunkHold {
    public fun release()
}
