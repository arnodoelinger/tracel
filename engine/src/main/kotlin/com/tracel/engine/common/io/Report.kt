package com.tracel.engine.common.io

import java.util.logging.Logger

private const val INDENT = "  "
public const val MOST_NAMED: Int = 5

/**
 * The logger of [T]. A server shows it as `Tracel/ClassName`.
 */
public inline fun <reified T : Any> logOf(): Logger = Logger.getLogger("com.tracel.${T::class.java.simpleName}")

/**
 * [trouble] and [what] it is this time, then what is known about it,
 * a line for each of [details].
 */
public fun Logger.report(
    trouble: Trouble,
    what: String,
    vararg details: Pair<String, Any?>,
    failure: Throwable? = null,
) {
    val lines = details.flatMap { [name, value] ->
        when {
            value == null -> emptyList()
            value !is List<*> -> listOf("$name: $value")
            value.size == 1 -> listOf("$name: ${value.single().toString().replaceFirstChar(Char::lowercase)}")
            else -> buildList {
                add("$name:")
                value.take(MOST_NAMED).mapTo(this) { "$INDENT$it" }
                if (value.size > MOST_NAMED) add("${INDENT}And ${value.size - MOST_NAMED} more")
            }
        }
    }
    val head = "${trouble.label}: $what"
    log(trouble.level, (listOf(head) + lines.map { "$INDENT$it" }).joinToString("\n"), failure)
}
