package com.tracel.platform.paper.command.tree

import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.api.CommandApi
import com.tracel.platform.paper.bukkit.shadow.GenesisAudit
import com.tracel.platform.paper.capture.CaptureQueues
import com.tracel.platform.paper.command.action.*
import com.tracel.platform.paper.command.action.support.NothingWeCanDo
import com.tracel.platform.paper.command.action.support.RollbackLimits
import com.tracel.platform.paper.command.highlight.Highlights
import com.tracel.platform.paper.command.preset.PresetStore
import com.tracel.platform.paper.command.preset.Presets
import com.tracel.platform.paper.command.scrub.Scrubs
import com.tracel.platform.paper.listener.session.specifics.InspectorState
import kotlinx.coroutines.CoroutineScope
import org.bukkit.plugin.Plugin
import java.nio.file.Path

/**
 * What the command tree runs.
 */
internal class CommandActions(val plugin: TracelPlugin) {
    val store = PresetStore(plugin.dataFolder.toPath().resolve("presets.toml")) { version ->
        plugin.logger.info("Updated presets.toml to version $version.")
    }.also { Presets.store = it }
    val switch = DeveloperSwitch(plugin)
    val running: Boolean get() = plugin.isEnabled && plugin.actions != null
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
    val presets: PresetAction get() = PresetAction(store, now().nothing)
    val developer: DeveloperAction get() = now().developer
    val exportDirectory: Path get() = now().exportDirectory

    private fun now(): ActionSet = plugin.actions ?: error("Tracel is stopped.")
}

/**
 * The commands of one start of `Tracel`; the next start makes them anew.
 */
internal class ActionSet(
    plugin: Plugin,
    scope: CoroutineScope,
    store: StoreAdmin,
    inspectors: InspectorState,
    genesis: GenesisAudit?,
    captures: CaptureQueues,
    val exportDirectory: Path,
    limits: RollbackLimits,
    scrubs: Scrubs,
    api: CommandApi,
    val lookup: LookupAction,
    val coreProtect: CoreProtectImportAction,
) {
    val nothing = NothingWeCanDo(plugin)
    val undo = UndoAction(
        scope = scope,
        limits = limits,
        api = api,
        nothing = nothing,
    )
    val rollback = RollbackAction(
        scope = scope,
        limits = limits,
        api = api,
        highlights = Highlights(plugin),
    )
    val inspect = InspectAction(inspectors, genesis)
    val scrub = ScrubAction(
        scope = scope,
        scrubs = scrubs,
        api = api,
    )
    val purge = PurgeAction(scope, api)
    val status = StatusAction(
        plugin = plugin,
        scope = scope,
        api = api,
    )
    val export = ExportAction(scope, api)
    val import = ImportAction(scope, api)
    val developer = DeveloperAction(
        scope = scope,
        store = store,
        captures = captures,
    )
}
