package com.tracel.platform.common.api.history

import com.tracel.engine.log.lookup.ChangeMatch
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.opaque
import com.tracel.platform.common.capture.nbt.EntityEssence
import com.tracel.platform.common.server.said

/**
 * `contains:` reads signs and events, `name:` reads entities (items are found by their keys).
 *
 * Asked both at once, nothing has both.
 */
internal class ChangeSearch private constructor(private val text: String?, val name: String?) : ChangeMatch {
    override fun block(shape: BlockShape): Boolean =
        name == null && text != null && shape.said?.contains(text, ignoreCase = true) == true

    override fun entity(shape: EntityShape): Boolean =
        text == null && name != null &&
                shape.extras.opaque?.let { EntityEssence.customName(it.bytes) }?.contains(name, ignoreCase = true) == true

    override fun event(text: String): Boolean =
        name == null && this.text != null && text.contains(this.text, ignoreCase = true)

    companion {
        fun of(text: String?, name: String?): ChangeSearch? =
            if (text == null && name == null) null else ChangeSearch(text, name)
    }
}
