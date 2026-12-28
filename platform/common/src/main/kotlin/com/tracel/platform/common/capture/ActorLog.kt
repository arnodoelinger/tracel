package com.tracel.platform.common.capture

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.event.ActorEvent
import com.tracel.engine.model.event.EventKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.store.Counters
import com.tracel.engine.store.EventLog
import com.tracel.platform.common.config.LoggingSettings
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

/**
 * The event log: what players say and type, when they come and go, how they die,
 * what they shoot, where they sleep, trade and teleport, and which carts they push.
 *
 * Nothing here is ever rolled back. Things are told by their id without a namespace,
 * `null` for nothing.
 */
public class ActorLog(
    private val logging: (WorldId) -> LoggingSettings,
    private val counters: Counters,
    private val events: EventLog,
    private val ignored: Ignored,
    private val pending: PendingCaptures,
) {
    private val wounds = ConcurrentHashMap<Pair<UUID, String>, Wound>()

    private class Wound(
        val player: UUID,
        val cause: String,
        val damage: Double,
        val left: Double,
        val at: BlockPos,
        val since: Long,
        val until: Long,
    ) {
        fun isOver(now: Long): Boolean = now - until > WOUND_QUIET_MILLIS || now - since > WOUND_MILLIS
    }

    public fun write(kind: EventKind, player: UUID, text: String?, at: BlockPos?, about: UUID? = null) {
        if (!logs(player, at)) return
        val millis = System.currentTimeMillis()
        val _ = pending.launch { append(kind, player, text, at, millis, about) }
    }

    public fun joined(player: UUID, name: String, at: BlockPos) {
        if (!logs(player, at)) return
        val millis = System.currentTimeMillis()
        val _ = pending.launch {
            val before = lastName(player)
            if (before != null && before != name) append(EventKind.RENAME, player, before, at, millis)
            append(EventKind.JOIN, player, name, at, millis)
        }
    }

    /**
     * [command] typed by [player]. Those whose [help] speaks of secrets are cut to their name.
     */
    public fun command(player: UUID, command: String, help: String?, at: BlockPos?) {
        val label = command.removePrefix("/").substringBefore(' ')
        val text = if (help != null && SECRET.containsMatchIn(help)) "/$label ***" else command
        write(EventKind.COMMAND, player, text, at)
    }

    public fun death(player: UUID, killer: String, at: BlockPos?) {
        val last = wounds.keys.filter { it.first == player }.mapNotNull(wounds::remove)
        val logged = logs(player, at)
        val millis = System.currentTimeMillis()
        val _ = pending.launch {
            for (wound in last) append(wound)
            if (logged) append(EventKind.DEATH, player, killer.replace('_', ' '), at, millis)
        }
    }

    /**
     * [player] took [damage] health off [victim], which has [left] now.
     *
     * Players as victims are `@name`.
     */
    public fun hit(
        player: UUID,
        victim: String,
        projectile: String?,
        damage: Double,
        left: Double?,
        at: BlockPos,
        about: UUID,
    ) {
        val how = projectile?.let { " with $it" }.orEmpty()
        write(EventKind.HIT, player, "$victim$how ${toll(damage, left)}", at, about)
    }

    /**
     * [cause] took [damage] health off [player], who has [left] now.
     *
     * What hurts again and again, a fire or a zombie, is one record: [kind] tells
     * whether it is still the same. It is written once it is over, or on [flush].
     */
    public fun hurt(
        player: UUID,
        cause: String,
        kind: String,
        damage: Double,
        left: Double,
        at: BlockPos,
    ) {
        if (!logs(player, at)) return
        val now = System.currentTimeMillis()
        val _ = wounds.compute(player to kind) { _, before ->
            val same = before?.takeIf { !it.isOver(now) }
            if (before != null && same == null) pending.launch { append(before) }
            Wound(
                player = player,
                cause = same?.cause ?: cause,
                damage = damage + (same?.damage ?: 0.0),
                left = left,
                at = at,
                since = same?.since ?: now,
                until = now,
            )
        }
    }

    /**
     * Writes what has hurt players and is over, or [all] of it.
     */
    public suspend fun flush(all: Boolean) {
        val now = System.currentTimeMillis()
        for ([key, wound] in wounds) if ((all || wound.isOver(now)) && wounds.remove(key, wound)) append(wound)
    }

    /**
     * [by] threw [player] out. Players are `@name`.
     */
    public fun kick(player: UUID, by: String, reason: String, at: BlockPos?): Unit =
        write(EventKind.KICK, player, if (reason.isEmpty()) by else "$by: $reason", at)

    public fun trade(player: UUID, result: String, amount: Int, price: List<Pair<String, Int>>, trader: String, at: BlockPos) {
        val paid = price.joinToString(", ") { [item, count] -> "$item x$count" }
        write(EventKind.TRADE, player, "$result x$amount for $paid with $trader", at)
    }

    public fun beacon(player: UUID, primary: String?, secondary: String?, at: BlockPos): Unit =
        write(EventKind.SET, player, "beacon ${primary ?: NOTHING} ${secondary ?: NOTHING}", at)

    public fun compass(player: UUID, lodestone: BlockPos): Unit =
        write(EventKind.SET, player, "compass lodestone", lodestone)

    /**
     * [player] swapped what an armor stand wears in [slot].
     */
    public fun stand(player: UUID, slot: String, put: String?, took: String?, at: BlockPos) {
        if (put == null && took == null) return
        write(EventKind.SET, player, "stand $slot ${put ?: NOTHING} ${took ?: NOTHING}", at)
    }

    /**
     * [player] clicked an item frame that has [inside] in it, holding [held].
     */
    public fun frameUsed(player: UUID, inside: String?, held: String?, at: BlockPos) {
        val what = if (inside != null) "rotated $inside" else "put ${held ?: return}"
        write(EventKind.SET, player, "frame $what", at)
    }

    /**
     * [player] knocked [inside] out of an item [frame].
     */
    public fun frameTook(player: UUID, inside: String, at: BlockPos, frame: UUID): Unit =
        write(EventKind.SET, player, "frame took $inside", at, frame)

    private fun logs(player: UUID, at: BlockPos?): Boolean =
        !ignored.player(player) && (at == null || logging(at.world).events)

    private suspend fun lastName(player: UUID): String? =
        events.walk(LookupFilter(holders = setOf(HolderId.Player(player))), setOf(EventKind.JOIN)).next(1).firstOrNull()?.text

    private suspend fun append(wound: Wound) = append(
        kind = EventKind.HURT,
        player = wound.player,
        text = "${wound.cause} ${toll(wound.damage, wound.left)}",
        at = wound.at,
        millis = wound.until,
    )

    private suspend fun append(
        kind: EventKind,
        player: UUID,
        text: String?,
        at: BlockPos?,
        millis: Long,
        about: UUID? = null,
    ) = events.append(
        ActorEvent(
            seq = counters.nextSeq(),
            kind = kind,
            by = HolderId.Player(player),
            epochMillis = millis,
            at = at,
            text = text,
            entity = about,
        )
    )

    private fun toll(damage: Double, left: Double?): String {
        val rest = left?.let { ", ${hearts(ceil(maxOf(0.0, it) * 2) / 2)} left" }.orEmpty()
        return "(${hearts(damage)} HP$rest)"
    }

    private fun hearts(health: Double): String = "%.1f".format(Locale.ROOT, health)

    companion {
        private val SECRET = Regex("pass(word|wd|phrase)?|\\bpin\\b|secret|token", RegexOption.IGNORE_CASE)

        private const val NOTHING = "none"
        private const val WOUND_QUIET_MILLIS = 5_000L
        private const val WOUND_MILLIS = 30_000L
    }
}
