package com.akiip.ingestion.application.chunking;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pulls "exact-match" facts out of a chunk so search can filter on them later. Embeddings are good at
 * meaning but bad at exact identifiers: a user pasting "ERR-1042" or "UpiSwitchTimeoutHigh" should hit
 * the chunk that mentions exactly that, not one that is merely similar.
 *
 * <ul>
 *   <li>errorCodes  - ERR-1042, PAY_5001, ORA-00942, and codes after "error/response/reason code" (U30, ZM)</li>
 *   <li>httpStatuses - "HTTP 504", "status 503", "status code: 429"</li>
 *   <li>exceptions  - SocketTimeoutException, OutOfMemoryError</li>
 *   <li>alertNames  - "alert: HighErrorRate", "alertname=UpiSwitchTimeoutHigh", "[FIRING:2] KafkaLagHigh"</li>
 *   <li>piiRedacted - how many redaction placeholders (Day 9) the chunk contains, per type: {"VPA": 2}</li>
 * </ul>
 * Only non-empty lists are returned; each list keeps first-seen order and at most 20 values.
 */
public final class ChunkMetadataExtractor {

    static final int MAX_VALUES = 20;

    private static final Pattern PREFIXED_CODE = Pattern.compile("\\b([A-Z]{2,10}[-_]\\d{2,6})\\b");
    private static final Pattern LABELLED_CODE = Pattern.compile(
            "\\b(?i:error|response|reason|result|decline)\\s+(?i:code)\\s*[:=]?\\s*[\"'`]?([A-Z0-9][A-Z0-9_-]{1,11})\\b");
    private static final Pattern HTTP_STATUS = Pattern.compile(
            "\\b(?i:http|status(?:\\s+code)?)\\s*[:=]?\\s*([1-5]\\d{2})\\b");
    private static final Pattern EXCEPTION = Pattern.compile(
            "\\b(?:[a-z][\\w]*\\.)*([A-Z][A-Za-z0-9]*(?:Exception|Error))\\b");
    private static final Pattern LABELLED_ALERT = Pattern.compile(
            "\\b(?i:alert(?:name)?)\\s*[:=]\\s*[\"'`]?([A-Za-z][A-Za-z0-9_.:-]{2,})");
    /** Placeholders written by PiiRedactor: &lt;VPA:7f3a9c21&gt;, &lt;CARD:5d1e9a07:1111&gt;, &lt;SECRET:JWT&gt;. */
    private static final Pattern REDACTION_PLACEHOLDER = Pattern.compile(
            "<(CARD|AADHAAR|PAN|EMAIL|VPA|PHONE):[0-9a-f]{8}(?::\\d{4})?>|<SECRET:([A-Z_]+)>");

    private static final Pattern FIRING_ALERT = Pattern.compile("\\[FIRING(?::\\d+)?]\\s*([A-Za-z][A-Za-z0-9_.:-]{2,})");

    /** Look like codes but are standards / versions, not errors. */
    private static final Set<String> NOT_ERROR_CODES = Set.of("ISO", "RFC", "SHA", "UTF", "TLS", "AES", "JDK", "JSR", "CVE");

    private ChunkMetadataExtractor() {
    }

    public static Map<String, Object> extract(String text) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        put(metadata, "errorCodes", errorCodes(text));
        put(metadata, "httpStatuses", collect(HTTP_STATUS, text));
        put(metadata, "exceptions", collect(EXCEPTION, text));
        put(metadata, "alertNames", alertNames(text));
        Map<String, Integer> redacted = redactionCounts(text);
        if (!redacted.isEmpty()) {
            metadata.put("piiRedacted", redacted);
        }
        return metadata;
    }

    private static Map<String, Integer> redactionCounts(String text) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Matcher matcher = REDACTION_PLACEHOLDER.matcher(text);
        while (matcher.find()) {
            String type = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            counts.merge(type, 1, Integer::sum);
        }
        return counts;
    }

    private static Set<String> errorCodes(String text) {
        Set<String> codes = new LinkedHashSet<>();
        for (String code : collect(PREFIXED_CODE, text)) {
            String prefix = code.split("[-_]")[0];
            if (!NOT_ERROR_CODES.contains(prefix)) {
                codes.add(code);
            }
        }
        codes.addAll(collect(LABELLED_CODE, text));
        return codes;
    }

    private static Set<String> alertNames(String text) {
        Set<String> names = new LinkedHashSet<>();
        for (String name : collect(LABELLED_ALERT, text)) {
            String clean = trimTrailingPunctuation(name);
            if (looksLikeAlertName(clean)) {
                names.add(clean);
            }
        }
        for (String name : collect(FIRING_ALERT, text)) {
            names.add(trimTrailingPunctuation(name));
        }
        return names;
    }

    /** "KafkaLagHigh." at the end of a sentence -> "KafkaLagHigh" (names may contain . : - but don't end with them). */
    private static String trimTrailingPunctuation(String name) {
        return name.replaceAll("[.:-]+$", "");
    }

    /** "HighErrorRate", "upi_switch_timeout", "kafka.lag" yes; "the", "when" (from "Alert: when ...") no. */
    private static boolean looksLikeAlertName(String name) {
        long capitals = name.chars().filter(Character::isUpperCase).count();
        return capitals >= 2 || name.contains("_") || name.contains("-") || name.contains(".");
    }

    private static Set<String> collect(Pattern pattern, String text) {
        Set<String> values = new LinkedHashSet<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            values.add(matcher.group(1));
        }
        return values;
    }

    private static void put(Map<String, Object> metadata, String key, Set<String> values) {
        if (!values.isEmpty()) {
            List<String> list = new ArrayList<>(values);
            metadata.put(key, List.copyOf(list.subList(0, Math.min(MAX_VALUES, list.size()))));
        }
    }
}
