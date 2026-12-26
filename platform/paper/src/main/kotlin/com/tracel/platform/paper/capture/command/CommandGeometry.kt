package com.tracel.platform.paper.capture.command

import org.bukkit.GameRules
import org.bukkit.World
import org.bukkit.util.BlockVector
import org.bukkit.util.BoundingBox

/**
 * Vanilla refuses `/fill` and `/clone` past this; capturing more would log a no-op.
 */
@Suppress("DEPRECATION")
internal fun World.blockModificationLimit(): Int =
    getGameRuleValue(GameRules.MAX_BLOCK_MODIFICATIONS)

/**
 * Inclusive block AABB; max is exclusive, same as [BoundingBox.of] for two blocks.
 */
internal fun blockBox(from: BlockVector, to: BlockVector): BoundingBox =
    BoundingBox.of(from, to).expandDirectional(1.0, 1.0, 1.0)

/**
 * `x` blocks.
 */
internal fun BoundingBox.xBlocks(): IntRange = minX.toInt() until maxX.toInt()

/**
 * `y` blocks.
 */
internal fun BoundingBox.yBlocks(): IntRange = minY.toInt() until maxY.toInt()

/**
 * `z` blocks.
 */
internal fun BoundingBox.zBlocks(): IntRange = minZ.toInt() until maxZ.toInt()

/**
 * `null` if vanilla would refuse the `/fill` for [maxBlocks].
 */
internal fun fillBox(from: BlockVector, to: BlockVector, maxBlocks: Int): BoundingBox? {
    val box = blockBox(from, to)
    return if (box.volume > maxBlocks) null else box
}

/**
 * Destination of `/clone` only.
 *
 * Source is read-only and must not be captured.
 */
internal fun cloneDestBox(
    srcFrom: BlockVector,
    srcTo: BlockVector,
    dstOrigin: BlockVector,
    maxBlocks: Int,
): BoundingBox? {
    val src = blockBox(srcFrom, srcTo)
    if (src.volume > maxBlocks) return null
    return src.shift(dstOrigin.x - src.minX, dstOrigin.y - src.minY, dstOrigin.z - src.minZ)
}
