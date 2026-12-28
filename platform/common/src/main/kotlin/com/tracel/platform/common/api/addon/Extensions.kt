package com.tracel.platform.common.api.addon

import com.tracel.api.addon.ActorKind
import com.tracel.api.addon.CustomEventType
import com.tracel.api.addon.InspectLines
import com.tracel.api.addon.ItemHolderType
import com.tracel.api.addon.QueryFlag
import com.tracel.api.addon.RollbackStep
import com.tracel.api.item.GameItem
import com.tracel.api.world.BlockPlace
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.PreflightResult
import com.tracel.engine.model.rollback.Unreachable
import com.tracel.platform.common.command.tree.AddonFlag
import com.tracel.platform.common.util.text.titleWords
import net.kyori.adventure.text.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Logger

/**
 * Everything addons registered, for the parts of `Tracel` that ask: lookups,
 * the inspector, rollbacks. Registering is the addon context's job; this only keeps it.
 */
public class Extensions(private val logger: Logger = Logger.getLogger("com.tracel.Extensions")) {
    public val names: AddonNames = AddonNames(logger)
    public val rollbacks: RollbackNews = RollbackNews(logger)
    public val addonFlags: Collection<AddonFlag>
        get() = flags.values.map { [flag, addon] -> AddonFlag(flag, addon) }

    internal val holders = Shelf<ItemHolderType<*>>("Holder type")
    internal val events = Shelf<CustomEventType<*>>("Event type")
    internal val reversibles = Shelf<BoundReversible>("Reversible event type")
    internal val actors = Shelf<ActorKind>("Actor kind")
    internal val flags = Shelf<Pair<QueryFlag, String>>("Flag")
    internal val inspectors = Rack<(BlockPlace, InspectLines) -> Unit>()

    @Volatile
    public var reservedFlags: Set<String> = emptySet()

    /**
     * [id]'s holder, or `null` when its addon is gone or the ID no longer decodes.
     */
    public fun holder(id: HolderId.Custom): BoundHolder? {
        val type = holders[id.kind] ?: return null
        return logger.asking("holder ${id.kind}") { bind(type, id.id) }
    }

    /**
     * How lookups name [id], as actor or as holder; `unknown <kind>` once nobody knows it.
     */
    public fun name(id: HolderId.Custom): String {
        actors[id.kind]?.let { kind -> return logger.asking("actor ${id.kind}") { kind.display(id.id) } ?: id.id }
        if (id.kind in holders) return "${id.kind.substringAfter(':').titleWords('_', '-', '/')} ${id.id}"
        return unknown(id.kind)
    }

    /**
     * The lookup line for a custom event's stored [raw] text: what its type shows,
     * or `unknown <name>`.
     */
    public fun eventLine(raw: String): Component {
        val name = raw.substringBefore(' ')
        val rest = raw.substringAfter(' ', "")
        val type = events[name] ?: return Component.text(unknown(name))
        return logger.asking("event $name") { line(type, rest) } ?: Component.text(rest)
    }

    /**
     * What `@OnInspect` handlers add for a click on [place].
     */
    public fun inspect(place: BlockPlace): List<Component> {
        val lines = ArrayList<Component>()
        val sink = object : InspectLines {
            override fun add(line: Component) {
                lines += line
            }
        }
        for (handler in inspectors.all) logger.asking("inspect") { handler(place, sink) }
        return lines
    }

    private fun <I : Any> bind(type: ItemHolderType<I>, text: String): BoundHolder? {
        val id = type.decode(text) ?: return null
        return BoundHolder(type.place(id), { type.read(id) }, { slot, item -> type.write(id, slot, item) })
    }

    private fun <T : Any> line(type: CustomEventType<T>, text: String): Component? = EventText.read(type, text)?.let(type::line)

    private fun unknown(kind: String) = "unknown $kind"

    companion {
        public val live: Extensions = Extensions()
    }
}

/**
 * An addon's holder with its ID decoded, ready to read and write.
 */
public class BoundHolder(
    public val place: BlockPlace?,
    private val reading: () -> List<GameItem?>?,
    private val writing: (Int, GameItem?) -> Unit,
) {
    public fun read(): List<GameItem?>? = reading()

    public fun write(slot: Int, item: GameItem?): Unit = writing(slot, item)
}

/**
 * A reversible event type with its addon's guard: [tell] decodes a stored record
 * and has the addon take it back or do it again, on the addon's own lane, then says
 * whether it went through.
 */
internal class BoundReversible(
    private val guard: AddonGuard,
    private val tellNow: (undone: Boolean, step: RollbackStep, text: String) -> Boolean,
) {
    fun tell(undone: Boolean, step: RollbackStep, text: String, done: (Boolean) -> Unit): Unit =
        guard.later("reversible ${if (undone) "undo" else "redo"} ${step.id}") { done(tellNow(undone, step, text)) }
}

/**
 * How a registered event type's record is stored after its name: `@<version> <payload>`,
 * or `@<version>! <payload>` for one a rollback takes back through its addon.
 */
public object EventText {
    private val STORED = Regex("""@(\d+)(!?) (.*)""", RegexOption.DOT_MATCHES_ALL)

    public fun join(version: Int, payload: String, reversible: Boolean = false): String =
        "@$version${if (reversible) "!" else ""} $payload"

    /**
     * Whether [text] was written by a reversible type, so a rollback must take it back outside the world.
     */
    public fun isReversible(text: String): Boolean = STORED.matchEntire(text)?.groupValues?.get(2) == "!"

    /**
     * What [type] makes of a stored [text], or `null` when it is not one of its own.
     */
    internal fun <T : Any> read(type: CustomEventType<T>, text: String): T? {
        val [_, version, _, payload] = STORED.matchEntire(text)?.groupValues ?: return null
        return version.toIntOrNull()?.let { type.decode(it, payload) }
    }
}

/**
 * Things registered by name, one per name. Each [put] hands back what takes it off again.
 */
internal class Shelf<V : Any>(private val what: String) {
    private val items = ConcurrentHashMap<String, V>()

    val values: Collection<V> get() = items.values

    operator fun get(key: String): V? = items[key]

    operator fun contains(key: String): Boolean = items.containsKey(key)

    /**
     * Puts [value] under [key]; a taken [key] throws.
     */
    fun put(key: String, value: V): AutoCloseable {
        require(items.putIfAbsent(key, value) == null) { "$what \"$key\" is already registered." }
        return AutoCloseable { items.remove(key, value) }
    }
}

/**
 * Things registered in order, any number of them. [onChange] runs after every add and removal.
 */
internal class Rack<V : Any>(private val onChange: () -> Unit = {}) {
    val all: List<V>; field = CopyOnWriteArrayList<V>()

    fun add(value: V): AutoCloseable {
        all += value
        onChange()
        return AutoCloseable {
            if (all.removeIf { it === value }) onChange()
        }
    }
}

/**
 * A container whose addon is gone cannot be put back, and putting back everything else
 * would leave the rollback half done.
 *
 * So nothing is.
 */
public fun preflightAddons(
    deltas: Map<HolderId, Map<ItemKey, Long>>,
    known: (HolderId.Custom) -> Boolean = { it.kind in Extensions.live.holders },
): PreflightResult {
    val orphan = deltas.keys.filterIsInstance<HolderId.Custom>().firstOrNull { !known(it) } ?: return PreflightResult.Ok
    return Unreachable(orphan, "the addon that keeps ${orphan.kind} is not installed.")
}
