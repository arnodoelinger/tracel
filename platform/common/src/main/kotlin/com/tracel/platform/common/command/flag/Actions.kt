package com.tracel.platform.common.command.flag

import com.tracel.api.history.ActionKind
import com.tracel.api.history.CauseKind
import com.tracel.api.history.EventKind
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.text.Component

/**
 * What `a:` narrows a search to.
 *
 * [structural] is whether blocks and entities are asked for, [material] is whether items are.
 */
public data class ActionFilter(
    val causes: Set<CauseKind> = emptySet(),
    val worldCauses: Set<CauseKind> = emptySet(),
    val actions: Set<ActionKind> = emptySet(),
    val unknown: List<String> = emptyList(),
    val mixed: Boolean = false,
    val structural: Boolean = true,
    val material: Boolean = true,
    val events: Set<EventKind> = emptySet(),
    val excludedActions: Set<ActionKind> = emptySet(),
    val excludedCauses: Set<CauseKind> = emptySet(),
    val excludedEvents: Set<EventKind> = emptySet(),
) {
    /**
     * Why it cannot be searched by, given the [names] it was made of.
     */
    internal fun problems(names: Set<String>): List<Component> = buildList {
        for (name in unknown) {
            add(tr("common.reason.unknown_action", "name" to name, "known" to Actions.NAMES.joinToString(",")))
        }
        if (mixed) add(tr("common.invalid", "token" to names.joinToString(",")))
    }
}

/**
 * The words `a:` takes.
 */
public object Actions {
    private val ITEM_CAUSES = setOf(
        CauseKind.PLAYER_ACTION,
        CauseKind.HOPPER,
        CauseKind.DISPENSER,
        CauseKind.DROPPER,
        CauseKind.MACHINE,
        CauseKind.BLOCK_BREAK,
        CauseKind.WEAR,
    )

    private val ALIASES = listOf(
        world("block", "block", ActionKind.BLOCK_PLACE, ActionKind.BLOCK_BREAK, ActionKind.BLOCK_CHANGE, ActionKind.BLOCK_GROW),
        world("+block place", "place", ActionKind.BLOCK_PLACE),
        world("-block break", "break", ActionKind.BLOCK_BREAK),
        world("sign", "sign", ActionKind.SIGN_EDIT),
        world("entity", "entity", ActionKind.ENTITY_SPAWN, ActionKind.ENTITY_REMOVE, ActionKind.ENTITY_CHANGE),
        world("+entity", "spawn", ActionKind.ENTITY_SPAWN),
        world("-entity kill", "kill", ActionKind.ENTITY_REMOVE),
        cause("container item inventory", Half.MATERIAL, "container", ITEM_CAUSES),
        cause("craft", Half.MATERIAL, "craft", setOf(CauseKind.CRAFT)),
        Alias(
            names = listOf("click"),
            half = Half.STRUCTURE,
            tip = "click",
            actions = setOf(ActionKind.BLOCK_CLICK),
            events = setOf(EventKind.CLICK),
        ),
        world("grow", null, ActionKind.BLOCK_GROW),
        event("chat", "chat", EventKind.CHAT),
        event("command", "command", EventKind.COMMAND),
        event("session", "session", EventKind.JOIN, EventKind.QUIT),
        event("+session join", "join", EventKind.JOIN),
        event("-session quit", "quit", EventKind.QUIT),
        event("kick", "kick", EventKind.KICK),
        event("death", "death", EventKind.DEATH),
        event("shoot launch", null, EventKind.SHOOT),
        event("hit damage", null, EventKind.HIT),
        event("hurt", "hurt", EventKind.HURT),
        event("set tune", null, EventKind.SET),
        event("pull fish", null, EventKind.PULL),
        cause("natural", Half.BOTH, null, CauseKind.NATURAL_CAUSES),
        event("push", null, EventKind.PUSH),
        event("sleep", null, EventKind.SLEEP),
        event("trade", null, EventKind.TRADE),
        event("teleport", null, EventKind.TELEPORT),
        cause("projectile", Half.BOTH, null, setOf(CauseKind.PROJECTILE)),
        cause("unseen", Half.STRUCTURE, null, setOf(CauseKind.UNSEEN)),
        cause("predates", Half.STRUCTURE, null, setOf(CauseKind.PREDATES)),
        cause("explosion", Half.BOTH, "explosion", setOf(CauseKind.EXPLOSION)),
    )

    private val BY_NAME = ALIASES.flatMap { alias -> alias.names.map { it to alias } }.toMap()

    public val NAMES: List<String> = BY_NAME.keys.toList()

    private class Alias(
        val names: List<String>,
        val half: Half,
        val tip: String? = null,
        val actions: Set<ActionKind> = emptySet(),
        val causes: Set<CauseKind> = emptySet(),
        val events: Set<EventKind> = emptySet(),
    )

    private enum class Half {
        STRUCTURE,
        MATERIAL,
        BOTH,
        EVENT,
    }

    /**
     * The filter for the actions called [names], without those called [excluded].
     */
    public fun parse(names: Set<String>, excluded: Set<String> = emptySet()): ActionFilter {
        val wanted = names.mapNotNull(::find)
        val not = excluded.mapNotNull(::find)
        val [noItems, narrower] = not.partition { it.half == Half.MATERIAL && CauseKind.PLAYER_ACTION in it.causes }
        val worldCauses = wanted.filter { it.half != Half.MATERIAL }.flatMapTo(HashSet()) { it.causes }
        val actions = wanted.flatMapTo(HashSet()) { it.actions }
        val excludedEvents = narrower.flatMapTo(HashSet()) { it.events }
        fun asks(half: Half) = wanted.isEmpty() || wanted.any { it.half == half || it.half == Half.BOTH }
        return ActionFilter(
            causes = wanted.flatMapTo(HashSet()) { it.causes },
            worldCauses = worldCauses,
            actions = actions,
            unknown = (names + excluded).filter { find(it) == null },
            mixed = actions.isNotEmpty() && worldCauses.isNotEmpty(),
            structural = asks(Half.STRUCTURE),
            material = asks(Half.MATERIAL) && noItems.isEmpty(),
            events = wanted.flatMapTo(HashSet()) { it.events } - excludedEvents,
            excludedActions = narrower.flatMapTo(HashSet()) { it.actions },
            excludedCauses = narrower.flatMapTo(HashSet()) { it.causes },
            excludedEvents = excludedEvents,
        )
    }

    internal fun tip(name: String): Component =
        BY_NAME[name]?.tip?.let { tr("suggest.action.$it") } ?: Component.text(name)

    private fun world(names: String, tip: String?, vararg actions: ActionKind) = Alias(
        names = names.split(' '),
        half = Half.STRUCTURE,
        tip = tip,
        actions = actions.toSet(),
    )

    private fun event(names: String, tip: String?, vararg events: EventKind) = Alias(
        names = names.split(' '),
        half = Half.EVENT,
        tip = tip,
        events = events.toSet(),
    )

    private fun cause(name: String, half: Half, tip: String?, causes: Set<CauseKind>) = Alias(
        names = name.split(' '),
        half = half,
        tip = tip,
        causes = causes,
    )

    private fun find(name: String): Alias? {
        BY_NAME[name.lowercase()]?.let { return it }
        ActionKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return world(name, null, it) }
        return CauseKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.let { cause(name, Half.BOTH, null, setOf(it)) }
    }
}
