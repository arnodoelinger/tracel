package com.tracel.api.addon

import com.tracel.api.Experimental

/**
 * Optional lifecycle hooks of an [Addon].
 *
 * An addon that only needs what it registers does not need this.
 *
 * @since 1.0.x
 */
@Experimental
public interface TracelAddon {
    /**
     * The addon was enabled.
     *
     * Register everything here. Throwing disables the addon.
     *
     * @param context what to register through; good until [onDisable].
     */
    public fun onEnable(context: AddonContext) {}

    /**
     * The addon is being disabled.
     *
     * What was registered or owned through the context is closed right after it.
     */
    public fun onDisable() {}
}
