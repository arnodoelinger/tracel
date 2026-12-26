package com.tracel.platform.common.lifecycle

/**
 * Something that lives as long as the plugin does.
 */
public interface Part {
    /**
     * Starts the part.
     */
    public fun start() { }

    /**
     * Stops the part.
     */
    public suspend fun stop() { }
}
