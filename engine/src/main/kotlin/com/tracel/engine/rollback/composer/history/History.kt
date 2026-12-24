package com.tracel.engine.rollback.composer.history

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.world.WorldChange
import java.util.UUID

/**
 * What the log holds of the time a plan goes back over.
 *
 * Imported history is only counted: it is read-only.
 */
internal class History(
    val filters: List<LookupFilter>,
    val entities: List<WorldChange>,
    val risen: Set<UUID>,
    val txns: List<Transaction>,
    val imported: Int,
    val importedBelow: Long,
)
