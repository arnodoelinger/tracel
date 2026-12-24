package com.tracel.platform.paper.rollback

import com.tracel.api.addon.RollbackStep
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.RolledBack
import com.tracel.engine.rollback.foreign.ForeignRestoration
import com.tracel.engine.rollback.foreign.ForeignSteps
import com.tracel.engine.rollback.foreign.ForeignWorld
import com.tracel.engine.store.EventLog
import com.tracel.model.event.EventKind
import com.tracel.model.rollback.ForeignStep
import com.tracel.platform.common.storage.UnitOfWork
import com.tracel.platform.paper.api.addon.EventText
import com.tracel.platform.paper.api.addon.Extensions
import com.tracel.platform.paper.api.addon.ItemNames
import kotlinx.coroutines.CoroutineScope

/**
 * The addons' side of a rollback. Records that live outside the world, kept by addons.
 *
 * Says whether the addon of a kind is installed, tells it a step was taken back or done
 * again, and finds the events of such kinds a filter reaches.
 *
 * What to take back, and when, is decided in [ForeignRestoration].
 */
internal class ForeignRestorer(
    override val scope: CoroutineScope,
    private val unit: UnitOfWork,
    private val events: EventLog,
    override val rolledBack: RolledBack,
    private val foreignSteps: ForeignSteps,
    private val itemNames: ItemNames,
    private val extensions: Extensions,
) : ForeignWorld {
    override val steps get() = foreignSteps

    override fun isInstalled(kind: String): Boolean = kind in extensions.reversibles

    override fun tell(
        kind: String,
        undone: Boolean,
        id: String,
        job: Long?,
        text: String,
        done: (Boolean) -> Unit,
    ): Boolean {
        val bound = extensions.reversibles[kind] ?: return false
        bound.tell(undone, RollbackStep(id, job), text, done)
        return true
    }

    override suspend fun lens(filter: LookupFilter): LookupFilter = itemNames.narrow(filter)

    override suspend fun reversibleIn(filter: LookupFilter): List<ForeignStep> =
        unit.reading { events.query(filter, setOf(EventKind.CUSTOM)) }.mapNotNull { (val seq, val text1 = text) ->
            val raw = text1 ?: return@mapNotNull null
            val text = raw.substringAfter(' ', "")
            if (!EventText.isReversible(text)) return@mapNotNull null
            ForeignStep(seq.raw, raw.substringBefore(' '), text)
        }
}
