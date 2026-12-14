package com.tracel.platform.paper.command.presenter

import com.tracel.api.actor.Actor
import com.tracel.api.history.ActionKind
import com.tracel.api.history.BlockRecord
import com.tracel.api.history.EntityRecord
import com.tracel.api.history.FlowKind
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.ItemFlow
import com.tracel.api.item.ItemHolder
import com.tracel.platform.common.geometry.chunkKey
import com.tracel.platform.paper.cartridges.common.AirBlock
import com.tracel.platform.paper.command.presenter.line.TransitionPresenter
import java.util.*

private const val TOP = 3

/**
 * What one player did in a window, counted.
 */
internal data class PlayerReport(
    val records: Int,
    val placed: Int,
    val broken: Int,
    val changed: Int,
    val signs: Int,
    val topPlaced: List<Pair<String, Int>>,
    val topBroken: List<Pair<String, Int>>,
    val took: Long,
    val stored: Long,
    val dropped: Long,
    val pickedUp: Long,
    val topItems: List<Pair<String, Long>>,
    val kills: List<Pair<String, Int>>,
    val spawned: Int,
    val firstAt: Long?,
    val lastAt: Long?,
    val hotspot: Hotspot?,
) {
    companion {
        /**
         * Counts [records] for [player]. They are asked for the player already; this is the tally,
         * and it skips what the player only stood next to.
         */
        fun of(player: UUID, records: List<HistoryRecord>): PlayerReport =
            Tally(player).apply {
                records.forEach(::placeRecord)
                records.filterIsInstance<ItemFlow>().groupBy { it.cursor }.values.forEach(::transfer)
            }.report()
    }
}

/**
 * The counting half of [PlayerReport.of].
 */
private class Tally(player: UUID) {
    private val me = Actor.Player(player)
    private val meHolder = ItemHolder.Player(player)
    private val placed = HashMap<String, Int>()
    private val broken = HashMap<String, Int>()
    private val kills = HashMap<String, Int>()
    private val items = HashMap<String, Long>()
    private val columns = HashMap<Long, IntArray>()
    private var place = 0
    private var breakage = 0
    private var change = 0
    private var signs = 0
    private var spawned = 0
    private var transfers = 0
    private var first: Long? = null
    private var last: Long? = null
    private var took = 0L
    private var stored = 0L
    private var dropped = 0L
    private var pickedUp = 0L

    /**
     * A block or entity record; others and other people's are skipped.
     */
    fun placeRecord(record: HistoryRecord) {
        val [action, at] = when (record) {
            is BlockRecord -> record.action to record.place
            is EntityRecord -> record.action to record.place
            else -> return
        }
        if (record.actor != me) return
        seen(record.at.toEpochMilli())
        column(at.x, at.y, at.z)
        count(action, record)
    }

    /**
     * The flows of one transaction.
     */
    fun transfer(flows: List<ItemFlow>) {
        var touched = false
        for (flow in flows) {
            if (flow.kind == FlowKind.MOVE && move(flow)) touched = true
        }
        if (!touched) return
        transfers++
        seen(flows.first().at.toEpochMilli())
        flows.first().place?.let { (val x, val y, val z) -> column(x, y, z) }
    }

    fun report(): PlayerReport = PlayerReport(
        records = place + breakage + change + signs + spawned + kills.values.sum() + transfers,
        placed = place,
        broken = breakage,
        changed = change,
        signs = signs,
        topPlaced = placed.top(),
        topBroken = broken.top(),
        took = took,
        stored = stored,
        dropped = dropped,
        pickedUp = pickedUp,
        topItems = items.entries.sortedByDescending { it.value }.take(TOP).map { it.key to it.value },
        kills = kills.top(),
        spawned = spawned,
        firstAt = first,
        lastAt = last,
        hotspot = columns.values.maxByOrNull { it[0] }?.let { Hotspot(it[2], it[1] / it[0], it[3], it[0]) },
    )

    private fun count(action: ActionKind, record: HistoryRecord) {
        val block = record as? BlockRecord
        when (action) {
            ActionKind.BLOCK_PLACE -> {
                place++
                block?.let { placed.merge(it.after.named(), 1, Int::plus) }
            }

            ActionKind.BLOCK_BREAK -> {
                breakage++
                block?.let { broken.merge(it.before.named(), 1, Int::plus) }
            }

            ActionKind.BLOCK_CHANGE -> if (block != null && block.isPlacement()) {
                place++
                placed.merge(block.after.named(), 1, Int::plus)
            } else {
                change++
            }

            ActionKind.BLOCK_GROW -> change++
            ActionKind.SIGN_EDIT -> signs++
            ActionKind.ENTITY_SPAWN -> spawned++
            ActionKind.ENTITY_REMOVE -> (record as? EntityRecord)?.type?.let {
                kills.merge(it.removePrefix("minecraft:"), 1, Int::plus)
            }

            ActionKind.ENTITY_CHANGE, ActionKind.BLOCK_CLICK -> Unit
        }
    }

    private fun BlockRecord.isPlacement(): Boolean =
        !after.isAir() && TransitionPresenter.of(before, after, false) == null &&
                (before != after || beforeText != afterText)

    private fun move(flow: ItemFlow): Boolean {
        val n = flow.amount
        val name = flow.item.material.lowercase()
        val from = flow.from
        val to = flow.to
        when {
            to == meHolder && from.isStorage() -> {
                took += n
                items.merge(name, n, Long::plus)
            }

            from == meHolder && to.isStorage() -> {
                stored += n
                items.merge(name, n, Long::plus)
            }

            from == meHolder && to is ItemHolder.Dropped -> dropped += n
            to == meHolder && from is ItemHolder.Dropped -> pickedUp += n
            else -> return false
        }
        return true
    }

    private fun seen(at: Long) {
        first = first?.let { minOf(it, at) } ?: at
        last = last?.let { maxOf(it, at) } ?: at
    }

    private fun column(x: Int, y: Int, z: Int) {
        val slot = columns.getOrPut(chunkKey(x, z)) { intArrayOf(0, 0, 0, 0) }
        slot[0]++
        slot[1] += y
        slot[2] = x
        slot[3] = z
    }
}

private fun <T : Comparable<T>> Map<String, T>.top(): List<Pair<String, T>> =
    entries.sortedByDescending { it.value }.take(TOP).map { it.key to it.value }

private fun String.named(): String = removePrefix("minecraft:").substringBefore('[')

private fun String.isAir(): Boolean = AirBlock.entries.any { it.id == this }

private fun ItemHolder.isStorage(): Boolean =
    this is ItemHolder.Container || this is ItemHolder.PlacedBlock || this is ItemHolder.Entity ||
            this is ItemHolder.PlacedEntity
