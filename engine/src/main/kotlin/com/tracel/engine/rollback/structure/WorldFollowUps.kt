package com.tracel.engine.rollback.structure

import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.WorldChange
import com.tracel.model.world.block.BlockShape

/**
 * Block [steps] replanned over everything that happened to their cells,
 * not only what the filter picked.
 *
 * What the world did by itself after a picked change belongs to it:
 * dirt placed and grassed over is still that dirt. Somebody else's change ends
 * the run, and the cell then has to stand exactly as the run left it.
 *
 * @return the new steps and the world's sequences they take along.
 */
public fun WorldRules.followWorld(
    steps: List<StructureStep>,
    history: List<WorldChange>,
    picked: (Long) -> Boolean,
): Followed {
    val cells = HashMap<BlockPos, MutableList<WorldChange>>()
    for (change in history) {
        if (change.subject !is ChangeSubject.Block || change.cause.isBookkeeping) continue
        cells.getOrPut(change.at) { ArrayList() } += change
    }
    for (changes in cells.values) changes.sortBy { it.seq.raw }

    val out = ArrayList<StructureStep>(steps.size)
    val taken = ArrayList<Long>()
    val planned = steps.mapNotNullTo(HashSet()) { (it as? StructureStep.SetBlock)?.at }
    val uncovered = ArrayList<Pair<BlockPos, Long>>()

    for (step in steps) {
        val changes = (step as? StructureStep.SetBlock)?.let { cells[it.at] }
        val last = changes?.indexOfLast { picked(it.seq.raw) } ?: -1
        if (step !is StructureStep.SetBlock || changes == null || last < 0) {
            out += step
            continue
        }

        var first = last
        for (i in last - 1 downTo 0) {
            val earlier = changes[i]
            val mine = picked(earlier.seq.raw)
            if (!mine && !earlier.byWorld()) break
            if (!sameState(earlier.after(), changes[i + 1].before())) break
            if (mine) first = i
        }

        var expected = changes[last].after()
        var end = last
        while (end + 1 < changes.size) {
            val next = changes[end + 1]
            if (!next.byWorld() || !sameState(expected, next.before())) break
            expected = next.after()
            end++
        }

        val target = changes[first].before()
        for (i in first..end) if (!picked(changes[i].seq.raw)) taken += changes[i].seq.raw
        if (isEmpty(target) && !isEmpty(expected)) uncovered += step.at to changes[first].seq.raw
        if (target != expected) out += StructureStep.SetBlock(step.at, target, expected)
    }

    for ([at, since] in uncovered) {
        val below = BlockPos(at.world, at.x, at.y - 1, at.z)
        if (below in planned) continue
        val latest = cells[below]?.last() ?: continue
        if (latest.seq.raw < since || !latest.byWorld() || !smothers(latest.before(), latest.after())) continue
        out += StructureStep.SetBlock(below, latest.before(), latest.after())
        taken += latest.seq.raw
    }
    return Followed(out, taken)
}

/**
 * What [followWorld] made of a plan.
 */
public class Followed(public val steps: List<StructureStep>, public val taken: List<Long>)

private fun WorldChange.byWorld(): Boolean = causedBy == null && cause.isNatural

private fun WorldChange.before(): BlockShape = (subject as ChangeSubject.Block).before

private fun WorldChange.after(): BlockShape = (subject as ChangeSubject.Block).after
