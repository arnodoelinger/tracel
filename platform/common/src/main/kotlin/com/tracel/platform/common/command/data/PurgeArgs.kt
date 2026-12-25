package com.tracel.platform.common.command.data

import com.tracel.api.admin.PurgeCategory
import com.tracel.platform.common.command.flag.SuggestLists
import com.tracel.platform.common.command.tree.Suggestion
import com.tracel.platform.common.util.text.rank
import com.tracel.platform.common.util.text.splitTrailing
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.parseDuration
import net.kyori.adventure.text.Component

private val FILTERS = listOf(CATEGORY, OLDER, WORLD, PLAYER)
private val CATEGORIES = PurgeCategory.entries.associateBy { it.name.lowercase() }

private const val CATEGORY = "category"
private const val OLDER = "older"
private const val WORLD = "world"
private const val PLAYER = "player"
private const val ALL = "all"
private const val CONFIRM = "#confirm"

/**
 * What `/tracel data purge` was told: `category blocks,items older 30d world nether`.
 */
public data class PurgeArgs(
    val everything: Boolean = false,
    val categories: Set<PurgeCategory> = emptySet(),
    val olderMillis: Long? = null,
    val world: String? = null,
    val player: String? = null,
    val confirmed: Boolean = false,
    val errors: List<Component> = emptyList(),
) {
    internal val isEmpty: Boolean get() = !everything && !filtered
    internal val filtered: Boolean
        get() = categories.isNotEmpty() || olderMillis != null || world != null || player != null
}

/**
 * Reads [tokens], and keeps what is wrong with them.
 */
internal fun parsePurge(tokens: List<String>): PurgeArgs {
    var args = PurgeArgs()
    val errors = ArrayList<Component>()
    val seen = HashSet<String>()
    val rest = ArrayDeque(tokens)
    while (rest.isNotEmpty()) {
        val token = rest.removeFirst()
        when (val word = token.lowercase()) {
            CONFIRM -> args = args.copy(confirmed = true)
            ALL -> args = args.copy(everything = true)
            in FILTERS -> {
                val value = rest.firstOrNull()?.takeUnless { it.lowercase() in FILTERS || it == CONFIRM }
                if (value == null) {
                    errors += tr("purge.reason.needs_value", "flag" to word)
                    continue
                }
                val _ = rest.removeFirst()
                if (!seen.add(word)) errors += tr("purge.reason.twice", "flag" to word)
                args = args.with(word, value, errors)
            }

            else -> errors += tr("common.invalid", "token" to token)
        }
    }
    if (args.everything && args.filtered) errors += tr("purge.reason.all_alone")
    return args.copy(errors = errors)
}

/**
 * Tab completion for a [line] of filters. [known] are the players who are not here now.
 */
internal fun suggestPurge(line: String, lists: SuggestLists, known: List<String> = emptyList()): List<Suggestion> {
    val [previous, current] = splitTrailing(line)
    val used = previous.map { it.lowercase() }
    return when (used.lastOrNull()) {
        CATEGORY -> {
            val done = current.substringBeforeLast(',', "")
            val taken = done.lowercase().split(',')
            rank(CATEGORIES.keys.filter { it !in taken }, current.substringAfterLast(',')).map {
                Suggestion(if (done.isEmpty()) it else "$done,$it", tr("purge.suggest.category.$it"), tail = it)
            }
        }

        OLDER -> spans(current)
        WORLD -> rank(lists.worldNames, current).map { Suggestion(it, tr("suggest.world", "name" to it)) }
        PLAYER -> rank(lists.onlinePlayers, current).map { Suggestion(it, tr("suggest.online")) } +
                rank(known - lists.onlinePlayers.toSet(), current, limit = 20).map { Suggestion(it, tr("suggest.seen")) }

        else -> {
            val words = buildList {
                addAll(FILTERS.filter { it !in used })
                if (used.isEmpty()) add(ALL)
                if (used.isNotEmpty() && ALL !in used && CONFIRM !in used) add(CONFIRM)
            }
            rank(words, current).map { Suggestion(it, tr("purge.suggest.${it.removePrefix("#")}")) }
        }
    }
}

private fun PurgeArgs.with(filter: String, value: String, errors: MutableList<Component>): PurgeArgs = when (filter) {
    WORLD -> copy(world = value)
    PLAYER -> copy(player = value)
    OLDER -> {
        val millis = parseDuration(value.lowercase())?.takeIf { it > 0 }
        if (millis == null) errors += tr("purge.reason.bad_older", "value" to value)
        copy(olderMillis = millis ?: olderMillis)
    }

    else -> {
        val [known, unknown] = value.split(',').filter(String::isNotBlank).partition { it.lowercase() in CATEGORIES }
        errors += unknown.map { tr("purge.reason.unknown_category", "name" to it) }
        copy(categories = categories + known.map { CATEGORIES.getValue(it.lowercase()) })
    }
}

private fun spans(typed: String): List<Suggestion> {
    val amount = typed.toLongOrNull()
    val spans = if (amount != null) listOf("h", "d", "w").map { "$amount$it" } else rank(listOf("1d", "7d", "14d", "30d", "90d"), typed)
    val nouns = mapOf('h' to "hour", 'd' to "day", 'w' to "week")
    return spans.map { span ->
        val noun = nouns.getValue(span.last())
        val tip = tr("suggest.ago", "span" to tr("suggest.span.$noun", "count" to span.dropLast(1).toLong()))
        Suggestion(span, tip, tail = if (amount == null) null else span.takeLast(1))
    }
}
