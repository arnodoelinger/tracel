package com.tracel.platform.common.integration.coreprotect.tally

import java.util.*

/**
 * What came out of the rows so far.
 */
public class ImportTally {
    public var rows: Long = 0

    public var folded: Long = 0
    public var oldest: Long = Long.MAX_VALUE
    public var newest: Long = Long.MIN_VALUE
    public val taken: EnumMap<Taken, Long> = EnumMap(Taken::class.java)
    public val skipped: EnumMap<Skipped, Long> = EnumMap(Skipped::class.java)
    public val missingWorlds: MutableSet<String> = LinkedHashSet()

    /**
     * Records that a row was left behind for [why]
     */
    internal fun skip(why: Skipped) {
        skipped.merge(why, 1L, Long::plus)
    }

    /**
     * Records that a row of [what] was taken at [millis].
     */
    internal fun took(what: Taken, millis: Long) {
        taken.merge(what, 1L, Long::plus)
        if (millis < oldest) oldest = millis
        if (millis > newest) newest = millis
    }
}
