package com.tracel.platform.common.command

import com.tracel.api.admin.Admin
import com.tracel.platform.common.command.data.Export
import com.tracel.platform.common.command.data.Import
import com.tracel.platform.common.command.data.Migrate
import com.tracel.platform.common.command.data.Purge
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.usage
import kotlinx.coroutines.CoroutineScope

/**
 * `/tracel data`: the history as a whole, taken out, brought in or thrown away.
 */
public class DataCommand(
    scope: CoroutineScope,
    admin: Admin,
    server: GameServer,
    migrates: Boolean = true,
) {
    private val migration = Migrate(scope, admin)

    public val branch: Branch = command("data", Permission.DATA) {
        run { it.caller.usage("data") }
        this += Export(scope, admin).branch
        this += Import(scope, admin).branch
        if (migrates) this += migration.branch
        this += Purge(scope, admin, server).branch
    }

    /**
     * Takes the history of `CoreProtect` over.
     */
    public fun migrate(caller: Caller): Unit = migration.migrate(caller)
}
