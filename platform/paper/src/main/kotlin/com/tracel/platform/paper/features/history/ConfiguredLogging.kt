package com.tracel.platform.paper.features.history

import com.tracel.api.history.LoggingRules
import com.tracel.api.history.RecordKind
import com.tracel.platform.paper.capture.Ignored
import com.tracel.platform.paper.config.LoggingSettings
import org.bukkit.World
import java.util.*

/**
 * [LoggingRules] as `config.toml` has them.
 */
internal class ConfiguredLogging(private val logging: LoggingSettings, private val ignored: Ignored) : LoggingRules {
    override val ignoredBlocks: Set<String> = logging.ignoredBlocks.toSet()
    override val ignoredItems: Set<String> = logging.ignoredItems.toSet()

    override fun World.logs(kind: RecordKind): Boolean {
        (val blocks, val items, val entities1 = entities, val events) = logging.at(this)
        return when (kind) {
            RecordKind.BLOCK -> blocks
            RecordKind.ENTITY -> entities1
            RecordKind.ITEM -> items
            RecordKind.EVENT -> events
        }
    }

    override fun isIgnored(player: UUID): Boolean = ignored.player(player)
}
