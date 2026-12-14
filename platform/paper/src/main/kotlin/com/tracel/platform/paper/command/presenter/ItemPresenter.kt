package com.tracel.platform.paper.command.presenter

import com.tracel.annotations.Unstable
import com.tracel.api.history.FlowKind
import com.tracel.api.history.ItemFlow
import com.tracel.api.item.ItemHolder
import com.tracel.api.item.SourceKind
import com.tracel.platform.paper.util.text.tr
import net.kyori.adventure.text.Component

/**
 * What a flow of items reads as in lookup: put, took, dropped, picked up...
 */
internal object ItemPresenter {
    val PLUS = tr("common.mark.plus")
    val MINUS = tr("common.mark.minus")
    val BOTH = tr("common.mark.both")
    val UNSEEN = tr("common.mark.unseen")

    private val CONTAINER = Family("container", "put", "took", true)
    private val GROUND = Family("ground", "picked_up", "dropped", false)
    private val SUPPLY = Family("supply", "received", "lost", false)

    /**
     * [name] is the verb under `lookup.verb`; [place] is the container the items went to or came from.
     */
    class Act(val name: String, val mark: Component, val place: ItemHolder? = null, val by: String? = null)

    /**
     * Acts that undo each other: items put in and taken out, dropped and picked up, lost and received. A run of
     * them within a minute is one line that says where the items ended up, not a count of every click.
     */
    class Family(val name: String, val plus: String, val minus: String, val container: Boolean)

    /**
     * Determines the family associated with a given action.
     */
    fun family(act: String): Family? = when (act) {
        "put", "took" -> CONTAINER
        "picked_up", "dropped" -> GROUND
        "received", "lost" -> SUPPLY
        else -> null
    }

    /**
     * Creates an [Act] instance based on the provided flow information and conditions.
     */
    fun of(flow: ItemFlow, everything: Boolean = false, byMachine: Boolean = false, playlist: Boolean = false): Act? {
        val from = flow.from
        val to = flow.to
        if (from == ItemHolder.Rollback || to == ItemHolder.Rollback) return null
        if (listOf(from, to).any { it is ItemHolder.PlacedBlock || it is ItemHolder.PlacedEntity }) return null
        val creative = from is ItemHolder.Appeared && from.kind == SourceKind.CREATIVE
        return when (flow.kind) {
            FlowKind.TRANSFORM_IN if everything -> Act("used", MINUS)
            FlowKind.TRANSFORM_IN -> null
            FlowKind.TRANSFORM_OUT -> Act("crafted", PLUS)
            FlowKind.MINT if isPlayer(to) && creative -> Act("conjured", PLUS)
            FlowKind.MINT if isPlayer(to) -> Act("received", PLUS)
            FlowKind.MINT if isContainer(to) && creative -> Act("put", PLUS, to)
            FlowKind.MINT -> null
            FlowKind.BURN if isPlayer(from) -> Act("lost", MINUS)
            FlowKind.BURN if everything -> Act("destroyed", MINUS)
            FlowKind.BURN -> null

            FlowKind.MOVE -> when {
                to is ItemHolder.Dropped -> Act("dropped", MINUS)
                from is ItemHolder.Dropped -> Act("picked_up", PLUS, to.takeIf(::isContainer))
                isPlayer(from) && isContainer(to) -> Act("put", PLUS, to)
                isContainer(from) && isPlayer(to) -> Act("took", MINUS, from)
                playlist && stacked(from, to) -> Act("played", PLUS, to, JUKEBOX)
                playlist && stacked(to, from) -> Act("put_back", MINUS, from, JUKEBOX)
                byMachine && isContainer(from) && isContainer(to) -> Act("transferred", PLUS, to)
                else -> Act("moved", BOTH, to.takeIf(::isContainer))
            }
        }
    }

    @Unstable
    private const val JUKEBOX = "lookup.jukebox"

    private fun stacked(top: ItemHolder, bottom: ItemHolder): Boolean {
        val a = (top as? ItemHolder.Container)?.place ?: return false
        val b = (bottom as? ItemHolder.Container)?.place ?: return false
        return a.world == b.world && a.x == b.x && a.z == b.z && a.y == b.y + 1
    }

    private fun isPlayer(holder: ItemHolder) = holder is ItemHolder.Player && !holder.stash

    private fun isContainer(holder: ItemHolder) =
        holder is ItemHolder.Container || holder is ItemHolder.Entity || (holder is ItemHolder.Player && holder.stash)
}
