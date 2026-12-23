package com.tracel.storage.chrono.capsule

import com.tracel.annotations.Stored

@Stored
enum class CapsuleSection {
    SUBJECTS,
    ACTORS,
    KINDS,
    CELLS,
    ROWS,
    TAIL,

    ;

    companion {
        val COUNT: Int = entries.size
    }
}
