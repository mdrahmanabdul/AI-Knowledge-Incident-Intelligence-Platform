package com.akiip.commons.redaction;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes personal data and secrets from text before it is chunked, embedded or sent to an LLM.
 *
 * <p><b>Detect</b> with regular expressions, then confirm with check digits where the format has them
 * (Luhn for cards, Verhoeff for Aadhaar), so order ids and timestamps are left alone.
 *
 * <p><b>Replace</b> with a typed placeholder:
 * <pre>
 *   rahul@okaxis          -> &lt;VPA:7f3a9c21&gt;
 *   +91 98765 43210       -> &lt;PHONE:0b8e44d2&gt;
 *   4111 1111 1111 1111   -> &lt;CARD:5d1e9a07:1111&gt;   (last 4 digits kept, as on receipts)
 *   eyJhbGciOi...         -> &lt;SECRET:JWT&gt;
 * </pre>
 * The 8 hex characters are an HMAC-SHA256 of the normalised value with a secret key: the same VPA
 * gets the same placeholder in every document (incidents can still be linked), but without the key
 * nobody can guess it back. (A plain SHA-256 of a 10-digit phone number can be brute-forced in seconds.)
 *
 * <p>Thread-safe; create once and share.
 */
public final class PiiRedactor {

    private record Detector(PiiType type, Pattern pattern, int valueGroup) {
    }

    private record Finding(int start, int end, PiiType type, String replacement) {
    }

    private static final List<Detector> DETECTORS = List.of(
            new Detector(PiiType.PRIVATE_KEY, Pattern.compile(
                    "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----"), 0),
            new Detector(PiiType.JWT, Pattern.compile(
                    "\\beyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}"), 0),
            new Detector(PiiType.AWS_ACCESS_KEY, Pattern.compile("\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b"), 0),
            new Detector(PiiType.GITHUB_TOKEN, Pattern.compile("\\bgh[pousr]_[A-Za-z0-9]{36,}\\b"), 0),
            new Detector(PiiType.BEARER_TOKEN, Pattern.compile(
                    "\\b(?i:bearer)\\s+([A-Za-z0-9\\-._~+/]{20,}=*)"), 1),
            // "api_key = abc...", "password: hunter2hunter2", "client-secret=..." -> only the value is replaced
            new Detector(PiiType.API_KEY, Pattern.compile(
                    "\\b(?i:api[_-]?key|apikey|secret[_-]?key|client[_-]?secret|secret|access[_-]?token|auth[_-]?token"
                            + "|password|passwd|pwd)\\b[\"']?\\s*[:=]\\s*[\"']?([^\\s\"',;<>]{8,})"), 1),
            // 13-19 digits, optionally grouped by spaces or dashes; validated with Luhn + issuer prefix below
            new Detector(PiiType.CARD, Pattern.compile("(?<!\\d)\\d(?:[ -]?\\d){12,18}(?!\\d)"), 0),
            // 12 digits, first digit 2-9, optionally "1234 5678 9012"; validated with Verhoeff below
            new Detector(PiiType.AADHAAR, Pattern.compile("(?<!\\d)[2-9]\\d{3}([ -]?)\\d{4}\\1\\d{4}(?!\\d)"), 0),
            // ABCPE1234F: the 4th letter says who holds it (P person, C company, F firm, ...)
            new Detector(PiiType.PAN, Pattern.compile("\\b[A-Z]{3}[ABCFGHJLPT][A-Z]\\d{4}[A-Z]\\b"), 0),
            new Detector(PiiType.EMAIL, Pattern.compile(
                    "\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}\\b"), 0),
            // UPI id: name@handle where the handle has no dot (that would be an e-mail address)
            new Detector(PiiType.VPA, Pattern.compile(
                    "\\b[A-Za-z0-9][A-Za-z0-9._-]{1,255}@[A-Za-z][A-Za-z0-9]{1,63}\\b(?!\\.[A-Za-z0-9])"), 0),
            // Indian mobile: optional +91 / 91 / 0, then 10 digits starting 6-9, optionally "98765 43210"
            new Detector(PiiType.PHONE, Pattern.compile(
                    "(?<![\\d+])(?:\\+91[\\s-]?|91[\\s-]|0)?[6-9]\\d{4}[\\s-]?\\d{5}(?!\\d)"), 0));

    private final byte[] hmacKey;

    /** @param hmacKey secret used for the placeholder hashes; at least 16 bytes. Keep it out of source control in production. */
    public PiiRedactor(String hmacKey) {
        if (hmacKey == null || hmacKey.length() < 16) {
            throw new IllegalArgumentException("The redaction HMAC key must be at least 16 characters long");
        }
        this.hmacKey = hmacKey.getBytes(StandardCharsets.UTF_8);
    }

    public RedactionResult redact(String text) {
        if (text == null || text.isEmpty()) {
            return new RedactionResult(text, Map.of());
        }

        // 1. find every candidate with every detector
        List<Finding> candidates = new ArrayList<>();
        for (Detector detector : DETECTORS) {
            Matcher matcher = detector.pattern().matcher(text);
            while (matcher.find()) {
                int start = matcher.start(detector.valueGroup());
                int end = matcher.end(detector.valueGroup());
                String value = text.substring(start, end);
                String replacement = replacementFor(detector.type(), value);
                if (replacement != null) {
                    candidates.add(new Finding(start, end, detector.type(), replacement));
                }
            }
        }

        // 2. overlaps: higher-priority type wins, then the longer match
        candidates.sort(Comparator.comparingInt((Finding f) -> f.type().ordinal())
                .thenComparing(f -> -(f.end() - f.start())));
        List<Finding> accepted = new ArrayList<>();
        for (Finding candidate : candidates) {
            boolean overlaps = accepted.stream()
                    .anyMatch(kept -> candidate.start() < kept.end() && kept.start() < candidate.end());
            if (!overlaps) {
                accepted.add(candidate);
            }
        }

        // 3. rebuild the text left to right
        accepted.sort(Comparator.comparingInt(Finding::start));
        StringBuilder out = new StringBuilder(text.length());
        Map<PiiType, Integer> counts = new EnumMap<>(PiiType.class);
        int position = 0;
        for (Finding finding : accepted) {
            out.append(text, position, finding.start()).append(finding.replacement());
            position = finding.end();
            counts.merge(finding.type(), 1, Integer::sum);
        }
        out.append(text, position, text.length());
        return new RedactionResult(out.toString(), counts);
    }

    /** The placeholder, or null when the candidate turns out not to be PII (failed check digit...). */
    private String replacementFor(PiiType type, String value) {
        if (type.isSecret()) {
            return "<SECRET:" + type.name() + ">";
        }
        return switch (type) {
            case CARD -> {
                String digits = digitsOnly(value);
                // issuer prefixes: 2 and 5 Mastercard, 3 Amex/Diners, 4 Visa, 6 RuPay/Discover/Maestro, 8 RuPay
                boolean knownIssuer = "234568".indexOf(digits.charAt(0)) >= 0;
                yield knownIssuer && Checksums.luhn(digits)
                        ? "<CARD:" + token(type, digits) + ":" + digits.substring(digits.length() - 4) + ">"
                        : null;
            }
            case AADHAAR -> {
                String digits = digitsOnly(value);
                yield Checksums.verhoeff(digits) ? "<AADHAAR:" + token(type, digits) + ">" : null;
            }
            case PHONE -> {
                String digits = digitsOnly(value);
                yield "<PHONE:" + token(type, digits.substring(digits.length() - 10)) + ">";
            }
            case PAN -> "<PAN:" + token(type, value.toUpperCase(Locale.ROOT)) + ">";
            case EMAIL -> "<EMAIL:" + token(type, value.toLowerCase(Locale.ROOT)) + ">";
            case VPA -> "<VPA:" + token(type, value.toLowerCase(Locale.ROOT)) + ">";
            default -> null;
        };
    }

    /** First 8 hex characters of HMAC-SHA256(type + ":" + normalised value). */
    private String token(PiiType type, String normalisedValue) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));
            byte[] hash = mac.doFinal((type.name() + ":" + normalisedValue).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 4);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Every Java runtime ships HmacSHA256", e);
        }
    }

    private static String digitsOnly(String value) {
        return value.replaceAll("\\D", "");
    }
}
