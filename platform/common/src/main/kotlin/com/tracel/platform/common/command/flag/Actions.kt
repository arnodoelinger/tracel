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
            add(tr("common.reason.unknown_action", "name" to name, "known" to Actions.MAIN_NAMES.joinToString(",")))
        }
        if (mixed) add(tr("common.invalid", "token" to names.joinToString(",")))
    }
}

/**
 * The words `a:` takes.
 */
public object Actions {
    private val COMINGS = arrayOf(EventKind.JOIN, EventKind.QUIT, EventKind.KICK, EventKind.DEATH, EventKind.RESPAWN)

    private val ITEM_CAUSES = setOf(
        CauseKind.PLAYER_ACTION,
        CauseKind.HOPPER,
        CauseKind.DISPENSER,
        CauseKind.DROPPER,
        CauseKind.MACHINE,
        CauseKind.BLOCK_BREAK,
        CauseKind.WEAR,
        CauseKind.EAT,
        CauseKind.ENCHANT,
        CauseKind.ANVIL,
        CauseKind.TOTEM,
    )

    private val ALIASES = listOf(
        world("block", ActionKind.BLOCK_PLACE, ActionKind.BLOCK_BREAK, ActionKind.BLOCK_CHANGE, ActionKind.BLOCK_GROW),
        world("+block place", ActionKind.BLOCK_PLACE),
        world("-block break", ActionKind.BLOCK_BREAK),
        cause("item container", Half.MATERIAL, ITEM_CAUSES),
        world("entity", ActionKind.ENTITY_SPAWN, ActionKind.ENTITY_REMOVE, ActionKind.ENTITY_CHANGE),
        world("+entity spawn", ActionKind.ENTITY_SPAWN),
        world("-entity kill", ActionKind.ENTITY_REMOVE),
        cause("explosion", Half.BOTH, setOf(CauseKind.EXPLOSION)),
        Alias(
            names = listOf("click"),
            half = Half.STRUCTURE,
            actions = setOf(ActionKind.BLOCK_CLICK),
            events = setOf(EventKind.CLICK),
        ),
        world("sign", ActionKind.SIGN_EDIT),

        event("session", EventKind.JOIN, EventKind.QUIT),
        event("+session join", EventKind.JOIN),
        event("-session quit", EventKind.QUIT),
        event("chat", EventKind.CHAT),
        event("command", EventKind.COMMAND),

        event("death", EventKind.DEATH),
        event(INVENTORY, *COMINGS),
        event(ENDER_CHEST, *COMINGS),
        event("hit damage", EventKind.HIT),
        event("hurt", EventKind.HURT),
        event("shoot launch", EventKind.SHOOT),
        event("teleport", EventKind.TELEPORT),
        event(
            "position trail",
            EventKind.POSITION, EventKind.JOIN, EventKind.QUIT, EventKind.TELEPORT, EventKind.DEATH, EventKind.RESPAWN,
        ),
        event("respawn", EventKind.RESPAWN),
        event("kick", EventKind.KICK),
        event("rename", EventKind.RENAME),

        cause("craft", Half.MATERIAL, setOf(CauseKind.CRAFT)),
        cause("enchant", Half.MATERIAL, setOf(CauseKind.ENCHANT)),
        cause("anvil", Half.MATERIAL, setOf(CauseKind.ANVIL)),
        cause("eat drink", Half.MATERIAL, setOf(CauseKind.EAT)),
        cause("totem", Half.MATERIAL, setOf(CauseKind.TOTEM)),
        event("trade", EventKind.TRADE),

        event("tame", EventKind.TAME),
        event("mount ride", EventKind.MOUNT),
        event("name nametag", EventKind.NAME),
        event("sleep", EventKind.SLEEP),
        event("raid", EventKind.RAID),
        event("pull fish", EventKind.PULL),
        event("push", EventKind.PUSH),
        event("set tune", EventKind.SET),

        cause("natural", Half.BOTH, CauseKind.NATURAL_CAUSES),
        world("grow", ActionKind.BLOCK_GROW),
        cause("projectile", Half.BOTH, setOf(CauseKind.PROJECTILE)),
        cause("unseen", Half.STRUCTURE, setOf(CauseKind.UNSEEN)),
        cause("predates", Half.STRUCTURE, setOf(CauseKind.PREDATES)),
    )

    private val BY_NAME = ALIASES.flatMap { alias -> alias.names.map { it to alias } }.toMap()

    internal val MAIN_NAMES: List<String> = ALIASES.map { it.names.first() }
    public val NAMES: List<String> = BY_NAME.keys.toList()

    internal const val INVENTORY: String = "inventory"
    internal const val ENDER_CHEST: String = "ender_chest"
    private class Alias(
        val names: List<String>,
        val half: Half,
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
        BY_NAME[name]?.let { tr("suggest.action.${it.names.first { name -> name.first().isLetter() }}") } ?: Component.text(name)

    internal fun leavesTraces(name: String): Boolean = BY_NAME[name]?.events.isNullOrEmpty()

    private fun world(names: String, vararg actions: ActionKind) = Alias(
        names = names.split(' '),
        half = Half.STRUCTURE,
        actions = actions.toSet(),
    )

    private fun event(names: String, vararg events: EventKind) = Alias(
        names = names.split(' '),
        half = Half.EVENT,
        events = events.toSet(),
    )

    private fun cause(names: String, half: Half, causes: Set<CauseKind>) = Alias(
        names = names.split(' '),
        half = half,
        causes = causes,
    )

    private fun find(name: String): Alias? {
        BY_NAME[name.lowercase()]?.let { return it }
        ActionKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return world(name, it) }
        return CauseKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.let { cause(name, Half.BOTH, setOf(it)) }
    }
}
