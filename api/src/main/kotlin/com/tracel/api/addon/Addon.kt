package com.tracel.api.addon

import com.tracel.api.Experimental

/**
 * Marks a class as a `Tracel` addon.
 *
 * Register an instance with `Tracel.register(...)`; it may also implement [TracelAddon]
 * for lifecycle hooks.
 *
 * Example:
 * ```
 * @Addon(
 *    id = "my-addon",
 *    name = "My Addon",
 *    version = "1.0.0",
 *    requires = ["My Addon"]
 * )
 * class MyAddon : TracelAddon {
 *     override fun onEnable(context: AddonContext) { ... }
 * }
 * ```
 *
 * An addon that keeps `Tracel` waiting over a second, or hangs for five, is disabled until the next
 * restart, unless the admin excuses it.
 *
 * @since 1.0.x
 */
@Experimental
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
@MustBeDocumented
public annotation class Addon(
    /**
     * Unique ID: lowercase, digits, dashes.
     *
     * It's also the namespace of everything the addon names.
     */
    val id: String,

    /**
     * Display name; [id] when left out.
     */
    val name: String = "",

    /**
     * Version text, shown in [`/tracel status`](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#26-status).
     */
    val version: String = "",

    /**
     * One line on what it does.
     */
    val description: String = "",

    /**
     * Plugins that must be enabled for this addon to run.
     */
    val requires: Array<String> = [],
)
