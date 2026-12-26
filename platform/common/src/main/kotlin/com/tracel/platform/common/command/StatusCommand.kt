package com.tracel.platform.common.command

import com.tracel.api.admin.AdminError
import com.tracel.api.admin.AutoPurgeStatus
import com.tracel.api.admin.PurgeCategory
import com.tracel.api.admin.StoreStatus
import com.tracel.api.result.Res
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.monitoring.DiskLevel
import com.tracel.platform.common.monitoring.Health
import com.tracel.platform.common.monitoring.RollbackSize
import com.tracel.platform.common.util.text.STAMP
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.describe
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.joined
import com.tracel.platform.common.util.text.newlines
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.formatBytes
import com.tracel.platform.common.util.units.formatCount
import com.tracel.platform.common.util.units.shortSpan
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.HoverEvent
import java.util.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * `/tracel status`, as [read] finds it. A [development] build says it is one.
 */
public fun statusCommand(
    scope: CoroutineScope,
    read: suspend () -> Res<StoreStatus, AdminError>,
    development: Boolean,
): Branch = command("status", Permission.STATUS) {
    run { call ->
        scope.launch {
            when (val status = read()) {
                is Res.Ok -> call.caller.tell(status.value, development)
                is Res.Err ->
                    call.caller.failed("status.failed", Component.text(status.error.describe()), tr("common.hint.unknown"))
            }
        }
    }
}

private fun Caller.tell(status: StoreStatus, development: Boolean) {
    val period = status.oldest?.let {
        val span = shortSpan(status.at.toEpochMilli() - it.toEpochMilli())
        tr("status.period", "from" to STAMP.format(it), "span" to span)
    }
    val rollbacks = status.rollbacks.map { tr("status.size_word.${RollbackSize.of(it).key}") }
    card(
        "status.title",
        tr("status.format", "version" to status.format),
        Component.empty(),
        tr(
            "status.records",
            "blocks" to count(status.blockRows),
            "items" to count(status.itemRows),
            "events" to count(status.eventRows),
        ),
        period ?: tr("status.period_empty"),
        tr("status.size", "size" to formatBytes(Locale.ENGLISH, status.databaseBytes)),
        tr("status.disk", "free" to formatBytes(Locale.ENGLISH, status.diskFree), "percent" to percent(status)),
        purgeLine(status.autoPurge),
        Component.empty(),
        tr("status.queue", "n" to status.queued),
        status.writesPerSecond?.let { tr("status.load", "rate" to count(Math.round(it))) } ?: tr("status.load_unknown"),
        if (rollbacks.isEmpty()) tr("status.rollbacks_none")
        else tr("status.rollbacks", "n" to rollbacks.size, "sizes" to rollbacks.joined()),
        Component.empty(),
        tr("status.state", "state" to state(status, development)),
    )
}

private fun purgeLine(purge: AutoPurgeStatus): Component {
    if (!purge.enabled) return tr("status.purge_off")
    val keeps = PurgeCategory.entries.map { category ->
        tr(
            "status.hover.purge_keep",
            "category" to tr("status.category.${category.name.lowercase()}"),
            "keep" to (purge.keep[category]?.let { shortSpan(it.toMillis()) } ?: tr("status.forever")),
        )
    }
    val every = tr("status.hover.purge_interval", "interval" to shortSpan(purge.interval.toMillis()))
    val star = if (purge.keep.values.toSet().size <= 1) Component.empty()
    else tr("status.purge_star").hoverEvent(HoverEvent.showText(newlines(listOf(every) + keeps)))
    return tr("status.purge_on", "star" to star, "last" to (purge.last?.let(STAMP::format) ?: tr("status.purge_never")))
}

private fun state(status: StoreStatus, development: Boolean): Component {
    val health = Health.of(
        forwardCompatible = status.forwardCompatible,
        mspt = status.mspt,
        lagMillis = status.lagMillis,
        disk = DiskLevel.of(status.diskFree, status.diskTotal),
        writesStopped = status.writesStopped != null,
    )
    if (development && health == Health.OK) {
        return tr("status.health.dev").hoverEvent(HoverEvent.showText(tr("status.hover.dev")))
    }
    val lag = status.lagMillis?.let { (if (status.lagBeyondProbe) ">" else "") + shortSpan(it) }.orEmpty()
    fun say(key: String, mspt: String) = tr(
        "status.$key.${health.key}",
        "span" to lag,
        "free" to formatBytes(Locale.ENGLISH, status.diskFree),
        "percent" to percent(status),
        "mspt" to mspt.format(Locale.ENGLISH, status.mspt ?: 0.0),
    )
    return say("health", "%.0f").hoverEvent(HoverEvent.showText(say("hover", "%.1f")))
}

private fun percent(status: StoreStatus): String =
    if (status.diskTotal <= 0L) "?" else (status.diskFree * 100 / status.diskTotal).toString()

private fun count(n: Long): String = formatCount(Locale.ENGLISH, n)
