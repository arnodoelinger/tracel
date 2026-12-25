package com.tracel.api.item

import com.tracel.api.Unstable

/**
 * An item stack as the server has it: an `ItemStack` of `Paper` or of `Fabric`.
 *
 * `api-paper` and `api-fabric` wrap and unwrap it: `stack.game` and `item.stack`.
 *
 * @since 1.0.x
 */
@Unstable
public data class GameItem(public val native: Any)
