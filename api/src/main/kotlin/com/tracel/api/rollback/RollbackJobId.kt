package com.tracel.api.rollback


/**
 * The number a rollback is known by, for `Rollbacks.undo` and the
 * [`/tracel rollback undo`](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#23-rollback) button.
 *
 * @property raw the number itself, to store and make an ID of again.
 *
 * @since 1.0.x
 */
public data class RollbackJobId(public val raw: Long) : Comparable<RollbackJobId> {
    override fun compareTo(other: RollbackJobId): Int = raw.compareTo(other.raw)

    override fun toString(): String = "#$raw"
}
