package com.tracel.platform.common.lookup.line

import com.tracel.api.actor.PlayerMode
import com.tracel.api.world.BlockPlace
import net.kyori.adventure.text.Component
import java.util.*

/**
 * A line of the log, block, or item, before the lines that repeat are folded into one.
 */
internal class LoggedLine(
    override val millis: Long,
    override val key: Any,
    val mark: Component,
    val who: Component,
    val verb: Component,
    val whoText: String,
    val whatText: (total: Long) -> String,
    val title: String,
    val what: (total: Long) -> Component,
    val quantity: Long = 1,
    val from: Component? = null,
    val to: Component? = null,
    val reason: Component? = null,
    val at: BlockPlace? = null,
    val mode: PlayerMode? = null,
    val net: LineNet? = null,
    override val visit: Long? = null,
    val rolledAt: Long? = null,
    override val counted: Boolean = true,
    override val pairs: Boolean = false,
    val tip: Component? = null,
    val brief: ((room: Int) -> Component)? = null,
    val unseen: Boolean = false,
    val predates: Boolean = false,
    val whose: UUID? = null,
) : Stackable

/**
 * [delta] is what this line did to the side [family] counts for: positive for [ItemPresenter.Family.plus].
 */
internal class LineNet(val family: ItemPresenter.Family, val delta: Long, val item: Component, val material: String)

/**
 * The part of a line that decides which stack it falls into.
 */
internal interface Stackable {
    val millis: Long
    val key: Any
    val visit: Long?
    val counted: Boolean
    val pairs: Boolean
}

/**
 * What stacking looks at in a line, and nothing else.
 */
internal class LineKey(
    override val millis: Long,
    override val key: Any,
    override val visit: Long?,
    override val counted: Boolean,
    override val pairs: Boolean,
) : Stackable
