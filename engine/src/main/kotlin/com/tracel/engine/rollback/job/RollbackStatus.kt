package com.tracel.engine.rollback.job

import com.tracel.annotations.Stored

/**
 * How far a rollback has got, or its undo.
 *
 * Kept until the world on disk has all of it, so that a crash in between
 * can be put right.
 */
@Stored
public enum class RollbackStatus {
    /**
     * Written down, and nothing but a few blocks has moved.
     */
    BEGUN,

    /**
     * The ledger is free to move, or has already.
     */
    READY,

    /**
     * It is being taken back.
     */
    UNDOING,

    /**
     * All of it is in the world, which is not saved yet.
     */
    DONE,

    /**
     * It has been taken back, and the world is not saved yet.
     */
    UNDONE;

    /**
     * Whether there is nothing left to do but have the world saved.
     */
    public val isOver: Boolean get() = this == DONE || this == UNDONE

    /**
     * Whether the job is being taken back, or has been.
     */
    public val isUndo: Boolean get() = this == UNDOING || this == UNDONE
}
