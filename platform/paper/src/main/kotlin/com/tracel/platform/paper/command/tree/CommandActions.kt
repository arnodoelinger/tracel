package com.tracel.platform.paper.command.tree

import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.command.action.*
import com.tracel.platform.paper.command.action.support.NothingWeCanDo
import com.tracel.platform.paper.command.highlight.Highlights
import com.tracel.platform.paper.command.preset.PresetStore
import com.tracel.platform.paper.command.preset.Presets
import com.tracel.platform.paper.services.TracelServices

/**
 * What the command tree runs.
 */
internal class CommandActions(val plugin: TracelPlugin) {
    @Volatile
    private var set: ActionSet? = null

    val store = PresetStore(plugin.dataFolder.toPath().resolve("presets.toml")) { version ->
        plugin.logger.info("Updated presets.toml to version $version.")
    }.also { Presets.store = it }
    val switch = DeveloperSwitch(plugin)
    val running: Boolean get() = plugin.isEnabled && plugin.services != null
    val services: TracelServices get() = now().services
    val undo: UndoAction get() = now().undo
    val rollback: RollbackAction get() = now().rollback
    val lookup: LookupAction get() = now().lookup
    val inspect: InspectAction get() = now().inspect
    val scrub: ScrubAction get() = now().scrub
    val purge: PurgeAction get() = now().purge
    val status: StatusAction get() = now().status
    val export: ExportAction get() = now().export
    val import: ImportAction get() = now().import
    val coreProtect: CoreProtectImportAction get() = now().coreProtect
    val presets: PresetAction get() = now().presets
    val player: PlayerAction get() = now().player
    val developer: DeveloperAction get() = now().developer

    private fun now(): ActionSet {
        val services = plugin.services ?: error("Tracel is stopped.")
        set?.takeIf { it.services === services }?.let { return it }
        return synchronized(this) {
            set?.takeIf { it.services === services } ?: ActionSet(services, store).also { set = it }
        }
    }
}

private class ActionSet(val services: TracelServices, store: PresetStore) {
    private val nothing = NothingWeCanDo(services)
    val undo = UndoAction(services, nothing)
    val rollback = RollbackAction(services, Highlights(services.plugin))
    val lookup: LookupAction = services.lookup
    val inspect = InspectAction(services)
    val scrub = ScrubAction(services)
    val purge = PurgeAction(services)
    val status = StatusAction(services)
    val export = ExportAction(services)
    val import = ImportAction(services)
    val coreProtect = CoreProtectImportAction(services)
    val presets = PresetAction(store, nothing)
    val player = PlayerAction(services)
    val developer = DeveloperAction(services)
}
