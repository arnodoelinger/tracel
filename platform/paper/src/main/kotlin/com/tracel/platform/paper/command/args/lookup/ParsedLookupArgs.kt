package com.tracel.platform.paper.command.args.lookup

import com.tracel.api.addon.QueryPart
import com.tracel.api.history.HistoryQuery
import com.tracel.api.world.LookupArea
import com.tracel.platform.paper.command.args.scope.LookupScope
import net.kyori.adventure.text.Component
import org.bukkit.Location

internal const val LAST_PAGE: Int = Int.MAX_VALUE

/**
 * Parsed lookup arguments.
 */
data class ParsedLookupArgs(
    val users: Set<String> = emptySet(),
    val items: Set<String> = emptySet(),
    val text: String? = null,
    val name: String? = null,
    val entities: Set<String> = emptySet(),
    val notUsers: Set<String> = emptySet(),
    val notItems: Set<String> = emptySet(),
    val notEntities: Set<String> = emptySet(),
    val notActions: Set<String> = emptySet(),
    val actions: Set<String> = emptySet(),
    val since: Long? = null,
    val until: Long? = null,
    val scope: LookupScope? = null,
    val world: String? = null,
    val everywhere: Boolean = false,
    val horizontalOnly: Boolean = false,
    val preview: Boolean = false,
    val structureOnly: Boolean = false,
    val materialOnly: Boolean = false,
    val strict: Boolean = false,
    val confirmed: Boolean = false,
    val natural: Boolean = false,
    val turnings: Boolean = false,
    val all: Boolean = false,
    val each: Boolean = false,
    val page: Int = 1,
    val anchor: Location? = null,
    val command: String = "",
    val errors: List<Component> = emptyList(),
    val parts: List<QueryPart> = emptyList(),
)

/**
 * [query], narrowed by every flag an addon added to the command line, in the order they were typed.
 */
internal fun ParsedLookupArgs.withParts(query: HistoryQuery): HistoryQuery =
    parts.fold(query) { narrowed, part -> narrowed.with(part::narrow) }

internal val ParsedLookupArgs.partsLimitArea: Boolean get() = withParts(HistoryQuery()).area != LookupArea.Server

/**
 * A page the way a command line writes it: a number from 1, or `last`.
 */
internal fun pageOf(value: String): Int? =
    if (value.equals("last", ignoreCase = true)) LAST_PAGE else value.toIntOrNull()?.takeIf { it >= 1 }
