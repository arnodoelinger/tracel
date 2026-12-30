package com.tracel.platform.common.api.addon

import com.tracel.api.access.AccessError
import com.tracel.api.access.Grant
import com.tracel.api.access.TracelConnection
import com.tracel.api.actor.Actor
import com.tracel.api.addon.*
import com.tracel.api.history.EventKind
import com.tracel.api.history.EventRecord
import com.tracel.api.item.ItemHolder
import com.tracel.api.result.Result
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import com.tracel.api.write.WriteError

private val FLAG_NAME = Regex("[a-z0-9_-]+")

/**
 * One enabled addon's [AddonContext].
 *
 * Whatever it registers goes into [extensions] and comes out of them again when
 * [owned] closes.
 */
internal class AddonScope(
    override val id: String,
    val owned: Owned,
    private val extensions: Extensions,
    private val writes: AddonWrites,
    val guard: AddonGuard,
    override val connection: TracelConnection,
) : AddonContext {
    private val recording by lazy { writes.recorder(id, owned) }

    private val reversing = object : Reversibles {
        override fun <T : Any> register(type: CustomEventType<T>, how: Reversible<T>): RegisteredEvent<T> {
            val event = event(type, reversible = true)
            extensions.reversibles.keep(event.name, BoundReversible(guard) { undone, step, text ->
                val value = EventText.read(type, text) ?: return@BoundReversible false
                if (undone) how.undo(step, value) else how.redo(step, value)
                true
            })
            writes.reconcile(event.name.toString())
            return event
        }
    }

    override val recorder: Result<AddonRecorder, AccessError> get() = granted(Grant.ATTRIBUTE) { recording }

    override val reversibles: Result<Reversibles, AccessError> get() = granted(Grant.ROLLBACK) { reversing }

    override val holders: HolderTypes = object : HolderTypes {
        override fun <I : Any> register(type: ItemHolderType<I>): RegisteredHolder<I> {
            val name = ours(type.name, "holder type")
            extensions.holders.keep(name, guard.guarded("holder ${type.name}", type))
            return Holder(type, name)
        }
    }

    override val lenses: Lenses = object : Lenses {
        override fun block(lens: BlockLens) {
            owned.own(extensions.names.blockLenses.add(guard.guarded("block lens", lens)))
        }

        override fun item(lens: ItemLens) {
            owned.own(extensions.names.itemLenses.add(guard.guarded("item lens", lens)))
        }
    }

    override val flags: Flags = object : Flags {
        override fun register(flag: QueryFlag) {
            val name = flag.name
            require(FLAG_NAME matches name) { "Flag \"$name\" must match ${FLAG_NAME.pattern}." }
            require(name !in extensions.reservedFlags) { "Flag \"$name\" is one of Tracel's own." }
            owned.own(extensions.flags.put(name, guard.guarded("flag $name", flag) to id))
        }
    }

    override val eventTypes: EventTypes = object : EventTypes {
        override fun <T : Any> register(type: CustomEventType<T>): RegisteredEvent<T> = event(type, reversible = false)
    }

    override val actorKinds: ActorKinds = object : ActorKinds {
        override fun register(kind: ActorKind): RegisteredActorKind {
            val name = ours(kind.name, "actor kind")
            extensions.actors.keep(name, guard.guarded("actor ${kind.name}", kind))
            return object : RegisteredActorKind {
                override val kind: ActorKind = kind

                override fun get(id: String): Actor.Addon = Actor.Addon(name, id)
            }
        }
    }

    private class Holder<I : Any>(override val type: ItemHolderType<I>, private val name: NamespacedName) :
        RegisteredHolder<I> {
        override fun get(id: I): ItemHolder.Custom = ItemHolder.Custom(name, type.encode(id))

        override fun idOf(holder: ItemHolder.Custom): I? = if (holder.kind != name) null else type.decode(holder.id)
    }

    private inner class Event<T : Any>(
        override val type: CustomEventType<T>,
        val name: NamespacedName,
        private val reversible: Boolean,
    ) : RegisteredEvent<T> {
        override suspend fun record(value: T, by: Actor?, at: BlockPlace?): Result<Unit, WriteError> {
            if (!connection.isOpen) return Result.Error(WriteError.Revoked)
            if (Grant.ATTRIBUTE !in connection.grants) return Result.Error(WriteError.NotGranted(Grant.ATTRIBUTE))
            return writes.record(id, name, EventText.join(type.version, type.encode(value), reversible), by, at)
        }

        override fun read(record: EventRecord): T? {
            if (record.kind != EventKind.CUSTOM || record.name != name) return null
            return runCatching { EventText.read(type, record.text.orEmpty()) }.getOrNull()
        }
    }

    override fun <T : AutoCloseable> own(resource: T): T = owned.own(resource)

    private fun <T : Any> event(type: CustomEventType<T>, reversible: Boolean): Event<T> {
        val name = ours(type.name, "event type")
        require(type.version >= 1) { "Event type $name must have a version of 1 or more, not ${type.version}." }
        val guarded = guard.guarded("event ${type.name}", type)
        extensions.events.keep(name, guarded)
        return Event(guarded, name, reversible)
    }

    private fun <V : Any> Shelf<V>.keep(name: NamespacedName, value: V) {
        val _ = owned.own(put(name.toString(), value))
    }

    private inline fun <T> granted(grant: Grant, capability: () -> T): Result<T, AccessError> = when {
        !connection.isOpen -> Result.Error(AccessError.Revoked)
        grant !in connection.grants -> Result.Error(AccessError.NotGranted(grant))
        else -> Result.Ok(capability())
    }

    private fun ours(name: NamespacedName, what: String): NamespacedName {
        require(name.namespace == id) { "Addon \"$id\" can only register a $what in its own namespace, not $name." }
        return name
    }
}

/**
 * Things to close together, last in first out.
 *
 * One that fails to close is reported and the rest still close:
 * a broken addon resource does not get to leak the others.
 */
public class Owned(private val failed: (AutoCloseable, Throwable) -> Unit) : AutoCloseable {
    private val held = ArrayDeque<AutoCloseable>()
    private var closed = false

    public val isClosed: Boolean @Synchronized get() = closed

    /**
     * Holds [resource] until [close]; after it, closes [resource] at once,
     * so nothing outlives its owner.
     */
    public fun <T : AutoCloseable> own(resource: T): T {
        val late = synchronized(this) {
            if (!closed) held.addLast(resource)
            closed
        }
        if (late) shut(resource)
        return resource
    }

    override fun close() {
        val toClose = synchronized(this) {
            closed = true
            held.toList().asReversed().also { held.clear() }
        }
        toClose.forEach(::shut)
    }

    private fun shut(resource: AutoCloseable) {
        try {
            resource.close()
        } catch (failure: Throwable) {
            failed(resource, failure)
        }
    }
}
