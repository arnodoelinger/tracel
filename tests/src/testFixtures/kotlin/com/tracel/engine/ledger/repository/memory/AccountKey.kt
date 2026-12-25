package com.tracel.engine.ledger.repository.memory

import com.tracel.engine.model.world.packPair

@JvmInline
internal value class AccountKey(val raw: Long) {
    companion {
        fun pack(holder: Int, item: Int): AccountKey =
            AccountKey(packPair(holder, item))
    }
}
