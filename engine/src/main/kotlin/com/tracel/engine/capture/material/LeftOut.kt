package com.tracel.engine.capture.material

import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.ItemKey

/**
 * What the admin wants to stay out of the item history.
 */
public interface LeftOut {
    public fun item(key: ItemKey): Boolean

    public fun holder(holder: HolderId): Boolean

    companion {
        public val nothing: LeftOut = object : LeftOut {
            override fun item(key: ItemKey): Boolean = false
            override fun holder(holder: HolderId): Boolean = false
        }
    }
}

internal fun LeftOut.covers(holder: HolderId, item: ItemKey): Boolean = item(item) || holder(holder)

internal fun LeftOut.trim(flow: Flow): Flow? {
    if (item(flow.itemKey)) return null
    val noSource = holder(flow.source)
    val noDestination = holder(flow.destination)
    return when {
        !noSource && !noDestination -> flow
        noSource && noDestination -> null
        noSource && flow.destination is HolderId.Sink || noDestination && flow.source is HolderId.Source -> null
        noSource -> flow.copy(source = HolderId.Source(SourceKind.UNTRACKED_GAP), kind = FlowKind.MINT)
        else -> flow.copy(destination = HolderId.Sink(SinkKind.UNTRACKED_GAP), kind = FlowKind.BURN)
    }
}
