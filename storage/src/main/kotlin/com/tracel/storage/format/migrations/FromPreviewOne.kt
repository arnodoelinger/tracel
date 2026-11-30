package com.tracel.storage.format.migrations

import com.tracel.storage.format.FormatVersion
import com.tracel.storage.format.Migration

/**
 * 1.0, which is preview 1, to 1.1.
 *
 * Everything that changed on disk between two releases is one step: nothing in between was ever shipped.
 */
internal object FromPreviewOne {
    val STEP = Migration(
        FormatVersion(1, 0),
        FormatVersion(1, 1),
        groundwork = {
            RolledSets.fold(it)
            WorldToCapsules.convert(it)
        },
    ) { }
}
