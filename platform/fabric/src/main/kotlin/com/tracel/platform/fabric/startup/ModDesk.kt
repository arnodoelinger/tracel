package com.tracel.platform.fabric.startup

import com.tracel.engine.store.admin.StoreWorkbench
import com.tracel.platform.common.command.developer.DeveloperDesk
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.fabric.TracelMod

/**
 * [DeveloperDesk] over [mod].
 */
internal class ModDesk(private val mod: TracelMod) : DeveloperDesk {
    override val running: Boolean get() = mod.runtime != null

    override fun settle(caller: Caller, done: String, work: suspend StoreWorkbench.() -> Unit) {
        mod.runtime?.bench?.run(caller, done, work)
    }

    override fun switch(on: Boolean, done: (Throwable?) -> Unit) {
        val server = mod.server ?: return
        server.execute {
            val failure = try {
                if (on) mod.resume() else mod.halt()
                null
            } catch (failure: Throwable) {
                failure
            }
            done(failure)
            server.playerList.players.forEach(server.commands::sendCommands)
        }
    }
}
