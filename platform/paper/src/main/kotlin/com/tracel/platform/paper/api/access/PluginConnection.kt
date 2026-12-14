package com.tracel.platform.paper.api.access

import com.tracel.api.access.AccessError
import com.tracel.api.access.Grant
import com.tracel.api.access.TracelConnection
import com.tracel.api.admin.Admin
import com.tracel.api.history.HistoryReads
import com.tracel.api.result.Res
import com.tracel.api.rollback.Rollbacks
import com.tracel.api.write.Attribution
import com.tracel.api.write.QuietWrites
import com.tracel.platform.paper.api.admin.TracelAdmin
import com.tracel.platform.paper.api.rollback.Borrows
import com.tracel.platform.paper.api.rollback.TracelRollbacks
import com.tracel.platform.paper.api.write.TracelAttribution
import com.tracel.platform.paper.api.write.TracelQuiet
import com.tracel.platform.paper.services.TracelServices
import org.bukkit.plugin.Plugin

/**
 * One plugin's [TracelConnection].
 *
 * Grants are read once, from the config `Tracel` started with.
 *
 * Every capability asks [isOpen] on each call, so a disabled plugin is
 * cut off without anyone telling it.
 */
internal class PluginConnection(
    private val owner: Plugin,
    private val services: TracelServices,
    borrows: Borrows,
    override val reads: HistoryReads,
    private val running: () -> Boolean,
    private val closed: (PluginConnection) -> Unit,
) : TracelConnection {
    @Volatile
    private var ended = false
    private val alive = { isOpen }
    private val rollbacking by lazy { TracelRollbacks(services, plugin, alive, borrows) }
    private val attributing by lazy { TracelAttribution(services, plugin, alive) }
    private val administering by lazy { TracelAdmin(services, plugin, alive) }
    private val quieting by lazy { TracelQuiet(services, alive) }

    override val plugin: String = owner.name
    override val grants: Set<Grant> = services.api.grantsOf(owner.name)
    override val isOpen: Boolean get() = !ended && owner.isEnabled && running()
    override val rollbacks: Res<Rollbacks, AccessError> get() = granted(Grant.ROLLBACK) { rollbacking }
    override val attribution: Res<Attribution, AccessError> get() = granted(Grant.ATTRIBUTE) { attributing }
    override val admin: Res<Admin, AccessError> get() = when {
        !isOpen -> Res.Err(AccessError.Revoked)
        !services.api.allowDestructive -> Res.Err(AccessError.DestructiveNotAllowed)
        Grant.ADMIN !in grants -> Res.Err(AccessError.NotGranted(Grant.ADMIN))
        else -> Res.Ok(administering)
    }
    override val quiet: Res<QuietWrites, AccessError> get() = granted(Grant.QUIET) { quieting }

    override fun close() {
        if (ended) return
        ended = true
        closed(this)
    }

    private inline fun <T> granted(grant: Grant, capability: () -> T): Res<T, AccessError> = when {
        !isOpen -> Res.Err(AccessError.Revoked)
        grant !in grants -> Res.Err(AccessError.NotGranted(grant))
        else -> Res.Ok(capability())
    }
}
