package com.tracel.platform.common.history

import com.tracel.engine.model.world.block.BlockExtras
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.server.game

/**
 * What a sign says, by the lines of its sides: `one / two | the back`.
 */
public fun signText(front: List<String>, back: List<String>): String {
    val sides = listOf(front, back).map { side -> side.map(String::trim).filter(String::isNotEmpty).joinToString(" / ") }
    return if (sides[1].isEmpty()) sides[0] else "${sides[0]} | ${sides[1]}"
}

/**
 * What this sign said, `null` for any other block.
 */
public val BlockShape.said: String? get() = (extras as? BlockExtras.Opaque)?.let { game.signText(it.bytes) }
