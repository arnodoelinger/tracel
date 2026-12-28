package com.tracel.platform.common.server

import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.scrub.Outline
import net.kyori.adventure.text.Component
import java.util.*

/**
 * A player, and what they alone are shown: the world stays as it is.
 */
public interface Viewer {
    public val world: WorldId
    public val isOnline: Boolean
    public val ping: Int
    public val heldSlot: Int
    public val chunkX: Int
    public val chunkZ: Int

    /**
     * Shows [blocks] that are not there, each by its packed cell.
     */
    public fun show(blocks: Map<Long, String>)

    /**
     * Shows what is really in [cells] of [world] again, where the chunks are loaded.
     */
    public fun showReal(world: WorldId, cells: Collection<Long>)

    /**
     * Draws [lines] in the chunks the player has, or nothing where that can't be done.
     */
    public fun draw(lines: List<Outline.Line>): Drawing?

    /**
     * Opens a chest of so many [rows] with [things] in it, to take from and to put back.
     * Every click in it runs inside [clicking]; without it there is only something to look at.
     */
    public fun open(
        title: String,
        things: List<Stack>,
        rows: Int,
        clicking: ((click: () -> Unit) -> Unit)?,
    )

    /**
     * Opens what [owner] has on them, or their ender chest if [stash]: whatever is moved
     * there is really moved. Every click in it runs inside [clicking].
     *
     * @return `false` if [owner] is out of reach of this thread.
     */
    public fun open(
        title: String,
        owner: Viewer,
        stash: Boolean,
        clicking: (click: () -> Unit) -> Unit,
    ): Boolean

    /**
     * Shows [text] in the player's bar.
     */
    public fun bar(text: Component)

    /**
     * Runs [work] on the thread of the player so many [ticks] from now,
     * or [gone] if they left before that.
     */
    public fun after(ticks: Long, gone: () -> Unit = {}, work: () -> Unit)

    /**
     * Lines only the player sees.
     */
    public interface Drawing {
        public fun fade(ticks: Int)
        public fun remove()
    }
}

/**
 * The players who are online, as [Viewer]s.
 */
public fun interface Viewers {
    public operator fun get(player: UUID): Viewer?
}
