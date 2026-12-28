package com.tracel.platform.common.lookup.line

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.api.actor.Actor
import com.tracel.api.actor.PlayerMode
import com.tracel.api.history.*
import com.tracel.api.item.ItemHolder
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ContentHash
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.namesMaterial
import com.tracel.platform.common.api.ApiConversions
import com.tracel.platform.common.api.addon.Extensions
import com.tracel.platform.common.api.history.Actors
import com.tracel.platform.common.capture.AirBlock
import com.tracel.platform.common.server.game
import com.tracel.platform.common.util.concurrent.ExpiringMap
import com.tracel.platform.common.util.text.*
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * One line per recorded change: lookup, the inspector and rollback previews all read the same.
 */
public object ChangeLinePresenter {
    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
    private val HIT = Regex("""^(.+?)(?: with (\S+))? \(([\d.]+) (?i:hp)(?:, ([\d.]+) left)?\)$""")
    private val BEACON = Regex("""^beacon (\S+) (\S+)$""")
    private val COMPASS = Regex("""^compass (\S+)$""")
    private val STAND = Regex("""^stand (\S+) (\S+) (\S+)$""")
    private val FRAME = Regex("""^frame (put|took|rotated) (\S+)$""")
    private val TRADE = Regex("""^(\S+) x(\d+) for (.+) with (\S+)$""")
    private val PRICE = Regex("""^(\S+) x(\d+)$""")

    private val phrases: Cache<PhraseKey, Phrase> = Caffeine.newBuilder().maximumSize(16_384).build()
    private val causeTexts = ConcurrentHashMap<CauseKind, String>()

    private const val UNKNOWN_TIME = "??:??"
    private const val FALLING = "falling_"
    private val MELTING = setOf("icicle", "snow", "ice", "frosted_ice")

    // Asked once a row; a rename shows up within a minute
    private val names = ExpiringMap<UUID, String>(ttl = 60_000L, capacity = 16_384)

    private data class ChangeKey(
        val by: Any,
        val cause: CauseKind,
        val action: ActionKind,
        val before: String,
        val after: String,
        val rolled: Boolean,
        val sign: String?,
    )

    private class FlowPart(
        val flow: ItemFlow,
        val act: ItemPresenter.Act,
        val doer: Actor?,
        val cause: CauseKind,
        val id: String,
        val family: ItemPresenter.Family?,
        val rolledAt: Long?,
        val stack: LineKey,
    )

    private class Phrase(
        val verb: Component,
        val title: String,
        val what: Component,
        val whatText: String,
        val from: Component? = null,
        val to: Component? = null,
        val brief: ((room: Int) -> Component)? = null,
    )

    private data class PhraseKey(
        val action: ActionKind,
        val byEntity: Boolean,
        val before: String,
        val after: String,
        val beforeId: String,
        val afterId: String,
        val beforeText: String?,
        val afterText: String?,
    )

    /**
     * What an event says. [brief] is for a row it does not fit in, [tip] for the hover of such a row.
     */
    private class Said(
        val row: Component,
        val brief: ((room: Int) -> Component)? = null,
        val tip: Component? = null,
        val reason: Component? = null,
    )

    private enum class Half { FIRST, SECOND }

    /**
     * A change kept for rollback only.
     */
    public fun isKeptOnly(record: EntityRecord): Boolean =
        record.action == ActionKind.ENTITY_CHANGE && leashName(record) == null

    /**
     * A block that only became another block, with no name for it in [TransitionPresenter]: crops, doors, redstone. Noise.
     */
    public fun isUnnamedChange(record: BlockRecord): Boolean {
        if (record.action != ActionKind.BLOCK_CHANGE) return false
        if (airLike(record.before) || airLike(record.after)) return false
        return TransitionPresenter.of(record.before, record.after, byEntity(record)) == null
    }

    /**
     * The line of the log for a block [record]: what happened, who did it, when and where.
     */
    internal fun logged(record: BlockRecord, facts: ActorFacts): LoggedLine = line(record, facts, phrase(record))

    /**
     * The line of the log for an entity [record]: what happened, who did it, when and where.
     */
    internal fun logged(record: EntityRecord, facts: ActorFacts): LoggedLine = line(record, facts, phrase(record))

    /**
     * What stacking sees of a block [record]: the same key [logged] stacks by, with no text built.
     */
    internal fun key(record: BlockRecord): LineKey = blockKey(record, null)

    /**
     * What stacking sees of an entity [record].
     */
    internal fun key(record: EntityRecord): LineKey = entityKey(record)

    /**
     * The line of the log for [event]: who said, typed, joined, or disconnected.
     */
    internal fun logged(event: EventRecord, facts: ActorFacts): LoggedLine {
        val verb = when (event.kind) {
            EventKind.CHAT -> "said"
            EventKind.COMMAND -> "ran"
            EventKind.JOIN -> "joined"
            EventKind.QUIT -> "left"
            EventKind.DEATH -> "died"
            EventKind.SHOOT -> "shot"
            EventKind.HIT -> "hit"
            EventKind.CLICK -> "clicked"
            EventKind.SET -> "set"
            EventKind.PULL -> "pulled"
            EventKind.PUSH -> "pushed"
            EventKind.SLEEP -> "slept"
            EventKind.TRADE -> "traded"
            EventKind.TELEPORT -> "teleported"
            EventKind.CUSTOM -> "did"
            EventKind.HURT -> "hurt"
            EventKind.KICK -> "kicked"
            EventKind.RENAME -> "renamed"
            EventKind.RAID -> "raided"
            EventKind.TAME -> "tamed"
            EventKind.NAME -> "named"
            EventKind.MOUNT -> "mounted"
            EventKind.POSITION -> "passed"
            EventKind.RESPAWN -> "respawned"
        }
        val raw = rawText(event)
        val said = said(event.kind, raw)
        val by = by(event)
        val stack = eventKey(event, raw)
        return LoggedLine(
            millis = stack.millis,
            key = stack.key,
            mark = when (event.kind) {
                EventKind.JOIN, EventKind.RESPAWN -> ItemPresenter.PLUS
                EventKind.QUIT, EventKind.DEATH, EventKind.KICK -> ItemPresenter.MINUS
                else -> tr("common.mark.said")
            },
            who = who(by, CauseKind.PLAYER_ACTION, facts),
            verb = lower("lookup.verb.$verb"),
            whoText = whoText(by, CauseKind.PLAYER_ACTION, facts),
            whatText = { said.row.plainEnglish() },
            title = verb,
            what = { said.row },
            reason = said.reason,
            tip = said.tip,
            brief = said.brief,
            at = event.place,
            mode = modeOf(by, event.at, facts),
            whose = (by as? Actor.Player)?.uuid,
        )
    }

    /**
     * What stacking sees of an [event].
     */
    internal fun key(event: EventRecord): LineKey = eventKey(event, rawText(event))

    /**
     * The item lines of one transaction's [flows], all of one cause, one actor, one moment: what was put, taken,
     * dropped, crafted.
     */
    internal fun logged(
        flows: List<ItemFlow>,
        items: Set<String>,
        everything: Boolean,
        facts: ActorFacts,
    ): List<LoggedLine> = parts(flows, items, everything, facts).map { part ->
        (val at, val place, val amount) = part.flow
        val act = part.act
        val id = part.id
        val name = NamePresenter.of(id)
        val family = part.family
        val delta = if (family == null) 0 else if (act.name == family.plus) amount else -amount
        LoggedLine(
            millis = part.stack.millis,
            key = part.stack.key,
            mark = act.mark,
            who = act.by?.let(::tr) ?: who(part.doer, part.cause, facts),
            verb = lower("lookup.verb.${act.name}"),
            whoText = act.by?.let { tr(it).plainEnglish() } ?: whoText(part.doer, part.cause, facts),
            whatText = { total -> "$total ${NamePresenter.pretty(id)}" },
            title = act.name,
            what = { total -> quantity(total, name) },
            quantity = amount,
            at = place ?: (act.place as? ItemHolder.Container)?.place,
            mode = modeOf(part.doer, at, facts),
            net = family?.let { LineNet(it, delta, name, id) },
            visit = part.stack.visit,
            rolledAt = part.rolledAt,
            counted = part.stack.counted,
            pairs = part.stack.pairs,
        )
    }

    /**
     * What stacking sees of the item lines [logged] would make of [flows]: the same ones, the same keys.
     */
    internal fun keys(flows: List<ItemFlow>, items: Set<String>, everything: Boolean, facts: ActorFacts): List<LineKey> =
        parts(flows, items, everything, facts).map { it.stack }

    /**
     * [lines] as a text file in the language of [locale]: what the pages show, with the whole time instead of how long ago.
     */
    public fun document(lines: List<String>, more: Boolean, command: String, nowMillis: Long, locale: Locale): String {
        val made = tr("lookup.file.made", "time" to STAMP.format(Instant.ofEpochMilli(nowMillis)), "n" to lines.size)
        val head = buildList {
            add(tr("lookup.file.title").plain(locale) + if (command.isEmpty()) "" else ": /tracel $command")
            add(made.plain(locale))
            add("")
        }
        val tail = if (more) listOf("", tr("lookup.file.more").plain(locale)) else emptyList()
        return buildList {
            addAll(head)
            addAll(lines)
            addAll(tail)
        }.joinToString("\n")
    }

    /**
     * The lookup row for [stack]: a repeat shows once, with a count.
     */
    internal fun row(stack: LineStack, nowMillis: Long): Component {
        val entry = stack.first
        val since = agoText(nowMillis - entry.millis)
        // Changed before Tracel was here: nobody knows when, but the column stays as wide
        val ago = if (entry.predates) tr("lookup.ago.y", "n" to "00") else since
        val times = if (stack.count > 1) tr("lookup.times", "n" to superscript(stack.count)) else Component.empty()
        val at = entry.at
        val net = entry.net
        val verbName = netVerb(stack)
        val mark = when {
            net == null -> entry.mark
            stack.net > 0 -> ItemPresenter.PLUS
            stack.net < 0 -> ItemPresenter.MINUS
            else -> ItemPresenter.BOTH
        }
        val hover = buildList {
            if (entry.from != null) add(tr("lookup.hover.turned", "from" to entry.from, "to" to entry.to))
            entry.reason?.let { add(tr("common.label.reason", "reason" to it)) }
            if (stack.count > 1 && net != null) {
                add(
                    tr(
                        "lookup.net",
                        "plus" to tr("lookup.verb.${net.family.plus}"),
                        "gained" to stack.gained,
                        "minus" to lower("lookup.verb.${net.family.minus}"),
                        "lost" to stack.lost,
                        "first" to agoText(nowMillis - stack.oldest),
                        "last" to ago,
                    )
                )
            } else if (stack.count > 1) {
                add(
                    tr(
                        "lookup.title",
                        "verb" to tr("lookup.verb.${entry.title}"),
                        "n" to stack.count,
                        "first" to agoText(nowMillis - stack.oldest),
                        "last" to ago
                    )
                )
            }
            if (entry.predates) add(tr("lookup.hover.predates"))
            else add(tr("lookup.hover.time", "time" to STAMP.format(Instant.ofEpochMilli(entry.millis))))
            if (entry.unseen) add(tr("lookup.hover.unseen"))
            entry.rolledAt?.let {
                add(
                    tr(
                        "lookup.hover.rolled_back",
                        "time" to STAMP.format(Instant.ofEpochMilli(it)),
                        "ago" to agoText(nowMillis - it)
                    )
                )
            }
            if (at != null) add(tr("lookup.hover.coords", "at" to "${at.x}, ${at.y}, ${at.z}"))
            entry.mode?.let { add(tr("lookup.hover.mode", "mode" to tr("lookup.mode.${it.name.lowercase()}"))) }
            if (at != null) {
                add(Component.empty())
                add(tr("lookup.hover.teleport"))
            }
        }
        val verb = verbName?.let { lower("lookup.verb.$it") } ?: entry.verb
        val total =
            if (net == null) stack.quantity else if (stack.net != 0L) kotlin.math.abs(stack.net) else stack.gained
        val full = if (net == null) entry.what(stack.quantity) else netted(net, stack)
        val label = if (net == null) entry.whatText(stack.quantity) else "$total ${NamePresenter.pretty(net.material)}"
        val suffix = if (stack.count > 1) " ${superscript(stack.count)}⋆" else ""
        val fixed = Glyphs.width("${ago.plainEnglish()} X ${entry.whoText} ${verb.plainEnglish()} ") + Glyphs.width(suffix)
        val room = Glyphs.LINE - fixed
        val brief = entry.brief?.takeIf { Glyphs.width(label) > room }
        val what = brief?.invoke(room) ?: full
        val shown =
            if (brief == null) hover else {
                val head = entry.tip ?: full.colorIfAbsent(NamedTextColor.WHITE)
                if (entry.from != null) listOf(head) + hover else listOf(head, Component.empty()) + hover
            }
        val row = Component.text()
            .append(ago.colorIfAbsent(NamedTextColor.GRAY)).append(Component.space())
            .append(mark).append(Component.space())
            .append(
                Component.text()
                    .append(entry.who).append(Component.space())
                    .append(verb.colorIfAbsent(NamedTextColor.GRAY)).append(Component.space())
                    .append(what).append(times)
                    .build()
                    .decoration(TextDecoration.STRIKETHROUGH, entry.rolledAt != null)
            )
            .build()
            .hoverEvent(HoverEvent.showText(newlines(shown)))
        return if (at == null) row else row.clickEvent(ClickEvent.runCommand("/tracel tp ${at.world} ${at.x} ${at.y} ${at.z}"))
    }

    /**
     * @return the display component for a given holder ID.
     */
    public fun holder(holder: HolderId, facts: ActorFacts = Actors.none): Component = when (holder) {
        is HolderId.Block -> tr("holder.block", "x" to holder.x, "y" to holder.y, "z" to holder.z)
        is HolderId.PlacedBlock -> tr("holder.block", "x" to holder.x, "y" to holder.y, "z" to holder.z)
        is HolderId.Player -> tr("holder.player", "name" to playerName(holder.uuid))
        is HolderId.Entity -> entity(holder.uuid, facts)
        is HolderId.PlacedEntity -> tr("holder.placed_entity", "uuid" to holder.uuid)
        is HolderId.Plugin -> tr("holder.plugin", "name" to holder.name)
        is HolderId.Custom -> Component.text(Extensions.live.name(holder))
        else -> Component.text(holder.toString())
    }

    /**
     * @return the position string for the given coordinates.
     */
    public fun at(x: Int, y: Int, z: Int): String = "$x, $y, $z"

    /**
     * One line of the text file for [stack], in the language of [locale].
     */
    internal fun plain(stack: LineStack, locale: Locale): String {
        val entry = stack.first
        val net = entry.net
        val verb = netVerb(stack)?.let { lower("lookup.verb.$it") } ?: entry.verb
        val what = if (net == null) entry.what(stack.quantity) else netted(net, stack)
        val since = STAMP.format(Instant.ofEpochMilli(stack.oldest))
        val time = if (entry.predates) UNKNOWN_TIME else STAMP.format(Instant.ofEpochMilli(entry.millis))
        val parts = listOfNotNull(
            entry.who,
            verb,
            what,
            entry.reason?.let { Component.textOfChildren(Component.text("("), it, Component.text(")")) },
            if (stack.count > 1) tr("lookup.file.repeat", "n" to stack.count, "since" to since) else null,
            entry.at?.let { (val x, val y, val z) -> tr("lookup.file.place", "at" to "$x,$y,$z") },
        )
        return "$time ${parts.joinToString(" ") { it.plain(locale) }}"
    }

    private fun by(record: HistoryRecord): Actor? = record.actor?.takeUnless { it == Actor.Natural }

    private fun blockKey(record: BlockRecord, phrase: Phrase?): LineKey {
        val sign = if (record.action == ActionKind.SIGN_EDIT) (phrase ?: phrase(record)).whatText else null
        val half = halfOf(record)
        return LineKey(
            millis = record.at.toEpochMilli(),
            key = ChangeKey(
                by(record) ?: record.cause, record.cause, record.action, id(record.before), id(record.after),
                record.rolledBack != null, sign,
            ),
            visit = null,
            counted = half != Half.SECOND,
            pairs = half != null,
        )
    }

    private fun entityKey(record: EntityRecord): LineKey = LineKey(
        millis = record.at.toEpochMilli(),
        key = ChangeKey(
            by(record) ?: record.cause, record.cause, record.action, record.type, "", record.rolledBack != null, null,
        ),
        visit = null,
        counted = true,
        pairs = false,
    )

    private fun line(record: BlockRecord, facts: ActorFacts, phrase: Phrase): LoggedLine {
        val rolledAt = record.rolledBack?.toEpochMilli()
        val stack = blockKey(record, phrase)
        return LoggedLine(
            millis = stack.millis,
            key = stack.key,
            mark = when {
                record.cause == CauseKind.UNSEEN || record.cause == CauseKind.PREDATES -> ItemPresenter.UNSEEN
                phrase.title == "placed" -> ItemPresenter.PLUS
                else -> mark(record.action)
            },
            who = who(by(record), record.cause, facts),
            verb = phrase.verb,
            whoText = whoText(by(record), record.cause, facts),
            whatText = { phrase.whatText },
            title = phrase.title,
            what = { phrase.what },
            from = phrase.from,
            to = phrase.to,
            brief = phrase.brief,
            at = record.place,
            mode = modeOf(by(record), record.at, facts),
            rolledAt = rolledAt,
            counted = stack.counted,
            pairs = stack.pairs,
            unseen = record.cause == CauseKind.UNSEEN,
            predates = record.cause == CauseKind.PREDATES,
        )
    }

    private fun line(record: EntityRecord, facts: ActorFacts, phrase: Phrase): LoggedLine {
        val rolledAt = record.rolledBack?.toEpochMilli()
        val stack = entityKey(record)
        return LoggedLine(
            millis = stack.millis,
            key = stack.key,
            mark = mark(record.action),
            who = who(by(record), record.cause, facts),
            verb = phrase.verb,
            whoText = whoText(by(record), record.cause, facts),
            whatText = { phrase.whatText },
            title = phrase.title,
            what = { phrase.what },
            from = phrase.from,
            to = phrase.to,
            brief = phrase.brief,
            at = record.place,
            mode = modeOf(by(record), record.at, facts),
            rolledAt = rolledAt,
            counted = stack.counted,
            pairs = stack.pairs,
        )
    }

    private fun eventKey(event: EventRecord, raw: String): LineKey =
        LineKey(event.at.toEpochMilli(), listOf(by(event), event.kind, raw), null, counted = true, pairs = false)

    private fun said(kind: EventKind, raw: String): Said = when (kind) {
        EventKind.SHOOT, EventKind.PULL, EventKind.PUSH, EventKind.TAME, EventKind.MOUNT -> Said(NamePresenter.entity(raw))
        EventKind.HIT -> HIT.matchEntire(raw)?.let(::hit) ?: typed(raw)
        EventKind.HURT -> HIT.matchEntire(raw)?.let(::hurt) ?: typed(raw)
        EventKind.KICK -> kick(raw)
        EventKind.NAME -> named(raw)
        EventKind.JOIN, EventKind.RAID, EventKind.RESPAWN -> Said(Component.empty())
        EventKind.CLICK, EventKind.SLEEP -> Said(NamePresenter.of(raw))
        EventKind.TRADE -> TRADE.matchEntire(raw)?.let(::deal) ?: typed(raw)
        EventKind.DEATH -> Said(killer(raw))
        EventKind.TELEPORT -> Said(NamePresenter.of(raw).named("teleport", raw))
        EventKind.SET -> edit(raw) ?: Said(setting(raw))
        EventKind.CUSTOM -> Said(Extensions.live.eventLine(raw))
        else -> typed(raw)
    }

    private fun typed(raw: String) = Said(Component.text(raw), brief = { Component.text(Glyphs.clip(raw, it)) })

    private fun killer(raw: String): Component {
        if (raw.any(Char::isUpperCase)) return Component.text(raw)
        val id = raw.replace(' ', '_')
        if (id.startsWith(FALLING)) return tr("lookup.death.falling", "block" to NamePresenter.of(id.removePrefix(FALLING)))
        return NamePresenter.entity(id).named("death", id)
    }

    // The game has names for mobs and blocks, the rest is in the language files
    private fun Component.named(section: String, id: String): Component =
        this as? TranslatableComponent
            ?: Component.translatable("${Messages.PREFIX}lookup.$section.$id", NamePresenter.pretty(id))

    private fun cut(start: Component) = { _: Int -> Component.textOfChildren(start, Component.text("...")) }

    private fun rawText(event: EventRecord): String {
        val name = event.name
        val place = event.place
        return when {
            event.kind == EventKind.CUSTOM && name != null -> ApiConversions.customText(name, event.text)
            event.kind == EventKind.POSITION && place != null -> at(place.x, place.y, place.z)
            else -> event.text.orEmpty()
        }
    }

    private fun parts(flows: List<ItemFlow>, items: Set<String>, everything: Boolean, facts: ActorFacts): List<FlowPart> {
        (val cause, val rolledBack) = flows.firstOrNull() ?: return emptyList()
        val rolledAt = rolledBack?.toEpochMilli()
        if (cause.isBookkeeping || (cause == CauseKind.WEAR && !everything)) return emptyList()
        val unseen = flows.filter { mint ->
            mint.kind == FlowKind.MINT && isPlayer(mint.to) && flows.any { out ->
                out !== mint && out.from == mint.to && out.item == mint.item && out.amount >= mint.amount
            }
        }
        return flows.mapNotNull { flow ->
            if (items.isNotEmpty() && items.none { namesItem(keyOf(flow), it) }) return@mapNotNull null
            if (unseen.any { it === flow }) return@mapNotNull null
            val act = (if (cause == CauseKind.WEAR) ItemPresenter.Act(
                "damaged",
                ItemPresenter.BOTH
            ) else ItemPresenter.of(cause, flow, everything, byMachine(cause), playlist = cause == CauseKind.MACHINE))
                ?: return@mapNotNull null
            val doer = by(flow) ?: listOf(flow.from, flow.to).firstOrNull(::isPlayer)?.let {
                Actor.Player((it as ItemHolder.Player).uuid)
            }
            val place = act.place as? ItemHolder.Container
            val id = itemId(flow)
            val family = ItemPresenter.family(act.name)
            val visit = if (family?.container == true) (doer as? Actor.Player)?.let {
                facts.visitStart(it.uuid, flow.at)?.toEpochMilli()
            } else null
            val key = if (visit != null) listOf(doer, "visit", visit, id, rolledAt != null)
            else listOf(doer ?: cause, family?.name ?: act.name, id, place, rolledAt != null)
            FlowPart(flow, act, doer, cause, id, family, rolledAt, LineKey(flow.at.toEpochMilli(), key, visit, true,
                pairs = false
            ))
        }
    }

    private fun isPlayer(holder: ItemHolder): Boolean = holder is ItemHolder.Player && !holder.stash

    private fun keyOf(flow: ItemFlow): ItemKey = ItemKey(flow.item.material, flow.item.variant?.let(::ContentHash))

    private fun setting(raw: String): Component {
        fun effect(id: String) = if (id == "none") tr("lookup.none") else NamePresenter.effect(id)
        BEACON.matchEntire(raw)?.let { found ->
            val [primary, secondary] = found.destructured
            return Component.empty()
                .append(NamePresenter.of("beacon"))
                .append(Component.text(": "))
                .append(effect(primary))
                .append(Component.text(", "))
                .append(effect(secondary))
        }
        COMPASS.matchEntire(raw)?.let { found ->
            val [target] = found.destructured
            return Component.empty()
                .append(NamePresenter.of("compass"))
                .append(Component.text(": "))
                .append(NamePresenter.of(target))
        }
        return Component.text(raw)
    }

    private fun edit(raw: String): Said? {
        FRAME.matchEntire(raw)?.let { found ->
            val [what, item] = found.destructured
            val start = Component.textOfChildren(NamePresenter.entity("item_frame"), Component.text(": "))
            return Said(start.append(tr("lookup.edit.frame_$what", "item" to NamePresenter.of(item))), cut(start))
        }
        STAND.matchEntire(raw)?.let { found ->
            val [slot, put, took] = found.destructured
            val where = tr("lookup.slot.$slot")
            val parts = buildList {
                if (put != "none") add(tr("lookup.edit.put", "item" to NamePresenter.of(put), "slot" to where))
                if (took != "none") add(tr("lookup.edit.took", "item" to NamePresenter.of(took), "slot" to where))
            }
            val start = Component.textOfChildren(NamePresenter.entity("armor_stand"), Component.text(": "))
            return Said(start.append(parts.joined()), cut(start))
        }
        return null
    }

    private fun deal(found: MatchResult): Said {
        val [item, amount, price, trader] = found.destructured
        val paid = price.split(", ").mapNotNull(PRICE::matchEntire)
        val start = Component.textOfChildren(NamePresenter.of(item), Component.text(" x$amount "))
        var row = start
            .append(tr("lookup.deal.for"))
            .append(Component.space())
        paid.forEachIndexed { index, part ->
            if (index > 0) row = row.append(Component.text(", "))
            row = row.append(NamePresenter.of(part.groupValues[1])).append(Component.text(" x${part.groupValues[2]}"))
        }
        row = row.append(Component.space())
            .append(tr("lookup.deal.with"))
            .append(Component.space())
            .append(NamePresenter.entity(trader))
        return Said(row, cut(start))
    }

    private fun byMachine(cause: CauseKind): Boolean =
        cause == CauseKind.HOPPER || cause == CauseKind.DROPPER || cause == CauseKind.DISPENSER ||
                cause == CauseKind.MACHINE

    private fun hit(found: MatchResult): Said {
        val [victim, projectile, damage, remaining] = found.destructured
        val hp = when (remaining) {
            "" -> tr("lookup.hit.damage", "damage" to damage)
            "0.0" -> tr("lookup.hit.kill", "damage" to damage)
            else -> tr("lookup.hit.left", "damage" to damage, "left" to remaining)
        }
        val name = player(victim) ?: NamePresenter.entity(victim)
        val tail = if (projectile.isEmpty()) Component.textOfChildren(hp, Component.text(")"))
        else Component.textOfChildren(NamePresenter.entity(projectile), Component.text(", "), hp, Component.text(")"))
        return blow(name, tail)
    }

    private fun hurt(found: MatchResult): Said {
        val [cause, _, damage, remaining] = found.destructured
        val hp = if (remaining == "0.0") tr("lookup.hit.deadly", "damage" to damage)
        else tr("lookup.hit.left", "damage" to damage, "left" to remaining)
        return blow(player(cause) ?: killer(cause), Component.textOfChildren(hp, Component.text(")")))
    }

    private fun kick(raw: String): Said {
        val by = raw.substringBefore(": ")
        return Said(
            row = player(by) ?: if (by == "server" || by == "console") tr("lookup.kick.$by") else NamePresenter.of(by),
            reason = raw.substringAfter(": ", "").takeIf(String::isNotEmpty)?.let(Component::text),
        )
    }

    private fun named(raw: String): Said {
        val start = Component.textOfChildren(NamePresenter.entity(raw.substringBefore(' ')), Component.text(": "))
        return Said(start.append(Component.text(raw.substringAfter(' '))), cut(start))
    }

    private fun player(name: String): Component? = if (name.startsWith("@")) Component.text(name.drop(1)) else null

    private fun blow(name: Component, tail: Component) = Said(
        row = Component.textOfChildren(name, Component.text(" ("), tail),
        brief = cut(name),
        tip = Component.textOfChildren(
            name.colorIfAbsent(NamedTextColor.WHITE),
            Component.text(" (", NamedTextColor.GRAY),
            tail.color(NamedTextColor.GRAY),
        ),
    )

    private fun modeOf(by: Actor?, at: Instant, facts: ActorFacts): PlayerMode? =
        (by as? Actor.Player)?.let { facts.mode(it.uuid, at) }

    private fun whoText(by: Actor?, cause: CauseKind, facts: ActorFacts): String = when (by) {
        is Actor.Player -> if (cause == CauseKind.PROJECTILE) who(by, cause, facts).plainEnglish() else playerName(by.uuid)
        is Actor.Entity -> facts.entityType(by.uuid)?.toString()?.let(NamePresenter::pretty)
            ?: who(by, cause, facts).plainEnglish()

        // Rendering a translation per row is what made a big lookup crawl; the world and blocks say the same every time
        null, Actor.Natural -> causeTexts.getOrPut(cause) { who(by, cause, facts).plainEnglish() }
        else -> who(by, cause, facts).plainEnglish()
    }

    private fun who(by: Actor?, cause: CauseKind, facts: ActorFacts): Component =
        when (by) {
            null if cause == CauseKind.UNSEEN -> tr("lookup.unseen")
            null if cause == CauseKind.PREDATES -> tr("lookup.predates")
            else -> (by as? Actor.Player)?.let { player ->
                val name = Component.text(playerName(player.uuid))
                if (cause == CauseKind.PROJECTILE) Component.textOfChildren(name, lower("common.via.projectile")) else name
            }
                ?: by?.let { actor(it, facts) } ?: tr("lookup.cause.${cause.name.lowercase()}")
        }

    private fun actor(actor: Actor, facts: ActorFacts): Component = when (actor) {
        is Actor.Player -> tr("holder.player", "name" to playerName(actor.uuid))
        is Actor.Entity -> entity(actor.uuid, facts)
        is Actor.Block -> tr("holder.block", "x" to actor.place.x, "y" to actor.place.y, "z" to actor.place.z)
        is Actor.Plugin -> tr("holder.plugin", "name" to actor.name)
        is Actor.Addon -> Component.text(Extensions.live.name(HolderId.Custom(actor.kind.toString(), actor.id)))
        Actor.Natural -> Component.empty()
    }

    private fun quantity(total: Long, item: Component): Component =
        Component.textOfChildren(Component.text(total), Component.space(), item)

    private fun netted(net: LineNet, stack: LineStack): Component {
        val total = if (stack.net != 0L) kotlin.math.abs(stack.net) else stack.gained
        return quantity(total, net.item)
    }

    private fun netVerb(stack: LineStack): String? =
        stack.first.net?.let { if (stack.net > 0) it.family.plus else if (stack.net < 0) it.family.minus else "shuffled" }

    private fun phrase(record: EntityRecord): Phrase {
        val blown = record.action == ActionKind.ENTITY_REMOVE && record.cause == CauseKind.EXPLOSION
        val shot = record.action == ActionKind.ENTITY_REMOVE && record.cause == CauseKind.PROJECTILE
        val name = leashName(record) ?: when {
            blown -> "blown"
            shot -> "shot_down"
            record.action == ActionKind.ENTITY_REMOVE && game.lives(record.type) -> "killed"
            else -> verbName(record.action)
        }
        return Phrase(
            lower("lookup.verb.$name"),
            name,
            NamePresenter.entity(record.type),
            NamePresenter.pretty(record.type)
        )
    }

    // A phrase is immutable and a lookup repeats the same few, so each is built once
    private fun phrase(record: BlockRecord): Phrase {
        val sign = record.action == ActionKind.SIGN_EDIT
        val key = PhraseKey(
            record.action, byEntity(record), record.before, record.after, id(record.before), id(record.after),
            if (sign) record.beforeText else null, if (sign) record.afterText else null,
        )
        return phrases.get(key) { phraseOf(record, key.beforeId, key.afterId) }
    }

    private fun phraseOf(record: BlockRecord, before: String, after: String): Phrase {
        val named = TransitionPresenter.of(record.before, record.after, byEntity(record))
        val from = NamePresenter.of(before)
        val to = NamePresenter.of(after)
        val plain = verbName(record.action)
        return when {
            // What bone meal grew reads the same whether it was a flower or a crop going up a stage
            record.action == ActionKind.BLOCK_CLICK || record.action == ActionKind.BLOCK_GROW -> Phrase(
                lower("lookup.verb.$plain"),
                plain,
                to,
                NamePresenter.pretty(after)
            )

            record.action == ActionKind.SIGN_EDIT -> sign(record, to, after)

            record.action == ActionKind.BLOCK_PLACE -> Phrase(
                lower("lookup.verb.$plain"),
                plain,
                to,
                NamePresenter.pretty(after)
            )

            airLike(record.after) -> {
                val gone = goneVerb(record, before, plain)
                Phrase(lower("lookup.verb.$gone"), gone, from, NamePresenter.pretty(before))
            }

            airLike(record.before) -> Phrase(lower("lookup.verb.placed"), "placed", to, NamePresenter.pretty(after))
            named != null -> Phrase(
                lower("lookup.verb.${named.key}"),
                named.key,
                if (named.result) to else from,
                NamePresenter.pretty(if (named.result) after else before)
            )

            before == after -> Phrase(lower("lookup.verb.updated"), "updated", to, NamePresenter.pretty(after))
            else -> Phrase(lower("lookup.verb.placed"), "placed", to, NamePresenter.pretty(after), from, to)
        }
    }

    private fun byEntity(record: BlockRecord): Boolean =
        record.cause == CauseKind.ENTITY_ACTION || record.actor is Actor.Entity

    private fun sign(record: BlockRecord, name: Component, after: String): Phrase {
        val was = record.beforeText
        val now = record.afterText
        val shown = if (now.isNullOrEmpty()) name
        else Component.textOfChildren(name, Component.text(": "), Component.text(now, NamedTextColor.GRAY))
        val plain = NamePresenter.pretty(after) + if (now.isNullOrEmpty()) "" else ": $now"
        return Phrase(
            lower("lookup.verb.edited"),
            "edited",
            shown,
            plain,
            from = Component.text(was?.ifEmpty { "-" } ?: "?"),
            to = Component.text(now?.ifEmpty { "-" } ?: "?"),
            brief = now?.takeIf(String::isNotEmpty)?.let { text ->
                val room = Glyphs.width("${NamePresenter.pretty(after)}: ");
                { Component.textOfChildren(name, Component.text(": "), Component.text(Glyphs.clip(text, it - room), NamedTextColor.GRAY)) }
            },
        )
    }

    private fun halfOf(record: BlockRecord): Half? {
        if (record.action != ActionKind.BLOCK_PLACE) return null
        val after = record.after
        return when {
            "part=head" in after || "half=upper" in after -> Half.SECOND
            "part=foot" in after || "half=lower" in after -> Half.FIRST
            else -> null
        }
    }

    private fun itemId(flow: ItemFlow): String = Extensions.live.names.item(keyOf(flow)) ?: flow.item.material

    private fun namesItem(key: ItemKey, wanted: String): Boolean =
        key.material.namesMaterial(wanted) || Extensions.live.names.item(key).equals(wanted, ignoreCase = true)

    // What the block is called: its material, or what a lens sees in it
    private fun id(data: String): String = Extensions.live.names.block(data) ?: data.substringBefore('[')

    private fun airLike(data: String): Boolean = AirBlock.entries.any { it.id == data }

    private fun goneVerb(record: BlockRecord, before: String, plain: String): String = when {
        record.cause == CauseKind.PROJECTILE -> "shot_down"
        record.cause == CauseKind.NATURAL && before.removePrefix("minecraft:") in MELTING -> "melted"
        record.action == ActionKind.BLOCK_CHANGE -> "broke"
        else -> plain
    }

    private fun superscript(n: Int): String = n.toString().map { "⁰¹²³⁴⁵⁶⁷⁸⁹"[it - '0'] }.joinToString("")

    private fun mark(action: ActionKind): Component = when (action) {
        ActionKind.BLOCK_PLACE, ActionKind.ENTITY_SPAWN, ActionKind.BLOCK_GROW -> ItemPresenter.PLUS
        ActionKind.BLOCK_BREAK, ActionKind.ENTITY_REMOVE -> ItemPresenter.MINUS
        else -> ItemPresenter.BOTH
    }

    private fun entity(uuid: UUID, facts: ActorFacts): Component {
        val kind = facts.entityType(uuid)?.toString()
        val name = if (kind != null) NamePresenter.entity(kind) else tr("holder.entity_gone")
        return name.hoverEvent(HoverEvent.showText(Component.text(uuid.toString())))
    }

    private fun verbName(action: ActionKind): String = when (action) {
        ActionKind.BLOCK_PLACE -> "placed"
        ActionKind.BLOCK_BREAK -> "broke"
        ActionKind.BLOCK_CHANGE -> "changed"
        ActionKind.SIGN_EDIT -> "edited"
        ActionKind.ENTITY_SPAWN -> "spawned"
        ActionKind.ENTITY_REMOVE -> "removed"
        ActionKind.ENTITY_CHANGE -> "altered"
        ActionKind.BLOCK_CLICK -> "clicked"
        ActionKind.BLOCK_GROW -> "grew"
    }

    private fun leashName(record: EntityRecord): String? = when {
        !record.leashedBefore && record.leashedAfter -> "leashed"
        record.leashedBefore && !record.leashedAfter -> "unleashed"
        else -> null
    }

    private fun playerName(uuid: UUID): String = names[uuid] ?: (
            runCatching { game.playerName(uuid) }.getOrNull() ?: uuid.toString()
            ).also { names.put(uuid, it) }
}
