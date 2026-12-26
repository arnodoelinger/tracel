package com.tracel.platform.common.api

import com.tracel.api.history.*
import com.tracel.api.result.Res
import com.tracel.api.result.getOrElse
import com.tracel.api.scrub.ScrubError
import com.tracel.api.scrub.Scrubbing
import com.tracel.platform.common.scrub.ScrubTimelineBuilder
import com.tracel.platform.common.scrub.Scrubs
import com.tracel.platform.common.server.Viewers
import java.util.*

private const val PAGE = (1 shl 20) - 1

/**
 * [Scrubbing] for one plugin, or for `/tracel scrub`.
 */
public class PlayerScrubbing(
    private val viewers: Viewers,
    private val scrubs: Scrubs,
    private val reads: HistoryReads,
    private val alive: () -> Boolean = { true },
) : Scrubbing {
    override fun isScrubbing(player: UUID): Boolean = scrubs.of(player) != null

    override suspend fun scrub(player: UUID, query: HistoryQuery, progress: (Long) -> Unit): Res<Int, ScrubError> {
        if (!alive()) return Res.Err(ScrubError.Revoked)
        val viewer = viewers[player] ?: return Res.Err(ScrubError.Offline)
        val world = query.area.world ?: return Res.Err(ScrubError.NoArea)
        if (world != viewer.world.uuid) return Res.Err(ScrubError.OtherWorld)
        val _ = reads.settle()

        return ScrubTimelineBuilder(world).use { builder ->
            val history = reads.read(query.copy(what = query.what.copy(kinds = setOf(RecordKind.BLOCK))))
            var from: HistoryCursor? = null
            do {
                (val records, val next) = history.page(from, PAGE).getOrElse { return Res.Err(ScrubError.Unreadable(it)) }
                for (record in records) {
                    if (record is BlockRecord) builder.add(record)
                    progress(builder.records)
                }
                from = next
            } while (from != null)

            val timeline = builder.build()
            val refused = when {
                timeline.size == 0 -> ScrubError.NothingToShow
                !alive() -> ScrubError.Revoked
                !viewer.isOnline -> ScrubError.Offline
                else -> null
            }
            if (refused != null) {
                timeline.close()
                return Res.Err(refused)
            }
            val steps = timeline.size
            if (scrubs.begin(player, timeline)) Res.Ok(steps) else Res.Err(ScrubError.Offline)
        }
    }

    override fun end(player: UUID): Boolean {
        if (!alive() || scrubs.of(player) == null) return false
        scrubs.end(player)
        return true
    }
}
