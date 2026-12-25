package com.tracel.platform.paper.command.presenter.line

import com.tracel.api.world.BlockPlace
import net.kyori.adventure.text.Component
import org.bukkit.GameMode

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
    val at: BlockPlace? = null,
    val mode: GameMode? = null,
    val net: LineNet? = null,
    override val visit: Long? = null,
    val rolledAt: Long? = null,
    override val counted: Boolean = true,
    override val pairs: Boolean = false,
    val tip: Component? = null,
    val brief: ((room: Int) -> Component)? = null,
    val unseen: Boolean = false,
    val predates: Boolean = false,
) : Stackable
