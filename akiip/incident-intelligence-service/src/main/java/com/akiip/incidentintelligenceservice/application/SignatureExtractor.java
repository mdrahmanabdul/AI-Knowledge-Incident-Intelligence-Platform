package com.akiip.incidentintelligenceservice.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Error signatures in alert text (Day 21): the same kinds of identifiers ingestion extracts from documents
 * (ChunkMetadataExtractor), so an incident and a runbook "talk about the same thing" when they share one.
 */
public final class SignatureExtractor {

    private static final Pattern PREFIXED_CODE = Pattern.compile("\\b([A-Z]{2,10}[-_]\\d{2,6})\\b");
    private static final Pattern LABELLED_CODE = Pattern.compile(
            "\\b(?i:error|response|reason|result|decline)\\s+(?i:code)\\s*[:=]?\\s*[\"'`]?([A-Z0-9][A-Z0-9_-]{1,11})\\b");
    private static final Pattern EXCEPTION = Pattern.compile("\\b(?:[a-z][\\w]*\\.)*([A-Z][A-Za-z0-9]*(?:Exception|Error))\\b");
    private static final Set<String> NOT_ERRORS = Set.of("ISO-8601", "UTF-8", "SHA-256", "RFC-9457", "TLS-1");
    private static final int MAX = 20;

    private SignatureExtractor() {
    }

    public static List<String> extract(String... texts) {
        Set<String> found = new LinkedHashSet<>();
        for (String text : texts) {
            if (text == null) {
                continue;
            }
            for (Pattern pattern : List.of(PREFIXED_CODE, LABELLED_CODE, EXCEPTION)) {
                Matcher matcher = pattern.matcher(text);
                while (matcher.find() && found.size() < MAX) {
                    String value = matcher.group(1);
                    if (!NOT_ERRORS.contains(value) && !value.matches("\\d+")) {
                        found.add(value);
                    }
                }
            }
        }
        return List.copyOf(found);
    }
}
