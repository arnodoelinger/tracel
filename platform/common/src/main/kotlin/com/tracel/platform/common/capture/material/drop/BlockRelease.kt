package com.tracel.platform.common.capture.material.drop

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos

/**
 * [holder] lets go of its [contents] [at] this place, or of all the ledger believes it has.
 *
 * Deaths use the same path and are not blocks.
 */
public data class BlockRelease(val holder: HolderId, val at: BlockPos, val contents: Map<ItemKey, Long>? = null)

/**
 * Everything the ledger believes to be in the block placed here falls out.
 */
public val BlockPos.released: BlockRelease get() = BlockRelease(HolderId.PlacedBlock(this), this)
