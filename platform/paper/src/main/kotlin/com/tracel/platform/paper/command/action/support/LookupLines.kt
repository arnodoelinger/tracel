package com.tracel.platform.paper.command.action.support

import com.tracel.api.history.ActorFacts
import com.tracel.api.history.BlockRecord
import com.tracel.api.history.CauseKind
import com.tracel.api.history.EntityRecord
import com.tracel.api.history.EventRecord
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.ItemFlow
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.command.presenter.line.ChangeLinePresenter
import com.tracel.platform.paper.command.presenter.line.LineKey
import com.tracel.platform.paper.command.presenter.line.LoggedLine

/**
 * What a lookup shows of a record, or of the flows of one transaction.
 */
internal class LookupLines(private val parsed: ParsedLookupArgs, private val facts: ActorFacts) {
    /**
     * The lines the pages show for [unit].
     */
    fun lines(unit: List<HistoryRecord>): List<LoggedLine> = when (val record = unit.first()) {
        is BlockRecord -> if (hidden(record)) emptyList() else listOf(ChangeLinePresenter.logged(record, facts))
        is EntityRecord -> if (ChangeLinePresenter.isKeptOnly(record)) emptyList() else listOf(ChangeLinePresenter.logged(record, facts))
        is EventRecord -> listOf(ChangeLinePresenter.logged(record, facts))
        is ItemFlow -> ChangeLinePresenter.logged(flows(unit), parsed.items, parsed.natural, facts)
    }

    /**
     * What stacking sees of the lines of [unit], with nothing built.
     */
    fun keys(unit: List<HistoryRecord>): List<LineKey> = when (val record = unit.first()) {
        is BlockRecord -> if (hidden(record)) emptyList() else listOf(ChangeLinePresenter.key(record))
        is EntityRecord -> if (ChangeLinePresenter.isKeptOnly(record)) emptyList() else listOf(ChangeLinePresenter.key(record))
        is EventRecord -> listOf(ChangeLinePresenter.key(record))
        is ItemFlow -> ChangeLinePresenter.keys(flows(unit), parsed.items, parsed.natural, facts)
    }

    private fun flows(unit: List<HistoryRecord>): List<ItemFlow> = unit.map { it as ItemFlow }

    private fun hidden(record: BlockRecord): Boolean =
        parsed.actions.isEmpty() && !parsed.natural && !parsed.turnings && record.cause != CauseKind.UNSEEN &&
            record.cause != CauseKind.PREDATES &&
            ChangeLinePresenter.isUnnamedChange(record)
}
