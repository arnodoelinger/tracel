package com.tracel.platform.common.api

import com.tracel.api.access.AccessError
import com.tracel.api.access.Grant
import com.tracel.api.access.TracelConnection
import com.tracel.api.admin.Admin
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.LoggingRules
import com.tracel.api.result.Result
import com.tracel.api.rollback.Rollbacks
import com.tracel.api.scrub.Scrubbing
import com.tracel.api.write.Attribution
import com.tracel.api.write.QuietWrites
import com.tracel.platform.common.config.ApiSettings

/**
 * How each capability is made for the plugin that asks for it: signed
 * with its name, and alive as long as it is.
 */
public class Capabilities(
    public val rollbacks: (signer: String, alive: () -> Boolean) -> Rollbacks,
    public val attribution: (signer: String, alive: () -> Boolean) -> Attribution,
    public val admin: (signer: String, alive: () -> Boolean) -> Admin,
    public val quiet: (alive: () -> Boolean) -> QuietWrites,
    public val scrubbing: (reads: HistoryReads, alive: () -> Boolean) -> Scrubbing,
    public val logging: LoggingRules,
)

/**
 * One plugin's [TracelConnection].
 *
 * Grants are read once, from the config `Tracel` started with.
 *
 * Every capability asks [isOpen] on each call, so a disabled plugin is
 * cut off without anyone telling it.
 */
internal class PluginConnection(
    private val access: ApiSettings,
    private val capabilities: Capabilities,
    private val owner: ApiUser,
    override val reads: HistoryReads,
    private val running: () -> Boolean,
    private val closed: (PluginConnection) -> Unit,
) : TracelConnection {
    @Volatile
    private var ended = false
    private val alive = { isOpen }
    private val rollbacking by lazy { capabilities.rollbacks(plugin, alive) }
    private val attributing by lazy { capabilities.attribution(plugin, alive) }
    private val administering by lazy { capabilities.admin(plugin, alive) }
    private val quieting by lazy { capabilities.quiet(alive) }

    override val plugin: String = owner.name
    override val logging: LoggingRules get() = capabilities.logging
    override val scrubbing: Scrubbing by lazy { capabilities.scrubbing(reads, alive) }
    override val grants: Set<Grant> = access.grantsOf(owner.name)
    override val isOpen: Boolean get() = !ended && owner.isEnabled && running()
    override val rollbacks: Result<Rollbacks, AccessError> get() = granted(Grant.ROLLBACK) { rollbacking }
    override val attribution: Result<Attribution, AccessError> get() = granted(Grant.ATTRIBUTE) { attributing }
    override val admin: Result<Admin, AccessError> get() = when {
        !isOpen -> Result.Error(AccessError.Revoked)
        !access.allowDestructive -> Result.Error(AccessError.DestructiveNotAllowed)
        Grant.ADMIN !in grants -> Result.Error(AccessError.NotGranted(Grant.ADMIN))
        else -> Result.Ok(administering)
    }
    override val quiet: Result<QuietWrites, AccessError> get() = granted(Grant.QUIET) { quieting }

    override fun close() {
        if (ended) return
        ended = true
        closed(this)
    }

    private inline fun <T> granted(grant: Grant, capability: () -> T): Result<T, AccessError> = when {
        !isOpen -> Result.Error(AccessError.Revoked)
        grant !in grants -> Result.Error(AccessError.NotGranted(grant))
        else -> Result.Ok(capability())
    }
}
