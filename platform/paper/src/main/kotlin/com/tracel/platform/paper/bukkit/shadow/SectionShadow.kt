package com.tracel.platform.paper.bukkit.shadow

import java.util.Arrays

internal class SectionShadow private constructor(
    private val palette: Any,
    private val bits: Int,
    private val raw: LongArray,
) {
    val bytes: Int get() = raw.size * Long.SIZE_BYTES

    fun diff(handles: SectionHandles, section: Any, changed: (Int, Any, Any) -> Unit): Boolean {
        val data = handles.data(section)
        val storage = handles.storage(data)
        val livePalette = handles.palette(data)
        val liveBits = handles.bits(storage)
        val liveRaw = handles.raw(storage)
        if (livePalette !== palette || liveBits != bits) return diffAll(handles, livePalette, liveBits, liveRaw, changed)
        if (bits == 0) return false

        val perLong = Long.SIZE_BITS / bits
        val mask = (1L shl bits) - 1
        var any = false
        var word = Arrays.mismatch(raw, liveRaw)
        while (word >= 0) {
            val was = raw[word]
            val now = liveRaw[word]
            for (k in 0 until perLong) {
                val index = word * perLong + k
                if (index >= CELLS) break
                val a = ((was ushr (k * bits)) and mask).toInt()
                val b = ((now ushr (k * bits)) and mask).toInt()
                if (a != b) {
                    any = true
                    changed(index, handles.state(palette, a), handles.state(palette, b))
                }
            }
            val next = Arrays.mismatch(raw, word + 1, raw.size, liveRaw, word + 1, liveRaw.size)
            word = if (next < 0) -1 else word + 1 + next
        }
        return any
    }

    // The palette was rebuilt or resized: IDs no longer line up, so every cell is read and its state compared
    private fun diffAll(handles: SectionHandles, livePalette: Any, liveBits: Int, liveRaw: LongArray, changed: (Int, Any, Any) -> Unit): Boolean {
        val old = Lookup(handles, palette)
        val new = Lookup(handles, livePalette)
        var any = false
        for (index in 0 until CELLS) {
            val was = old.state(idAt(raw, bits, index))
            val now = new.state(idAt(liveRaw, liveBits, index))
            if (was !== now) {
                any = true
                changed(index, was, now)
            }
        }
        return any
    }

    private class Lookup(private val handles: SectionHandles, private val palette: Any) {
        private val seen = HashMap<Int, Any>()

        fun state(id: Int): Any = seen.getOrPut(id) { handles.state(palette, id) }
    }

    companion {
        const val CELLS: Int = 4096

        fun of(handles: SectionHandles, section: Any): SectionShadow {
            val data = handles.data(section)
            val storage = handles.storage(data)
            return SectionShadow(handles.palette(data), handles.bits(storage), handles.raw(storage).clone())
        }

        private fun idAt(raw: LongArray, bits: Int, index: Int): Int {
            if (bits == 0) return 0
            val perLong = Long.SIZE_BITS / bits
            val word = index / perLong
            return ((raw[word] ushr ((index - word * perLong) * bits)) and ((1L shl bits) - 1)).toInt()
        }
    }
}
