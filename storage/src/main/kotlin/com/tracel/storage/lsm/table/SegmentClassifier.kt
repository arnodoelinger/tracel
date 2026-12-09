package com.tracel.storage.lsm.table

/**
 * Says which family of segments a row belongs to. The engine knows nothing about keys;
 * whoever opens it does.
 */
fun interface SegmentClassifier {
    /**
     * @param keyTag the first byte of the user key
     * @param valueFirst the first byte of the value, or `-1` without one
     */
    fun categoryOf(keyTag: Int, valueFirst: Int): Int

    /**
     * Where a deletion of [key] goes.
     */
    fun categoryOfDeleted(key: ByteArray): Int = categoryOf(key[0].toInt() and 0xFF, -1)

    companion {
        const val STATE = 0

        val classifier = SegmentClassifier { _, _ -> STATE }
    }
}
