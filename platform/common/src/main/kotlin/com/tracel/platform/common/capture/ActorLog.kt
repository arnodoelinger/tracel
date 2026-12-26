package com.tracel.platform.common.capture

import com.tracel.engine.model.event.ActorEvent
import com.tracel.engine.model.event.EventKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.store.Counters
import com.tracel.engine.store.EventLog
import java.util.*
import kotlin.math.ceil

/**
 * The event log: what players say and type, when they come and go, how they die,
 * what they shoot, where they sleep, trade and teleport, and which carts they push.
 *
 * Nothing here is ever rolled back. Things are told by their id without a namespace,
 * `null` for nothing.
 */
public class ActorLog(
    private val counters: Counters,
    private val events: EventLog,
    private val ignored: Ignored,
    private val pending: PendingCaptures,
) {
    public fun write(kind: EventKind, player: UUID, text: String?, at: BlockPos?, about: UUID? = null) {
        if (ignored.player(player)) return
        val millis = System.currentTimeMillis()
        val _ = pending.launch {
            events.append(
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

    public fun death(player: UUID, killer: String, at: BlockPos?): Unit =
        write(EventKind.DEATH, player, killer.replace('_', ' '), at)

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
        val rest = left?.let { ", ${hearts(ceil(maxOf(0.0, it) * 2) / 2)} left" }.orEmpty()
        write(EventKind.HIT, player, "$victim$how (${hearts(damage)} HP$rest)", at, about)
    }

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

    private fun hearts(health: Double): String = "%.1f".format(Locale.ROOT, health)

    companion {
        private val SECRET = Regex("pass(word|wd|phrase)?|\\bpin\\b|secret|token", RegexOption.IGNORE_CASE)

        private const val NOTHING = "none"
    }
}
