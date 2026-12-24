package com.tracel.engine.model.actor

import java.util.NavigableMap

/**
 * What game mode (as the code it was noted with) a player was in at any moment.
 */
public class ModeTimeline(private val since: NavigableMap<Long, Int>) {
    /**
     * @return the mode at [millis], or `null` if nothing was known about the player by then.
     */
    public fun at(millis: Long): Int? = since.floorEntry(millis)?.value
}

/**
 * When a player had a container open. Everything they move while one is open is one visit,
 * and lookup shows the visit's result, not every click.
 */
public class VisitTimeline(private val opened: NavigableMap<Long, Long>) {
    /**
     * @return when the visit [millis] fell in began, if any; it names the visit.
     */
    public fun at(millis: Long): Long? {
        val visit = opened.floorEntry(millis) ?: return null
        return visit.key.takeIf { visit.value == OPEN || millis <= visit.value + SLACK_MILLIS }
    }

    companion {
        public const val OPEN: Long = Long.MAX_VALUE
        public const val SLACK_MILLIS: Long = 1_000L
    }
}
