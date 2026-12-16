package com.tracel.platform.paper.command.presenter.line

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.annotations.Unstable
import com.tracel.api.actor.Actor
import com.tracel.api.history.ActionKind
import com.tracel.api.history.ActorFacts
import com.tracel.api.history.BlockRecord
import com.tracel.api.history.CauseKind
import com.tracel.api.history.EntityRecord
import com.tracel.api.history.EventKind
import com.tracel.api.history.EventRecord
import com.tracel.api.history.FlowKind
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.ItemFlow
import com.tracel.api.item.ItemHolder
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ContentHash
import com.tracel.model.item.ItemKey
import com.tracel.model.item.namesMaterial
import com.tracel.platform.paper.api.addon.Extensions
import com.tracel.platform.paper.api.read.Actors
import com.tracel.platform.paper.api.read.ApiConversions
import com.tracel.platform.paper.cartridges.common.AirBlock
import com.tracel.platform.paper.command.presenter.ItemPresenter
import com.tracel.platform.paper.command.presenter.NamePresenter
import com.tracel.platform.paper.command.presenter.support.Glyphs
import com.tracel.platform.paper.util.concurrent.ExpiringMap
import com.tracel.platform.paper.util.text.agoText
import com.tracel.platform.paper.util.text.lower
import com.tracel.platform.paper.util.text.newlines
import com.tracel.platform.paper.util.text.plainEnglish
import com.tracel.platform.paper.util.text.tr
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.GameMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * One line per recorded change: lookup, the inspector and rollback previews all read the same.
 */
internal object ChangeLinePresenter {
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

    private enum class Half { FIRST, SECOND }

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

    private class Deal(val text: String, val row: Component)

    private class Blow(val text: String, val row: Component, val tip: Component)

    /**
     * A change kept for rollback only.
     */
    fun isKeptOnly(record: EntityRecord): Boolean =
        record.action == ActionKind.ENTITY_CHANGE && leashName(record) == null

    /**
     * A block that only became another block, with no name for it in [TransitionPresenter]: crops, doors, redstone. Noise.
     */
    fun isUnnamedChange(record: BlockRecord): Boolean {
        if (record.action != ActionKind.BLOCK_CHANGE) return false
        if (airLike(record.before) || airLike(record.after)) return false
        return TransitionPresenter.of(record.before, record.after, byEntity(record)) == null
    }

    /**
     * The line of the log for a block [record]: what happened, who did it, when and where.
     */
    @Unstable
    fun logged(record: BlockRecord, facts: ActorFacts): LoggedLine = line(record, facts, phrase(record))

    /**
     * The line of the log for an entity [record]: what happened, who did it, when and where.
     */
    @Unstable
    fun logged(record: EntityRecord, facts: ActorFacts): LoggedLine = line(record, facts, phrase(record))

    /**
     * What stacking sees of a block [record]: the same key [logged] stacks by, with no text built.
     */
    fun key(record: BlockRecord): LineKey = blockKey(record, null)

    /**
     * What stacking sees of an entity [record].
     */
    fun key(record: EntityRecord): LineKey = entityKey(record)

    /**
     * The line of the log for [event]: who said, typed, joined, or disconnected.
     */
    fun logged(event: EventRecord, facts: ActorFacts): LoggedLine {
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
        }
        val raw = rawText(event)
        val text = eventText(event, raw)
        val shown: Component = when (event.kind) {
            EventKind.SHOOT, EventKind.PULL, EventKind.PUSH -> NamePresenter.entity(raw)
            EventKind.HIT -> HIT.matchEntire(raw)?.let { hit(it).row } ?: Component.text(raw)
            EventKind.CLICK, EventKind.SLEEP -> NamePresenter.of(raw)
            EventKind.TRADE -> TRADE.matchEntire(raw)?.let { deal(it).row } ?: Component.text(raw)
            EventKind.DEATH -> Component.text(capitalized(raw))
            EventKind.SET -> edit(raw)?.second ?: setting(raw)
            EventKind.CUSTOM -> Extensions.live.eventLine(raw)
            else -> Component.text(raw)
        }
        val by = by(event)
        val stack = eventKey(event, text)
        return LoggedLine(
            millis = stack.millis,
            key = stack.key,
            mark = when (event.kind) {
                EventKind.JOIN -> ItemPresenter.PLUS
                EventKind.QUIT, EventKind.DEATH -> ItemPresenter.MINUS
                else -> tr("common.mark.said")
            },
            who = who(by, CauseKind.PLAYER_ACTION, facts),
            verb = lower("lookup.verb.$verb"),
            whoText = whoText(by, CauseKind.PLAYER_ACTION, facts),
            whatText = { text },
            title = verb,
            what = { shown },
            tip = if (event.kind == EventKind.HIT) HIT.matchEntire(raw)?.let { hit(it).tip } else null,
            at = event.place,
            mode = modeOf(by, event.at, facts),
        )
    }

    /**
     * What stacking sees of an [event].
     */
    fun key(event: EventRecord): LineKey = eventKey(event, eventText(event, rawText(event)))

    /**
     * The item lines of one transaction's [flows], all of one cause, one actor, one moment: what was put, taken,
     * dropped, crafted.
     */
    fun logged(
        flows: List<ItemFlow>,
        items: Set<String>,
        everything: Boolean,
        facts: ActorFacts,
    ): List<LoggedLine> = parts(flows, items, everything, facts).map { part ->
        val flow = part.flow
        val act = part.act
        val id = part.id
        val name = NamePresenter.of(id)
        val family = part.family
        val delta = if (family == null) 0 else if (act.name == family.plus) flow.amount else -flow.amount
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
            quantity = flow.amount,
            at = flow.place ?: (act.place as? ItemHolder.Container)?.place,
            mode = modeOf(part.doer, flow.at, facts),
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
    fun keys(flows: List<ItemFlow>, items: Set<String>, everything: Boolean, facts: ActorFacts): List<LineKey> =
        parts(flows, items, everything, facts).map { it.stack }

    /**
     * [lines] as a text file: what the pages show, with the whole time instead of how long ago.
     */
    fun document(lines: List<String>, more: Boolean, command: String, nowMillis: Long): String {
        val head = buildList {
            add("Tracel lookup${if (command.isEmpty()) "" else ": /tracel $command"}")
            add("Made ${STAMP.format(Instant.ofEpochMilli(nowMillis))}, ${lines.size} lines, newest first")
            add("")
        }
        val tail = if (more) listOf("", "... and older lines more") else emptyList()
        return (head + lines + tail).joinToString("\n")
    }

    /**
     * The lookup row for [stack]: a repeat shows once, with a count.
     */
    fun row(stack: LineStack, nowMillis: Long): Component {
        val entry = stack.first
        val since = agoText(nowMillis - entry.millis)
        // Changed before Tracel was here: nobody knows when
        val ago = if (entry.predates) Component.text(UNKNOWN_TIME) else since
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
        val clipped = Glyphs.width(label) > Glyphs.LINE - fixed
        val what = if (!clipped) full else Component.text(Glyphs.clip(label, Glyphs.LINE - fixed))
        val shown =
            if (!clipped) hover else {
                val head = entry.tip ?: Component.text(label, NamedTextColor.WHITE)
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
    fun holder(holder: HolderId, facts: ActorFacts = Actors.none): Component = when (holder) {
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
    fun at(x: Int, y: Int, z: Int): String = "$x, $y, $z"

    /**
     * One line of the text file for [stack].
     */
    fun plain(stack: LineStack): String {
        val entry = stack.first
        val net = entry.net
        val verb = netVerb(stack)?.let { lower("lookup.verb.$it").plainEnglish() } ?: entry.verb.plainEnglish()
        val what = if (net == null) entry.whatText(stack.quantity)
        else "${if (stack.net != 0L) kotlin.math.abs(stack.net) else stack.gained} ${NamePresenter.pretty(net.material)}"
        val repeat =
            if (stack.count > 1) " (x${stack.count} since ${STAMP.format(Instant.ofEpochMilli(stack.oldest))})" else ""
        val place = entry.at?.let { " at ${it.x},${it.y},${it.z}" }.orEmpty()
        val time = if (entry.predates) UNKNOWN_TIME else STAMP.format(Instant.ofEpochMilli(entry.millis))
        return "$time ${entry.whoText} $verb $what$repeat$place"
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
            at = record.place,
            mode = modeOf(by(record), record.at, facts),
            rolledAt = rolledAt,
            counted = stack.counted,
            pairs = stack.pairs,
        )
    }

    private fun eventKey(event: EventRecord, text: String): LineKey =
        LineKey(event.at.toEpochMilli(), listOf(by(event), event.kind, text), null, true, false)

    private fun eventText(event: EventRecord, raw: String): String = when (event.kind) {
        EventKind.SHOOT, EventKind.PULL, EventKind.PUSH -> NamePresenter.pretty(raw)
        EventKind.HIT -> HIT.matchEntire(raw)?.let { hit(it).text } ?: raw
        EventKind.SLEEP -> NamePresenter.pretty(raw)
        EventKind.DEATH -> capitalized(raw)
        EventKind.SET -> edit(raw)?.first ?: raw
        EventKind.TELEPORT -> NamePresenter.pretty(raw)
        EventKind.TRADE -> TRADE.matchEntire(raw)?.let { deal(it).text } ?: raw
        EventKind.CUSTOM -> Extensions.live.eventLine(raw).plainEnglish()
        else -> raw
    }

    private fun rawText(event: EventRecord): String {
        val name = event.name
        return if (event.kind == EventKind.CUSTOM && name != null) ApiConversions.customText(name, event.text)
        else event.text.orEmpty()
    }

    private fun parts(flows: List<ItemFlow>, items: Set<String>, everything: Boolean, facts: ActorFacts): List<FlowPart> {
        val first = flows.firstOrNull() ?: return emptyList()
        val cause = first.cause
        val rolledAt = first.rolledBack?.toEpochMilli()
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
            ) else ItemPresenter.of(flow, everything, byMachine(cause), playlist = cause == CauseKind.MACHINE))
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
            FlowPart(flow, act, doer, cause, id, family, rolledAt, LineKey(flow.at.toEpochMilli(), key, visit, true, false))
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

    private fun capitalized(raw: String): String =
        raw.split(' ').joinToString(" ") { word -> word.replaceFirstChar(Char::uppercase) }

    private fun edit(raw: String): Pair<String, Component>? {
        FRAME.matchEntire(raw)?.let { found ->
            val [what, item] = found.destructured
            val frame = NamePresenter.entity("item_frame")
            val words = NamePresenter.pretty("item_frame")
            val component = Component.empty().append(frame).append(Component.text(": "))
                .append(tr("lookup.edit.frame_$what", "item" to NamePresenter.of(item)))
            return "$words: $what ${NamePresenter.pretty(item)}" to component
        }
        STAND.matchEntire(raw)?.let { found ->
            val [slot, put, took] = found.destructured
            val where = tr("lookup.slot.$slot")
            val parts = buildList {
                if (put != "none") add(tr("lookup.edit.put", "item" to NamePresenter.of(put), "slot" to where))
                if (took != "none") add(tr("lookup.edit.took", "item" to NamePresenter.of(took), "slot" to where))
            }
            val component = Component.empty().append(NamePresenter.entity("armor_stand")).append(Component.text(": "))
                .append(Component.join(JoinConfiguration.separator(Component.text(", ")), parts))
            val plain = buildList {
                if (put != "none") add("put ${NamePresenter.pretty(put)} on $slot")
                if (took != "none") add("took ${NamePresenter.pretty(took)} from $slot")
            }.joinToString(", ")
            return "Armor Stand: $plain" to component
        }
        return null
    }

    private fun deal(found: MatchResult): Deal {
        val [item, amount, price, trader] = found.destructured
        val paid = price.split(", ").mapNotNull(PRICE::matchEntire)
        val text = buildString {
            append(NamePresenter.pretty(item)).append(" x").append(amount).append(" for ")
            append(paid.joinToString(", ") { "${NamePresenter.pretty(it.groupValues[1])} x${it.groupValues[2]}" })
            append(" with ").append(NamePresenter.pretty(trader))
        }
        var row = Component.empty()
            .append(NamePresenter.of(item))
            .append(Component.text(" x$amount "))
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
        return Deal(text, row)
    }

    private fun byMachine(cause: CauseKind): Boolean =
        cause == CauseKind.HOPPER || cause == CauseKind.DROPPER || cause == CauseKind.DISPENSER ||
                cause == CauseKind.MACHINE

    private fun hit(found: MatchResult): Blow {
        val [victim, projectile, damage, remaining] = found.destructured
        val hp = if (remaining.isEmpty()) "$damage HP" else "$damage HP, $remaining left"
        val player = victim.startsWith("@")
        val name: Component = if (player) Component.text(victim.drop(1)) else NamePresenter.entity(victim)
        val detail = listOfNotNull(projectile.takeIf(String::isNotEmpty)?.let(NamePresenter::pretty), hp)
        val tail = if (projectile.isEmpty()) Component.text("$hp)")
        else Component.textOfChildren(NamePresenter.entity(projectile), Component.text(", $hp)"))
        val plain = (if (player) victim.drop(1) else NamePresenter.pretty(victim)) + " (${detail.joinToString(", ")})"
        return Blow(
            plain,
            Component.textOfChildren(name, Component.text(" ("), tail),
            Component.textOfChildren(
                name.colorIfAbsent(NamedTextColor.WHITE),
                Component.text(" (", NamedTextColor.GRAY),
                tail.color(NamedTextColor.GRAY),
            ),
        )
    }

    private fun modeOf(by: Actor?, at: Instant, facts: ActorFacts): GameMode? =
        (by as? Actor.Player)?.let { facts.mode(it.uuid, at) }

    private fun whoText(by: Actor?, cause: CauseKind, facts: ActorFacts): String = when (by) {
        is Actor.Player -> playerName(by.uuid) + if (cause == CauseKind.PROJECTILE) " (projectile)" else ""
        is Actor.Entity -> facts.entityType(by.uuid)?.toString()?.let(NamePresenter::pretty)
            ?: who(by, cause, facts).plainEnglish()

        // Rendering a translation per row is what made a big lookup crawl; the world and blocks say the same every time
        null, Actor.Natural -> causeTexts.getOrPut(cause) { who(by, cause, facts).plainEnglish() }
        else -> who(by, cause, facts).plainEnglish()
    }

    private fun who(by: Actor?, cause: CauseKind, facts: ActorFacts): Component =
        if (by == null && cause == CauseKind.UNSEEN) tr("lookup.unseen")
        else if (by == null && cause == CauseKind.PREDATES) tr("lookup.predates") else (by as? Actor.Player)?.let { player ->
            val name = Component.text(playerName(player.uuid))
            if (cause == CauseKind.PROJECTILE) Component.textOfChildren(name, lower("common.via.projectile")) else name
        }
            ?: by?.let { actor(it, facts) } ?: Component.text(NamePresenter.pretty(cause.name))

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
        val name = leashName(record) ?: if (blown) "blown" else if (shot) "shot_down" else verbName(record.action)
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

    private fun itemId(flow: ItemFlow): String = Extensions.live.itemName(keyOf(flow)) ?: flow.item.material

    private fun namesItem(key: ItemKey, wanted: String): Boolean =
        key.material.namesMaterial(wanted) || Extensions.live.itemName(key).equals(wanted, ignoreCase = true)

    /**
     * What the block is called: its material, or what a lens sees in it.
     */
    private fun id(data: String): String = Extensions.live.blockName(data) ?: data.substringBefore('[')

    private fun airLike(data: String): Boolean = AirBlock.entries.any { it.id == data }

    private fun goneVerb(record: BlockRecord, before: String, plain: String): String = when {
        record.cause == CauseKind.PROJECTILE -> "shot_down"
        record.cause == CauseKind.NATURAL && before.removePrefix("minecraft:") in MELTING -> "melted"
        record.action == ActionKind.BLOCK_CHANGE -> "broke"
        else -> plain
    }

    @Unstable
    private val MELTING = setOf("icicle", "snow", "ice", "frosted_ice")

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

    private fun verb(action: ActionKind): Component = lower("lookup.verb.${verbName(action)}")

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
            runCatching { Bukkit.getOfflinePlayer(uuid).name }.getOrNull() ?: uuid.toString()
            ).also { names.put(uuid, it) }

    // Asked once a row; a rename shows up within a minute
    private val names = ExpiringMap<UUID, String>(ttl = 60_000L, capacity = 16_384)
}
