package com.tracel.api.history

import com.tracel.api.actor.Actor
import java.time.Instant

/**
 * Someone who took items out of a container: how many in all, and when they last did.
 *
 * @property actor who took them, or `null` when history does not know.
 * @property amount how many items in all.
 * @property last when they last took any.
 *
 * @since 1.0.x
 */
public data class ContainerTaker(public val actor: Actor?, public val amount: Long, public val last: Instant)
