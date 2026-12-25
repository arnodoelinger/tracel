package com.tracel.platform.paper.features.lookup

import com.tracel.api.history.EventKind
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.RecordKind
import com.tracel.api.history.What
import com.tracel.api.paper.place
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.util.concurrent.ClickGate
import com.tracel.platform.paper.bukkit.shadow.GenesisAudit
import com.tracel.platform.paper.bukkit.shadow.UnseenChanges
import com.tracel.platform.paper.command.PaperCaller
import com.tracel.platform.paper.features.addon.Extensions
import com.tracel.platform.paper.listener.session.specifics.InspectorState
import org.bukkit.block.Block
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import java.util.*

private val INSPECTED = EventKind.entries.toSet() - setOf(EventKind.CHAT, EventKind.COMMAND, EventKind.JOIN, EventKind.QUIT)

private const val INSPECT_AHEAD = 1
private const val INSPECTOR_AHEAD = 2

/**
 * The inspector: clicks that ask what happened to a block.
 */
internal class Inspector(
    private val searches: Searches,
    private val unseen: UnseenChanges?,
    private val genesis: GenesisAudit?,
    private val inspectors: InspectorState,
) {
    private val inspections = ClickGate<Any>()

    private data class Inspected(val place: BlockPlace, val entity: UUID?)

    /**
     * Switches the inspector of [caller] and says whether it is on.
     */
    fun toggle(caller: Caller): Boolean {
        val player = caller.uuid ?: return false
        val active = inspectors.toggle(player)
        if (active) caller.place?.let { genesis?.request(LookupArea.Chunks(it, INSPECTOR_AHEAD)) }
        return active
    }

    /**
     * What the inspector shows for a click on [block]: the lookup of that one block, pages and all.
     *
     * Call on the thread of the click. The lookup itself may wait behind the one before it.
     */
    fun inspect(player: Player, block: Block, entity: Entity? = null) {
        val caller = PaperCaller(player)
        val place = block.place
        val area = LookupArea.of(place)
        val parsed = ParsedLookupArgs(
            anchor = place,
            command = "lookup block",
            all = true,
            turnings = true,
        )
        val events = HistoryQuery(
            area = if (entity == null) area else LookupArea.World(place.world),
            what = What(
                kinds = setOf(RecordKind.EVENT),
                events = INSPECTED,
                entity = entity?.uniqueId,
            ),
        )
        val extra = Extensions.live.inspect(place)
        genesis?.request(LookupArea.Chunks(place, INSPECT_AHEAD))
        // The click is on this chunk's own thread: its shadow is looked at here, with no hop
        val looked = unseen?.lookHere(area).orEmpty()
        inspections.click(caller.key, Inspected(place, entity?.uniqueId)) { done ->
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
    fun forget(player: UUID) = inspections.forget(player)
}
