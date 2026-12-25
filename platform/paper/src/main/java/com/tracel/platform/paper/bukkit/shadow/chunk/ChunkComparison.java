package com.tracel.platform.paper.bukkit.shadow.chunk;

import com.tracel.annotations.RunsOn;
import com.tracel.annotations.ThreadContext;
import com.tracel.platform.paper.services.monitoring.TickBudget;
import com.tracel.platform.paper.services.monitoring.TickBudgets;

/**
 * A chunk as it was made next to the same chunk now.
 */
public final class ChunkComparison {
    private final SectionHandles handles;
    private final Object made;
    private final Object live;
    private int next;

    public ChunkComparison(SectionHandles handles, Object made, Object live) {
        this.handles = handles;
        this.made = made;
        this.live = live;
    }

    /**
     * Compares as many sections as this tick has room for, one at least; {@code true}
     * when there are none left. {@code changed} gets a cell with its height in it,
     * see {@link Cells}.
     */
    @RunsOn(ThreadContext.REGION)
    public boolean goOn(SectionShadow.Changed changed) {
        Object[] then = handles.sections(made);
        Object[] now = handles.sections(live);
        int lowest = handles.minSectionY(live);
        TickBudget budget = TickBudgets.INSTANCE.here();
        for (boolean looked = false; next < then.length; looked = true) {
            if (looked && budget != null && budget.exhausted()) return false;
            int i = next++;
            if (i >= now.length || then[i] == null || now[i] == null) continue;
            int bottom = Cells.bottomOf(lowest + i);
            SectionShadow.over(handles, then[i])
                    .diff(handles, now[i], (index, was, isNow) -> changed.at(bottom | index, was, isNow));
        }
        return true;
    }
}
