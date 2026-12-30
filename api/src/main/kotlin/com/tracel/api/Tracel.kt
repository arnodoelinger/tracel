package com.tracel.api

import com.tracel.api.access.AccessError
import com.tracel.api.access.TracelConnection
import com.tracel.api.addon.Addon
import com.tracel.api.addon.TracelAddon
import com.tracel.api.history.HistoryReads
import com.tracel.api.internal.ApiBackend
import com.tracel.api.internal.ApiHolder
import com.tracel.api.result.Result

/**
 * Entry point of the `Tracel` API.
 *
 * Example:
 * ```
 * Tracel.register(MyAddon())
 * Tracel.onReady { ... }
 * ```
 *
 * Usable once `Tracel` has enabled; [register] and [onReady] wait for it,
 * so they are safe to call earlier.
 *
 * @since 1.0.x
 */
public object Tracel {
    private val backend: ApiBackend
        get() = ApiHolder.current
            ?: error("Tracel API is not available yet. Use Tracel.onReady { ... } or check \"Tracel.isAvailable\".")

    /**
     * Whether `Tracel` is enabled and the API can be used.
     */
    @JvmStatic
    public val isAvailable: Boolean get() = ApiHolder.current != null

    /**
     * Runs [action] as soon as the API is available: now if it already is.
     *
     * Safe to call from any thread and before `Tracel` has enabled.
     *
     * @param action what to run, on the thread that brings the API up, or right here when it is up
     * already.
     */
    @JvmStatic
    public fun onReady(action: Runnable): Unit = ApiHolder.whenReady { action.run() }

    /**
     * Registers an addon: an instance of a class annotated with [Addon].
     *
     * It is enabled once `Tracel` is up and its [Addon.requires] are met,
     * and disabled when `Tracel` stops.
     *
     * No [Addon] fails right here, and so does a bad or taken ID once `Tracel` is up.
     *
     * @param addon an instance of the annotated class; it may implement [TracelAddon].
     *
     * @throws IllegalArgumentException when the class has no [Addon], its ID is malformed or taken,
     * or a handler method takes the wrong parameters.
     */
    @JvmStatic
    public fun register(addon: Any) {
        requireNotNull(addon.javaClass.getAnnotation(Addon::class.java)) {
            "${addon.javaClass.name} must be annotated with \"@Addon\" to be registered."
        }
        ApiHolder.whenReady { it.registerAddon(addon) }
    }

    /**
     * Reading history.
     *
     * Open to every plugin, no grant needed: `Tracel.reads.read(block)`.
     *
     * @throws IllegalStateException while the API is not available.
     */
    @JvmStatic
    public val reads: HistoryReads get() = backend.reads

    /**
     * The connection of [plugin]: the `Plugin` itself on `Paper`,
     * the ID of the mod on `Fabric` and `NeoForge`.
     *
     * Only its own code may ask: anyone else gets [AccessError.NotYourPlugin].
     *
     * Fails with:
     * - [AccessError.NotYourPlugin] when the calling class was not loaded by [plugin];
     * - [AccessError.NotEnabled] when [plugin] is not enabled.
     *
     * @param plugin who is connecting.
     *
     * @return an open connection, or why there is none.
     *
     * @throws IllegalArgumentException when [plugin] is neither a plugin nor the ID of a mod.
     * @throws IllegalStateException while the API is not available.
     */
    @JvmStatic
    public fun connect(plugin: Any): Result<TracelConnection, AccessError> {
        val caller = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk { frames ->
            frames.map { it.declaringClass }.filter { it != Tracel::class.java }.findFirst().orElse(null)
        }
        return backend.connect(plugin, caller)
    }

    /**
     * A session that owns what you start through it; close it, or use
     * [session] with a block.
     *
     * @param name shown in the log when something it owns fails to close.
     *
     * @return an open session, yours to close.
     *
     * @throws IllegalStateException while the API is not available.
     */
    @JvmStatic
    public fun session(name: String): TracelSession = backend.session(name)

    /**
     * Runs [block] inside a session called [name] and closes it afterward,
     * whatever happens.
     *
     * @param name shown in the log when something it owns fails to close.
     * @param block what to run with the session open.
     *
     * @return what [block] returned.
     *
     * @throws IllegalStateException while the API is not available.
     */
    public inline fun <T> session(name: String, block: TracelSession.() -> T): T = session(name).use(block)
}
