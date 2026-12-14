package com.tracel.platform.paper.integration.coreprotect.codes

import com.tracel.annotations.Unstable

@Unstable
internal val EXPLOSIVE = setOf(
    "tnt", "creeper", "explosion", "end_crystal", "ender_crystal", "wither", "wither_skull", "fireball",
    "ghast", "tnt_minecart", "bed", "respawn_anchor", "enderdragon", "ender_dragon", "wind_charge",
)

@Unstable
internal val MOB_ALIASES = mapOf("enderdragon" to "ender_dragon", "ender_crystal" to "end_crystal")
