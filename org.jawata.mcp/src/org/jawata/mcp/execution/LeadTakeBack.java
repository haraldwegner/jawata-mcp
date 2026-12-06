package org.jawata.mcp.execution;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a lead's take-back of its own code must leave alone: the files that hires outside its own tree wrote while it ran. A lead's
 * take-back puts back only what the lead itself wrote, so when another hire was working or ended outside the lead's tree the take-back
 * keeps only the lead's own writes.
 */
public final class LeadTakeBack {

    private LeadTakeBack() {
    }

    /**
     * True when a hire outside the lead's tree was running now or ended: a running hire from {@code runningOutsideNow}, or an ended event
     * whose plan id is not in the lead's tree.
     */
    public static boolean othersWorked(String leadPlan, List<String> runningOutsideNow, List<HireRegistry.Event> ended) {
        if (!runningOutsideNow.isEmpty()) {
            return true;
        }
        Set<String> tree = treeOf(leadPlan, ended);
        return ended.stream().anyMatch(event -> !tree.contains(event.planId()));
    }

    /**
     * What the lead's take-back works from: when another hire worked, only the files the lead itself wrote; otherwise what was seen.
     */
    public static TreeAttribution.Attribution seen(TreeAttribution.Attribution kept, boolean othersWorked, Set<String> ownWrittenPaths) {
        return othersWorked ? kept.only(ownWrittenPaths) : kept;
    }

    /** The lead's plan id and every ended hire's plan id that its lead chain reaches, repeated until nothing grows. */
    private static Set<String> treeOf(String leadPlan, List<HireRegistry.Event> ended) {
        Set<String> owners = new HashSet<>(Set.of(leadPlan));
        boolean grew = true;
        while (grew) {
            grew = false;
            for (HireRegistry.Event event : ended) {
                if (owners.contains(event.leadId()) && owners.add(event.planId())) {
                    grew = true;
                }
            }
        }
        return owners;
    }
}
