package com.tracel.platform.paper.command.args.action

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.event.EventKind
import com.tracel.engine.model.world.ActionKind

/**
 * Parses the `action:` / `a:` flag's alias / enum names into an [ActionFilter].
 */
object ActionArgument {
    val NAMES: List<String> = ALIASES.flatMap { it.names }.distinct()

    /**
     * Parse action.
     */
    fun parse(names: Set<String>, excluded: Set<String> = emptySet()): ActionFilter =
        included(names).without(excluded)

    private fun ActionFilter.without(names: Set<String>): ActionFilter {
        if (names.isEmpty()) return this
        val causes = mutableSetOf<CauseKind>()
        val actions = mutableSetOf<ActionKind>()
        val events = mutableSetOf<EventKind>()
        val unknown = mutableListOf<String>()
        var items = true
        for (raw in names) {
            val alias = ALIAS_BY_NAME[raw.lowercase()]
            val action = raw.toEnumOrNull<ActionKind>()
            val cause = raw.toEnumOrNull<CauseKind>()
            when {
                alias != null && alias.half == Half.MATERIAL && CauseKind.PLAYER_ACTION in alias.causes -> items = false
                alias != null -> {
                    causes += alias.causes
                    actions += alias.actions
                    events += alias.events
                }

                action != null -> actions += action
                cause != null -> causes += cause
                else -> unknown += raw
            }
        }
        return copy(
            unknown = this.unknown + unknown,
            material = material && items,
            events = this.events - events,
            excludedActions = actions,
            excludedCauses = causes,
            excludedEvents = events,
        )
    }

    private fun included(names: Set<String>): ActionFilter {
        if (names.isEmpty()) return ActionFilter()

        val causes = mutableSetOf<CauseKind>()
        val worldCauses = mutableSetOf<CauseKind>()
        val actions = mutableSetOf<ActionKind>()
        val unknown = mutableListOf<String>()
        val halves = mutableSetOf<Half>()
        val events = mutableSetOf<EventKind>()

        for (raw in names) {
            val alias = ALIAS_BY_NAME[raw.lowercase()]
            if (alias != null) {
                causes += alias.causes
                if (alias.half != Half.MATERIAL) worldCauses += alias.causes
                actions += alias.actions
                events += alias.events
                halves += alias.half
                continue
            }

            val cause = raw.toEnumOrNull<CauseKind>()
            val action = raw.toEnumOrNull<ActionKind>()
            when {
                action != null -> {
                    actions += action
                    halves += Half.STRUCTURE
                }

                cause != null -> {
                    causes += cause
                    worldCauses += cause
                    halves += Half.BOTH
                }

                else -> unknown += raw
            }
        }

        if (halves.isEmpty()) return ActionFilter(causes, worldCauses, actions, unknown)

        return ActionFilter(
            causes = causes,
            worldCauses = worldCauses,
            actions = actions,
            unknown = unknown,
            mixed = actions.isNotEmpty() && worldCauses.isNotEmpty(),
            structural = Half.STRUCTURE in halves || Half.BOTH in halves,
            material = Half.MATERIAL in halves || Half.BOTH in halves,
            events = events,
        )
    }

    private inline fun <reified T : Enum<T>> String.toEnumOrNull(): T? =
        runCatching { enumValueOf<T>(uppercase()) }.getOrNull()
}
