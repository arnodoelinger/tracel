package com.tracel.engine.capture.material

import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.holder.SourceKind
import com.tracel.model.item.ItemKey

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

/**
 * What is left of [flow], or `null` if nothing is.
 */
internal fun LeftOut.trim(flow: Flow): Flow? {
    if (item(flow.itemKey)) return null
    val from = flow.source.takeUnless(::holder)
    val to = flow.destination.takeUnless(::holder)
    return when {
        from != null && to != null -> flow
        to != null && to !is HolderId.Sink ->
            flow.copy(source = HolderId.Source(SourceKind.UNTRACKED_GAP), kind = FlowKind.MINT)
        from != null && from !is HolderId.Source ->
            flow.copy(destination = HolderId.Sink(SinkKind.UNTRACKED_GAP), kind = FlowKind.BURN)
        else -> null
    }
}
