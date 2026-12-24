package com.tracel.engine.capture.material.craft

import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey

/**
 * What the server saw of a craft: a click, and the player's pockets a tick later.
 */
public class PlayerCraft(
    public val player: HolderId,
    public val ingredients: List<Ingredient>,
    public val recipeMakes: String?,
    public val pockets: Map<ItemKey, Long>,
    public val changes: List<HolderDelta>?,
    public val thrown: List<HolderDelta>,
    public val damage: Int?,
)
