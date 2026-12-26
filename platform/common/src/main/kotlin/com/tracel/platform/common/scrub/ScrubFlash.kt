package com.tracel.platform.common.scrub

import com.tracel.platform.common.server.Viewer

private const val HOLD_TICKS = 8L
private const val FADE_TICKS = 12

/**
 * The outline of a changed place, for one player and nobody else: it shows at once, holds,
 * and fades like a burn.
 *
 * Every call comes from the player's own thread.
 */
internal class ScrubFlash(private val viewer: Viewer) {
    private var closed = false
    private val live = HashSet<Viewer.Drawing>()

    /**
     * Draws [lines], which then put themselves out.
     */
    fun show(lines: List<Outline.Line>) {
        if (closed) return
        val drawing = viewer.draw(lines) ?: return
        live += drawing
        viewer.after(HOLD_TICKS) { if (drawing in live) drawing.fade(FADE_TICKS) }
        viewer.after(HOLD_TICKS + FADE_TICKS + 1) { if (live.remove(drawing)) drawing.remove() }
    }

    /**
     * Takes away what is still drawn.
     */
    fun close() {
        closed = true
        live.forEach(Viewer.Drawing::remove)
        live.clear()
    }
}
