package com.tracel.platform.common.command.rollback

import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.millisSince
import kotlinx.coroutines.delay
import net.kyori.adventure.bossbar.BossBar
import kotlin.time.Duration.Companion.milliseconds

private const val REDRAW_MILLIS = 100L
private const val CATCH_UP = 0.3f

internal const val LONG_PLANNING_MILLIS = 3_000L

/**
 * Shows the player how far [tracker] has come.
 *
 * Stays until the caller cancels it.
 */
internal suspend fun Caller.watch(tracker: RollbackTracker, undo: Boolean) {
    if (uuid == null) {
        delay(LONG_PLANNING_MILLIS.milliseconds)
        if (tracker.isPlanning && !undo) send("rollback.planning")
        return
    }

    val started = System.nanoTime()
    fun planning() = tr("rollback.bar.planning", "seconds" to millisSince(started) / 1_000)
    val bar = BossBar.bossBar(planning(), 0f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS)
    showBossBar(bar)
    try {
        while (!tracker.isCalledOff) {
            if (tracker.isPlanning) {
                val _ = bar.name(planning()).slideTo(tracker.share)
            } else {
                if (bar.color() == BossBar.Color.BLUE) {
                    val _ = bar.progress(0f)
                }
                val share = tracker.share
                val _ = bar.color(if (undo) BossBar.Color.PURPLE else BossBar.Color.GREEN)
                    .slideTo(share)
                    .name(tr(if (undo) "undo.bar" else "rollback.bar.applying", "percent" to (share * 100).toInt()))
            }
            delay(REDRAW_MILLIS.milliseconds)
        }
    } finally {
        hideBossBar(bar)
    }
}

private fun BossBar.slideTo(share: Float): BossBar = progress(progress() + (share - progress()).coerceAtLeast(0f) * CATCH_UP)
