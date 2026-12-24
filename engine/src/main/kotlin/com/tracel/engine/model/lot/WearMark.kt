package com.tracel.engine.model.lot

/**
 * One change to a tool's durability, from [before] to [after] at [epochMillis],
 * told against the lot [lotId] holds it as.
 */
public data class WearMark(
    public val lotId: LotId,
    public val epochMillis: Long,
    public val before: Int,
    public val after: Int,
)

/**
 * The damage these marks, oldest first, say there was at [epochMillis]: what the last
 * mark by then left, or, if all come later, what the first of them started from.
 *
 * `null` without marks.
 */
public fun List<WearMark>.damageAt(epochMillis: Long): Int? =
    lastOrNull { it.epochMillis <= epochMillis }?.after ?: firstOrNull()?.before

/**
 * The damage the last of these marks left, `null` without marks.
 */
public val List<WearMark>.damageNow: Int? get() = lastOrNull()?.after
