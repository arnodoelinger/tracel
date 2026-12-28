package com.tracel.platform.common.monitoring

import com.tracel.engine.store.admin.WritesStop
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StorageGuardTest {
    @Test
    fun `a healthy store with nothing lost keeps the server up`() {
        assertNull(StorageGuard.verdict(null, 0))
    }

    @Test
    fun `a full disk goes down at once`() {
        assertNotNull(StorageGuard.verdict(WritesStop(System.currentTimeMillis(), IOException("No space left on device")), 0))
    }

    @Test
    fun `one lost event is enough`() {
        assertNotNull(StorageGuard.verdict(null, 1))
    }
}
