package com.tracel.platform.common.scrub

import com.tracel.api.actor.Actor
import com.tracel.engine.model.world.chunkKey
import com.tracel.engine.model.world.chunkKeyX
import com.tracel.engine.model.world.chunkKeyZ
import com.tracel.engine.model.world.packPair
import com.tracel.engine.model.world.unpackCellX
import com.tracel.engine.model.world.unpackCellY
import com.tracel.engine.model.world.unpackCellZ
import com.tracel.platform.common.collection.IntIntMap
import com.tracel.platform.common.server.Viewer
import com.tracel.platform.common.util.text.agoText
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.text.Component
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One player scrubbing the past with the mouse wheel.
 */
public class Scrub internal constructor(
    private val viewer: Viewer,
    private val timeline: ScrubTimeline,
    private val names: (UUID) -> String?,
) {
    private val world = viewer.world
    private val slot = viewer.heldSlot
    private var depth = 0
    private var wanted = 0
    private var last = slot
    private var asked = 0L
    private val flash = ScrubFlash(viewer)
    private var playing = false
    private var dirty = false
    private var ticks = 0L
    private val overlay = HashMap<Long, IntIntMap>()
    private val over = AtomicBoolean()

    /**
     * Begins listening to the wheel and drawing what it asks for.
     */
    internal fun start() {
        next()
        bar()
    }

    /**
     * The client asked for hotbar slot [now], and the server refused: the selection stays on [slot].
     *
     * The client moves its selection before we can undo it, so a notch is measured from the previous request
     * while the last refusal is still on its way, and from [slot] once it has landed.
     * That takes a round trip, so it is told by the ping.
     * A notch of the wheel is one step, ten of them with [coarse].
     */
    public fun scroll(now: Int, coarse: Boolean) {
        val time = System.nanoTime()
        val landed = time - asked > (viewer.ping.coerceAtLeast(0) + SETTLE_MILLIS) * 1_000_000L
        val from = if (landed) slot else last
        asked = time
        last = now
        var step = Math.floorMod(now - from, HOTBAR)
        if (step > HOTBAR / 2) step -= HOTBAR
        if (step == 0) return
        playing = false
        wanted = (wanted + step * if (coarse) COARSE else 1).coerceIn(0, timeline.size)
    }

    /**
     * Plays the past forward as a timelapse, or stops it.
     *
     * From now, it first goes all the way back.
     */
    public fun toggle() {
        if (playing) {
            playing = false
            return
        }
        if (depth == 0) wanted = timeline.size
        playing = timeline.size > 0
    }

    /**
     * What the player touched, so what they see may have been put back.
     */
    public fun touched() {
        dirty = true
    }

    /**
     * The server sent the player chunk ([chunkX], [chunkZ]), and with it the real blocks.
     */
    public fun sent(chunkX: Int, chunkZ: Int) {
        if (over.get()) return
        viewer.after(SENT_TICKS) { if (!over.get()) redraw(packPair(chunkX, chunkZ)) }
    }

    /**
     * Stops.
     *
     * With [restore] the player is shown the real blocks again.
     */
    internal fun end(restore: Boolean) {
        if (!over.compareAndSet(false, true)) return
        flash.close()
        if (restore) resync()
        overlay.clear()
        timeline.close()
    }

    private fun next() {
        viewer.after(1, gone = { end(restore = false) }) {
            tick()
            if (!over.get()) next()
        }
    }

    private fun tick() {
        if (over.get()) return
        ticks++
        if (playing && depth == wanted && ticks % PLAY_TICKS == 0L) {
            if (wanted > 0) wanted-- else playing = false
        }
        val moved = advance()
        if (moved || ticks % BAR_TICKS == 0L) bar()
        if (dirty || ticks % REFRESH_TICKS == 0L) {
            dirty = false
            near()
        }
    }

    private fun advance(): Boolean {
        if (depth == wanted) return false
        val direction = if (wanted > depth) 1 else -1
        var at = depth
        var weight = 0L
        while (at != wanted) {
            val cost = timeline.entries(if (direction > 0) at else at - 1)
            if (at != depth && weight + cost > BUDGET) break
            weight += cost
            at += direction
        }

        val batch = HashMap<Long, Int>()
        timeline.move(depth, at) { pos, state -> batch[pos] = state }
        depth = at

        for ([pos, state] in batch) {
            overlay.getOrPut(chunkKey(unpackCellX(pos), unpackCellZ(pos))) { IntIntMap() }.put(InChunk.of(pos), state)
        }
        viewer.show(batch.mapValues { timeline.state(it.value) })
        if (!playing) flash.show(Outline.of(batch.keys))
        if (depth == 0) {
            resync()
            overlay.clear()
        }
        return true
    }

    private fun near() {
        for (dx in -NEAR..NEAR) for (dz in -NEAR..NEAR) redraw(packPair(viewer.chunkX + dx, viewer.chunkZ + dz))
    }

    private fun redraw(chunk: Long) {
        val blocks = overlay[chunk] ?: return
        val shown = HashMap<Long, String>(blocks.size * 2)
        blocks.forEach { local, state -> shown[InChunk.cell(chunk, local)] = timeline.state(state) }
        viewer.show(shown)
    }

    private fun resync() {
        val cells = ArrayList<Long>()
        for ([chunk, blocks] in overlay) blocks.forEach { local, _ -> cells += InChunk.cell(chunk, local) }
        viewer.showReal(world, cells)
    }

    private fun bar() {
        viewer.bar(
            if (depth == 0) tr("scrub.bar.now", "total" to timeline.size) else {
                val step = timeline.step(depth)
                tr(
                    "scrub.bar.back",
                    "depth" to depth,
                    "total" to timeline.size,
                    "ago" to agoText(System.currentTimeMillis() - step.oldest.toEpochMilli()),
                    "who" to who(step.actor),
                    "n" to step.size,
                    "block" to step.block.substringAfter(':').replace('_', ' '),
                    "play" to if (playing) tr("scrub.bar.playing") else Component.empty(),
                )
            },
        )
    }

    private fun who(actor: Actor?): Component = when (actor) {
        is Actor.Player -> Component.text(names(actor.uuid) ?: actor.uuid.toString().take(8))
        is Actor.Plugin -> Component.text(actor.name)
        is Actor.Entity, is Actor.Block, is Actor.Addon -> tr("scrub.who.thing")
        Actor.Natural, null -> tr("scrub.who.world")
    }

    companion {
        private const val HOTBAR = 9
        private const val COARSE = 10

        private const val SETTLE_MILLIS = 75L

        private const val BUDGET = 8_192L

        private const val PLAY_TICKS = 2L
        private const val BAR_TICKS = 20L
        private const val REFRESH_TICKS = 40L

        private const val NEAR = 2

        private const val SENT_TICKS = 2L

    }
}
