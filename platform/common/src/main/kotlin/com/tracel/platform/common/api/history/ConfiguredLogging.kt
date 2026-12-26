package com.tracel.platform.common.api.history

import com.tracel.api.history.LoggingRules
import com.tracel.api.history.RecordKind
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.config.LoggingSettings
import java.util.*

/**
 * [LoggingRules] as `config.toml` has them.
 */
public class ConfiguredLogging(
    private val logging: LoggingSettings,
    private val ignored: Ignored,
    private val worldName: (UUID) -> String?,
) : LoggingRules {
    override val ignoredBlocks: Set<String> = logging.ignoredBlocks.toSet()
    override val ignoredItems: Set<String> = logging.ignoredItems.toSet()

    override fun logs(world: UUID, kind: RecordKind): Boolean {
        (val blocks, val items, val entities1 = entities, val events) = logging.at(worldName(world))
        return when (kind) {
            RecordKind.BLOCK -> blocks
            RecordKind.ENTITY -> entities1
            RecordKind.ITEM -> items
            RecordKind.EVENT -> events
        }
    }

    override fun isIgnored(player: UUID): Boolean = ignored.player(player)
}
