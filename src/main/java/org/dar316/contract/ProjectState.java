package org.dar316.contract;


import java.util.Map;

public record ProjectState(
        String projectStatus,
        Map<String, Integer> paragraphCounts,
        Map<String, Integer> altCounts,
        int translateAlt) {

    public ProjectState {
        paragraphCounts = Map.copyOf(paragraphCounts);
        altCounts = Map.copyOf(altCounts);
    }

    public int paragraphsTotal() {
        return paragraphCounts.values().stream().mapToInt(Integer::intValue).sum();
    }

    public int paragraphsTranslated() {
        return paragraphCounts.getOrDefault("translated", 0);
    }

    public int paragraphsPending() {
        return paragraphCounts.getOrDefault("pending", 0);
    }

    public int altTranslated() {
        return altCounts.getOrDefault("translated", 0);
    }
}
