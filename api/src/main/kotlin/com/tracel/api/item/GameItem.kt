package com.tracel.api.item

/**
 * An item stack as the server has it: the `ItemStack` of `Paper`, or of the game itself with mods.
 *
 * `api-paper` and `api-mod` wrap and unwrap it: `stack.game` and `item.stack`.
 *
 * @property native the stack itself, not a copy.
 *
 * @since 1.0.x
 */
public data class GameItem(public val native: Any)
