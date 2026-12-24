package com.tracel.engine.rollback.ledger.plan

import com.tracel.engine.model.holder.HolderId

/**
 * What a rollback can take material from.
 *
 * [vanished] holders are gone with all they had. Blocks and entities of the world
 * become items again only if [structural] says their part of the rollback runs too,
 * and then only those in [covered], if given.
 */
internal class LotReach(
    private val vanished: Set<HolderId>,
    private val structural: Boolean,
    private val covered: Set<HolderId>?,
) {
    fun hasVanished(holder: HolderId): Boolean = holder in vanished

    fun staysBuilt(holder: HolderId): Boolean {
        val built = holder is HolderId.PlacedBlock || holder is HolderId.PlacedEntity
        val reclaimed = structural && (covered == null || holder in covered)
        return built && !reclaimed
    }

    fun canTake(holder: HolderId): Boolean = holder !in vanished && holder !is HolderId.Sink && !staysBuilt(holder)

    fun canUnmake(holder: HolderId): Boolean =
        canTake(holder) && holder !is HolderId.Source && holder !is HolderId.Escrow
}
