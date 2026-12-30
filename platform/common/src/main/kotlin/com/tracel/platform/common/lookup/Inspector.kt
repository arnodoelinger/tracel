package com.tracel.platform.common.lookup

import com.tracel.api.history.EventKind
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.RecordFilter
import com.tracel.api.history.RecordKind
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.platform.common.api.addon.Extensions
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.util.concurrent.ClickGate
import java.util.*

private val INSPECTED = EventKind.entries.toSet() - setOf(
    EventKind.CHAT,
    EventKind.COMMAND,
    EventKind.JOIN,
    EventKind.QUIT,
    EventKind.KICK,
    EventKind.RENAME,
    EventKind.POSITION,
    EventKind.RESPAWN,
)

private const val INSPECT_AHEAD = 1
private const val INSPECTOR_AHEAD = 2

/**
 * The inspector: clicks that ask what happened to a block.
 */
public class Inspector(
    private val searches: Searches,
    private val look: WorldLook,
    private val inspectors: InspectorState,
) {
    private val inspections = ClickGate<Any>()

    private data class Inspected(val place: BlockPlace, val entity: UUID?)

    /**
     * Switches the inspector of [caller] and says whether it is on.
     */
    public fun toggle(caller: Caller): Boolean {
        val player = caller.uuid ?: return false
        val active = inspectors.toggle(player)
        if (active) caller.place?.let { val _ = look.before(LookupArea.Chunks(it, INSPECTOR_AHEAD)) }
        return active
    }

    /**
     * What the inspector shows for a click on [place], or on [entity] there: the lookup of that one block, pages and all.
     *
     * Call on the thread of the click. The lookup itself may wait behind the one before it.
     */
    public fun inspect(caller: Caller, place: BlockPlace, entity: UUID? = null) {
        val area = LookupArea.of(place)
        val parsed = ParsedLookupArgs(
            anchor = place,
            command = "lookup s:0b t:forever",
            all = true,
            turnings = true,
        )
        val events = HistoryQuery(
            area = if (entity == null) area else LookupArea.World(place.world),
            what = RecordFilter(
                kinds = setOf(RecordKind.EVENT),
                events = INSPECTED,
                entity = entity,
            ),
        )
        val extra = Extensions.live.inspect(place)
        val _ = look.before(LookupArea.Chunks(place, INSPECT_AHEAD))
        // The click is on this chunk's own thread: its shadow is looked at here, with no hop
        val looked = look.here(area)
        inspections.click(caller.key, Inspected(place, entity)) { done ->
            searches.search(
                caller = caller,
                queries = listOf(HistoryQuery(area = area), events),
                parsed = parsed,
                extra = extra,
                looked = looked,
            ).invokeOnCompletion { done() }
        }
    }

    /**
     * Forgets the inspector clicks of [player], who left.
     */
    public fun forget(player: UUID): Unit = inspections.forget(player)
}
