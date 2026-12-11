package com.tracel.plugin.cartridges.entity

import org.bukkit.entity.Entity

/**
 * Hull macher.
 */
internal fun interface HullMatch {
    /**
     * Whether this matcher owns [entity].
     *
     * Several matchers may accept the same hull.
     */
    infix fun matches(entity: Entity): Boolean
}
