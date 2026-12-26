package com.tracel.api.item

import com.tracel.api.Unstable

/**
 * An item stack as the server has it: the `ItemStack` of `Paper`, or of the game itself with mods.
 *
 * `api-paper` and `api-mod` wrap and unwrap it: `stack.game` and `item.stack`.
 *
 * @since 1.0.x
 */
@Unstable
public data class GameItem(public val native: Any)
