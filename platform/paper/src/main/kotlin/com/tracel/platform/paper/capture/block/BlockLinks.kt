package com.tracel.platform.paper.capture.block

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.game.cell
import com.tracel.platform.game.item.Cargo
import com.tracel.platform.game.item.cargoAt
import com.tracel.platform.game.item.holderAt
import com.tracel.platform.game.item.partnerOf
import com.tracel.platform.game.item.rolledCargoAt
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.handle
import org.bukkit.block.Block
import org.bukkit.block.Container

/**
 * Holder identity for a block. Halves of a large chest share the account of the lesser one.
 */
fun Block.toHolderId(): HolderId.Block = world.handle.holderAt(at)

/**
 * The other half of a large chest.
 */
fun Block.otherHalf(): HolderId.Block? = world.handle.run { partnerOf(at)?.let { HolderId.Block(cell(it)) } }

/**
 * What this block keeps, only its own half if it is a large chest. `null` if it is not for that.
 */
internal fun Block.cargo(): Cargo? = world.handle.cargoAt(at)

/**
 * Same as [cargo], with the loot nobody has rolled yet: it is about to fall out.
 */
internal fun Block.rolledCargo(): Cargo? = world.handle.rolledCargoAt(at)

/**
 * @return whether this block has a container.
 */
fun Block.container(): Container? = if (mayHaveTile()) getState(false) as? Container else null
