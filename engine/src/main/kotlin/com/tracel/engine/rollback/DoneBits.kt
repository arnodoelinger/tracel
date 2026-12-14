package com.tracel.engine.rollback

import java.util.BitSet

/** The journal's [completed] entries below [count], as bits. */
internal fun doneBits(completed: Set<Int>, count: Int): BitSet =
    BitSet(count).also { bits -> for (index in completed) if (index in 0 until count) bits.set(index) }
