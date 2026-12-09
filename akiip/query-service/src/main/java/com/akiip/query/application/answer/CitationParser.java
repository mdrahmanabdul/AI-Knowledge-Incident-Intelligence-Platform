package com.akiip.query.application.answer;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the source numbers cited in a text: "[1]", "[2][3]" and "[1, 4]" (Day 13). */
public final class CitationParser {

    static final Pattern MARKER = Pattern.compile("\\[(\\d{1,2}(?:\\s*,\\s*\\d{1,2})*)]");

    private CitationParser() {
    }

    /** Cited numbers in order of first appearance. */
    public static Set<Integer> cited(String text) {
        Set<Integer> numbers = new LinkedHashSet<>();
        if (text == null) {
            return numbers;
        }
        Matcher matcher = MARKER.matcher(text);
        while (matcher.find()) {
            for (String part : matcher.group(1).split(",")) {
                numbers.add(Integer.parseInt(part.strip()));
            }
        }
        return numbers;
    }

    /**
     * Removes citations of sources that do not exist (the model wrote [9] but there were 5 sources).
     * "[2, 9]" becomes "[2]"; "[9]" disappears.
     */
    public static String removeUnknown(String text, int sourceCount) {
        if (text == null) {
            return null;
        }
        Matcher matcher = MARKER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            StringBuilder kept = new StringBuilder();
            for (String part : matcher.group(1).split(",")) {
                int n = Integer.parseInt(part.strip());
                if (n >= 1 && n <= sourceCount) {
                    kept.append(kept.isEmpty() ? "" : ", ").append(n);
                }
            }
            matcher.appendReplacement(out, kept.isEmpty() ? "" : Matcher.quoteReplacement("[" + kept + "]"));
        }
        matcher.appendTail(out);
        return out.toString().replaceAll(" +([.,;:])", "$1");
    }
}
