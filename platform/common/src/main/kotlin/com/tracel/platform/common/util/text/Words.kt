package com.tracel.platform.common.util.text

private val WHITESPACE = Regex("\\s+")

/**
 * [line] cut at spaces.
 */
public fun words(line: String?): List<String> = line.orEmpty().trim().split(WHITESPACE).filter { it.isNotEmpty() }

/**
 * The finished words of [line], and the one still being typed.
 */
public fun splitTrailing(line: String): Pair<List<String>, String> =
    words(line.substringBeforeLast(' ', "")) to line.substringAfterLast(' ')

/**
 * The [names] that match [typed]: the exact one, then those that start with it,
 * then those that contain it.
 */
public fun rank(names: List<String>, typed: String, limit: Int = Int.MAX_VALUE): List<String> {
    if (typed.isEmpty()) return names.take(limit)
    val needle = typed.lowercase()
    return names
        .filter { needle in it.lowercase() }
        .sortedWith(
            compareBy(
                { if (it.lowercase() == needle) 0 else if (it.lowercase().startsWith(needle)) 1 else 2 },
                { it.length },
                { it },
            ),
        )
        .take(limit)
}
