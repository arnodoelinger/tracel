package com.tracel.platform.mod.server

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.scheduler.TracelSchedulers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import net.minecraft.server.MinecraftServer
import java.util.*

/**
 * [TracelSchedulers] of a game with one thread: every region and entity is on it.
 *
 * Once the server has stopped it runs work right where it is asked to, so nothing is left hanging.
 */
internal class ModSchedulers(server: MinecraftServer, override val storage: CoroutineDispatcher) : TracelSchedulers {
    override val global: CoroutineDispatcher = server.asCoroutineDispatcher()
    override val async: CoroutineDispatcher = Dispatchers.Default

    override fun region(location: HolderId.Block): CoroutineDispatcher = global

    override fun entity(entity: UUID): CoroutineDispatcher = global
}
