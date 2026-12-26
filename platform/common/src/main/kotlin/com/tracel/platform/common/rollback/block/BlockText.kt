package com.tracel.platform.common.rollback.block

/**
 * The name of the block this state is of: `minecraft:chest`.
 */
public val String.blockName: String get() = substringBefore('[')

/**
 * What the [property] of this state is, or `null` if it has none.
 */
public fun String.property(property: String): String? {
    val from = placeOf(property) ?: return null
    return substring(from, endOf(from))
}

/**
 * This state with [property] set to [value]. The same if it has none.
 */
public fun String.with(property: String, value: Any): String {
    val from = placeOf(property) ?: return this
    return replaceRange(from, endOf(from), value.toString())
}

private fun String.placeOf(property: String): Int? {
    var at = indexOf('[')
    while (at in 0..<lastIndex) {
        if (startsWith(property, at + 1) && getOrNull(at + 1 + property.length) == '=') return at + property.length + 2
        at = indexOf(',', at + 1)
    }
    return null
}

private fun String.endOf(from: Int): Int = indexOfAny(charArrayOf(',', ']'), from).let { if (it < 0) length else it }
