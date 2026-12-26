package com.tracel.platform.fabric.capture

import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.fabric.capture.items.ItemCapture
import net.minecraft.world.level.Level

/**
 * What [HandWatch], [CargoWatch] and [GroundWatch] tell of items.
 *
 * Without [live] nothing is written.
 */
internal object ItemWatch {
    @Volatile
    var live: ItemCapture? = null

    /**
     * What runs, if it cares about [what] in this [level].
     */
    fun at(level: Level, what: (LoggingSettings) -> Boolean = LoggingSettings::items): ItemCapture? =
        live?.takeIf { it.logs(level, what) && Acting.acts.firstOrNull() !== Act.Settling }
}
