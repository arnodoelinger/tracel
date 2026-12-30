package com.tracel.api.item

/**
 * What makes two stacks the same item.
 *
 * [material] is the `Bukkit` `Material` name.
 *
 * [variant] tells a renamed or enchanted one apart from a plain one, and is `null` for
 * a plain one; wear is not part of it.
 *
 * Get one off a stack with `HistoryReads.kindOf`, or name a plain one with [of].
 *
 * @property material the material, in upper case.
 * @property variant an opaque ID of its name, enchantments and the like. Nothing can be
 * read back from it, and its format may change, so only compare it.
 *
 * @since 1.0.x
 */
public data class ItemKind(public val material: String, public val variant: String? = null) {
    override fun toString(): String = if (variant == null) material else "$material#$variant"

    public companion object {
        /**
         * A plain item of [material], in any case, e.g., `diamond`, `DIAMOND`.
         *
         * @param material the material name.
         */
        @JvmStatic
        public fun of(material: String): ItemKind = ItemKind(material.uppercase())
    }
}
