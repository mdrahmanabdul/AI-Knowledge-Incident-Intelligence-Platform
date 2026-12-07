package com.akiip.commons.redaction;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Redacted text plus how many values of each type were replaced. Counts only, never the values,
 * so the result can be logged and stored.
 */
public record RedactionResult(String text, Map<PiiType, Integer> counts) {

    public RedactionResult {
        EnumMap<PiiType, Integer> copy = new EnumMap<>(PiiType.class);   // (EnumMap(Map) fails on an empty map)
        copy.putAll(counts);
        counts = Collections.unmodifiableMap(copy);
    }

    public int total() {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** {"VPA": 2, "PHONE": 1} with string keys, ready for JSON. */
    public Map<String, Integer> countsByName() {
        Map<String, Integer> byName = new LinkedHashMap<>();
        counts.forEach((type, count) -> byName.put(type.name(), count));
        return byName;
    }
}
