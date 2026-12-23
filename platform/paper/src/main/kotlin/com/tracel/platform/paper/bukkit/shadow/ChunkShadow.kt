package com.tracel.platform.paper.bukkit.shadow

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import java.util.*

/**
 * One chunk as `Tracel` last saw it, section by section, and what it was told about since.
 */
internal class ChunkShadow(
    val world: UUID,
    val x: Int,
    val z: Int,
    val minSectionY: Int,
    private val sections: Array<SectionShadow?>,
) {
    /**
     * A cell that changed with nobody saying so, waiting one more look before it is history.
     */
    class Suspect(val sectionY: Int, val index: Int, val was: String, val now: String, val millis: Long)

    private val explained = arrayOfNulls<BitSet>(sections.size)
    private var suspects = ArrayList<Suspect>()

    /**
     * [System.nanoTime] of the last look.
     */
    @Volatile
    var lookedAt: Long = System.nanoTime(); private set

    /**
     * Unloaded at this [System.nanoTime]: no more looks, only the last suspects to settle.
     */
    @Volatile
    var retiredAt: Long = 0L; private set

    /**
     * Bytes the copies take.
     */
    var bytes: Long = sections.sumOf { it?.bytes?.toLong() ?: 0L }; private set

    /**
     * Something Tracel accounts for touched the cell at world height [y], column [cx], [cz] inside the chunk.
     */
    @Synchronized
    fun explain(cx: Int, y: Int, cz: Int) {
        explainedIn(y shr 4)?.set(((y and 15) shl 8) or (cz shl 4) or cx)
    }

    /**
     * [explain], for all [cells] of section [sectionY], a bit each.
     */
    @Synchronized
    fun explain(sectionY: Int, cells: LongArray) {
        explainedIn(sectionY)?.or(BitSet.valueOf(cells))
    }

    /**
     * Compares the live [chunk] with the copy: suspects from the look before that nobody explained since come back,
     * new ones wait, every section that changed is copied again and the explanations start over.
     */
    @Synchronized
    @RunsOn(ThreadContext.REGION)
    fun look(handles: SectionHandles, chunk: Any, ignore: (String, String) -> Boolean): List<Suspect> {
        val confirmed = settle()
        val live = handles.sections(chunk)
        val now = System.currentTimeMillis()
        for (i in sections.indices) {
            val section = live.getOrNull(i) ?: continue
            val copy = sections[i]
            if (copy == null) {
                sections[i] = SectionShadow.of(handles, section)
                continue
            }
            val sectionY = minSectionY + i
            val bits = explained[i]
            val differed = copy.diff(handles, section) { index, was, isNow ->
                if (bits?.get(index) == true) return@diff
                if (handles.block(was) === handles.block(isNow)) return@diff
                val before = handles.name(was)
                val after = handles.name(isNow)
                if (!ignore(before, after)) suspects += Suspect(sectionY, index, before, after, now)
            }
            if (differed) {
                val fresh = SectionShadow.of(handles, section)
                bytes += fresh.bytes - copy.bytes
                sections[i] = fresh
            }
        }
        explained.fill(null)
        lookedAt = System.nanoTime()
        return confirmed
    }

    /**
     * Takes every section as it stands now and forgets what was waiting:
     * whatever happened is not to be logged.
     */
    @Synchronized
    fun absorb(handles: SectionHandles, chunk: Any) {
        val live = handles.sections(chunk)
        for (i in sections.indices) {
            val section = live.getOrNull(i) ?: continue
            val fresh = SectionShadow.of(handles, section)
            bytes += fresh.bytes - (sections[i]?.bytes ?: 0)
            sections[i] = fresh
        }
        explained.fill(null)
        suspects = ArrayList()
        lookedAt = System.nanoTime()
    }

    /**
     * The chunk is going: the copies go now, the suspects once [settle] has had them.
     */
    @Synchronized
    fun retire() {
        sections.fill(null)
        bytes = 0
        retiredAt = System.nanoTime()
    }

    /**
     * Whether a look left anything waiting for its next one.
     */
    @Synchronized
    fun suspects(): Boolean = suspects.isNotEmpty()

    /**
     * The suspects nobody explained since they were seen; they leave the shadow.
     */
    @Synchronized
    fun settle(): List<Suspect> {
        if (suspects.isEmpty()) return emptyList()
        val out = suspects.filter { s -> explained[s.sectionY - minSectionY]?.get(s.index) != true }
        suspects = ArrayList()
        return out
    }

    private fun explainedIn(sectionY: Int): BitSet? {
        val section = sectionY - minSectionY
        if (section !in sections.indices) return null
        return explained[section] ?: BitSet(SectionShadow.CELLS).also { explained[section] = it }
    }
}
