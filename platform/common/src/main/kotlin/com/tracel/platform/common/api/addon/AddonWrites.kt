package com.tracel.platform.common.api.addon

import com.tracel.api.actor.Actor
import com.tracel.api.addon.AddonRecorder
import com.tracel.api.result.Result
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import com.tracel.api.write.WriteError

/**
 * What an addon's registries need from a running `Tracel`: writing history down.
 */
public interface AddonWrites {
    /**
     * The recorder for addon [addon]; batches it hands out are owned by [owned].
     */
    public fun recorder(addon: String, owned: Owned): AddonRecorder

    /**
     * Finishes what the addon behind reversible event [kind] was not told yet,
     * now that it is here.
     */
    public fun reconcile(kind: String)

    /**
     * Writes a custom event [name] with [text], as [by]'s doing or [addon]'s own.
     */
    public suspend fun record(
        addon: String,
        name: NamespacedName,
        text: String,
        by: Actor?,
        at: BlockPlace?,
    ): Result<Unit, WriteError>
}
