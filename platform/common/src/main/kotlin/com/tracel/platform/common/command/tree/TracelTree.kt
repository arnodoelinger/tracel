package com.tracel.platform.common.command.tree

import com.mojang.brigadier.suggestion.Suggestion
import com.mojang.brigadier.suggestion.Suggestions
import com.tracel.platform.common.command.helpCommand
import com.tracel.platform.common.util.text.asMessage
import com.tracel.platform.common.util.text.words

private val PRESET_WORDS = listOf("list", "show", "add", "delete", "share", "unshare")
public val ROOTS: List<String> = listOf("tracel", "tr")

internal val SHOWN: List<String> = listOf("lookup", "inspect", "rollback", "near", "see", "scrub", "preset", "status", "data", "help")

// Run by a click in a lookup, not by hand
private val HIDDEN = setOf("tp", "peek")

/**
 * `/tracel` made of [branches], with its help.
 */
public fun tracelTree(branches: List<Branch>, version: String, authors: List<String>): Branch {
    val help = helpCommand(
        branches = branches,
        version = version,
        authors = authors,
    )
    val root = Branch(ROOTS.first()).apply { help.work?.let(::run) }
    for (branch in branches) root += branch
    // No branches: there is nothing to help with while Tracel is stopped
    if (branches.any { it.name != "developer" }) root += help
    return root
}

/**
 * The permission the typed [command] needs, if it is one of ours and [caller] lacks it.
 */
public fun Branch.lacking(command: String, caller: Caller): Permission? {
    val typed = words(command.lowercase().removePrefix("/"))
    if (typed.firstOrNull()?.removePrefix("tracel:") !in ROOTS) return null
    return children.firstOrNull { it.name == typed.getOrNull(1) }?.permission?.takeUnless(caller::may)
}

/**
 * [suggestions] for the typed [command] in the order we want them: `Brigadier` sorts words
 * of one level by name. Flags go before the subcommands next to them.
 */
public fun inOrder(command: String, suggestions: Suggestions): Suggestions {
    val typed = command.trimStart().removePrefix("/").lowercase().split(' ')
    if (typed.size < 2 || typed.first() !in ROOTS) return suggestions
    val order = when (typed.drop(1).dropLast(1)) {
        emptyList<String>() -> SHOWN
        listOf("preset") -> PRESET_WORDS
        else -> emptyList()
    }
    fun placeOf(found: Suggestion): Int {
        val place = if (found is Placed) found.place else order.indexOf(found.text.lowercase())
        return if (place < 0) Int.MAX_VALUE else place
    }

    val ordered = suggestions.list.filterNot { order == SHOWN && it.text in HIDDEN }.sortedBy(::placeOf)
    return if (ordered == suggestions.list) suggestions else Suggestions(suggestions.range, ordered)
}

/**
 * [suggestions] for the typed [command] with what the subcommands do, where the game
 * dropped it on the way.
 */
public fun Branch.explained(command: String, suggestions: Suggestions): Suggestions {
    val typed = command.trimStart().removePrefix("/").lowercase().split(' ')
    if (typed.size < 2 || typed.first() !in ROOTS) return suggestions
    val branch = at(typed.drop(1).dropLast(1)) ?: return suggestions
    val explained = suggestions.list.map { found ->
        val tooltip = branch.children.firstOrNull { it.takes == null && it.name == found.text }?.tooltip
        if (found.tooltip != null || tooltip == null) found else Suggestion(found.range, found.text, tooltip.asMessage())
    }
    return Suggestions(suggestions.range, explained)
}
