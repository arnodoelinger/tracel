package com.tracel.storage.chrono.capsule

import com.tracel.annotations.Stored

@Stored
enum class ExtraSide {
    ENTRY,
    EXIT,
    AFTER,
    BREAK,

    ;

    val isCell: Boolean get() = this == ENTRY || this == EXIT
}
