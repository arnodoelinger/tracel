package com.tracel.engine.log

import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.WearMark

/**
 * Tool durability over time, told against the lot that holds the tool.
 *
 * An item key forgets the damage on purpose, so that a swing is not a burn and a mint.
 * This is where the damage goes instead: one mark for every change, so any moment in
 * a lot's life has a damage that can be read back.
 */
public interface WearLog {
    /**
     * Appends [mark] to the history of its lot.
     */
    public suspend fun record(mark: WearMark)

    /**
     * Every mark of each of [lots], oldest first. Lots without one are absent.
     */
    public suspend fun marksOf(lots: Collection<LotId>): Map<LotId, List<WearMark>>
}
