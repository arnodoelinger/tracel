package com.tracel.api.addon

import com.tracel.api.Experimental
import com.tracel.api.actor.Actor
import com.tracel.api.history.EventRecord
import com.tracel.api.result.Result
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import com.tracel.api.write.WriteError
import net.kyori.adventure.text.Component

/**
 * An event of the addon's own, with a schema: a quest done, a crate opened.
 * History keeps it as text; this says how to write it, read it back, and show it.
 *
 * Change what [encode] writes, and raise [version]; [decode] gets the version each
 * record was written with, so old records still read.
 *
 * @param T the addon's own class for the event.
 *
 * @since 1.0.x
 */
@Experimental
public interface CustomEventType<T : Any> {
    /**
     * What it is called; its namespace is the addon's ID.
     */
    public val name: NamespacedName

    /**
     * Schema version, written with every record. At least 1.
     */
    public val version: Int

    /**
     * [value] as text.
     *
     * Warning: raise [version] whenever this format changes, or old records
     * will be read wrong.
     *
     * @param value the event to write.
     */
    public fun encode(value: T): String

    /**
     * What [encode] wrote under [version], or `null` when it cannot be read.
     *
     * @param version the [version] it was written with.
     * @param text what [encode] gave back then.
     */
    public fun decode(version: Int, text: String): T?

    /**
     * What a lookup shows after `Steve did`: `quest Dragon Slayer`.
     *
     * @param value the event to show.
     */
    public fun line(value: T): Component
}

/**
 * A [CustomEventType] once registered.
 *
 * @since 1.0.x
 */
@Experimental
public interface RegisteredEvent<T : Any> {
    /**
     * What was registered.
     */
    public val type: CustomEventType<T>

    /**
     * Writes [value] down as [by]'s doing, the addon's own when left out.
     *
     * It is not a change to the world, so a rollback never touches it.
     *
     * Fails with:
     * - [WriteError.NotGranted] without the `attribute` grant;
     * - [WriteError.Unsupported] when [by] cannot be named;
     * - [WriteError.Revoked] when the addon is disabled;
     * - [WriteError.Failed] when the write broke.
     *
     * @param value the event to write.
     * @param by who did it, or `null` for the addon itself.
     * @param at where it happened, or `null` for nowhere in particular.
     */
    public suspend fun record(value: T, by: Actor? = null, at: BlockPlace? = null): Result<Unit, WriteError>

    /**
     * The value [record] holds, or `null` when it is not one of these or does not decode.
     *
     * @param record any event record, of this type or not.
     */
    public fun read(record: EventRecord): T?
}

/**
 * Where event types are registered.
 *
 * @since 1.0.x
 */
@Experimental
public interface EventTypes {
    /**
     * Registers [type] until the addon is disabled. Its records stay after that, and lookups show them as
     * `unknown <name>`.
     *
     * A name outside the addon's namespace, one taken, or a version under 1 throws.
     *
     * @param type the type to register.
     *
     * @return a handle to write and read its events with.
     *
     * @throws IllegalArgumentException when the name is taken or outside the addon's namespace, or
     * the version is under 1.
     */
    public fun <T : Any> register(type: CustomEventType<T>): RegisteredEvent<T>
}
