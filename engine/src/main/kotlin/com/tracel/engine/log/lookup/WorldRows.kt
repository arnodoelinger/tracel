package com.tracel.engine.log.lookup

import com.tracel.engine.model.world.WorldChange

public class WorldRows(
    public val size: Int,
    public val seq: LongArray,
    public val millis: LongArray,
    public val kin: LongArray,
    private val make: (Int) -> WorldChange,
) {
    public fun change(i: Int): WorldChange = make(i)

    public fun hasKin(i: Int): Boolean = kin[2 * i] != NO_KIN

    public companion object {
        public const val NO_KIN: Long = -1L

        public fun of(changes: List<WorldChange>): WorldRows = WorldRows(
            changes.size,
            LongArray(changes.size) { changes[it].seq.raw },
            LongArray(changes.size) { changes[it].epochMillis },
            LongArray(changes.size * 2) { NO_KIN },
            changes::get,
        )
    }
}
