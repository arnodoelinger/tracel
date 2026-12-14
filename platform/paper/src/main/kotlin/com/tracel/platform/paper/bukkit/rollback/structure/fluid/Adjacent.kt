package com.tracel.platform.paper.bukkit.rollback.structure.fluid

import org.bukkit.block.BlockFace

internal val ADJACENT: List<BlockFace> = BlockFace.entries.filter { it.isCartesian }
