package com.tracel.api.access

import com.tracel.api.Unstable
import com.tracel.api.admin.Admin
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.LoggingRules
import com.tracel.api.result.Res
import com.tracel.api.rollback.Rollbacks
import com.tracel.api.scrub.Scrubbing
import com.tracel.api.write.Attribution
import com.tracel.api.write.QuietWrites

/**
 * One plugin's way in, from `Tracel.connect(plugin)`. It may do what its [grants] allow;
 * a capability it has no grant for is refused where it is asked for:
 *
 * ```
 * val tracel = Tracel.connect(this).orThrow()
 * tracel.rollbacks.orThrow().borrow(spawn.around(50)) {
 *     rollback(last = 1.hours) { what { by(griefer) } }
 * }
 * ```
 *
 * Everything done through it is signed with the plugin's name. Closed with the plugin,
 * or by [close].
 *
 * @since 1.0.x
 */
@Unstable
public interface TracelConnection : AutoCloseable {
    /**
     * The plugin's name, as lookups show it: `Arena (plugin)`.
     */
    public val plugin: String

    /**
     * What it may do: every grant, unless the admin narrowed it.
     */
    public val grants: Set<Grant>

    /**
     * `false` once closed or once the plugin is disabled; every capability
     * then answers [AccessError.Revoked].
     */
    public val isOpen: Boolean

    /**
     * Reading history, open to everyone.
     */
    public val reads: HistoryReads

    /**
     * What is written to history and what is left out, open to everyone.
     */
    public val logging: LoggingRules

    /**
     * Showing players the past, open to everyone.
     */
    public val scrubbing: Scrubbing

    /**
     * Rolling back, with [Grant.ROLLBACK].
     */
    public val rollbacks: Res<Rollbacks, AccessError>

    /**
     * Writing to the world and to history in someone's name,
     * with [Grant.ATTRIBUTE].
     */
    public val attribution: Res<Attribution, AccessError>

    /**
     * Writing to the world past history, with [Grant.QUIET].
     */
    public val quiet: Res<QuietWrites, AccessError>

    /**
     * Purging, exporting and importing history.
     *
     * Be aware that it's not a grant: it is there for every plugin or for none,
     * as the admin sets `allow-destructive` in `config.toml`, and it is off unless set.
     *
     * Otherwise [AccessError.DestructiveNotAllowed].
     */
    public val admin: Res<Admin, AccessError>

    /**
     * Ends the connection. Handles taken from it answer [AccessError.Revoked]
     * from then on.
     *
     * Safe to call twice.
     */
    override fun close()
}
