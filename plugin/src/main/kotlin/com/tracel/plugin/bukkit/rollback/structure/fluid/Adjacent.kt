package com.tracel.plugin.bukkit.rollback.structure.fluid

import com.tracel.annotations.Unstable
import org.bukkit.block.BlockFace

@Unstable
internal val ADJACENT: List<BlockFace> = BlockFace.entries.filter { it.isCartesian }
