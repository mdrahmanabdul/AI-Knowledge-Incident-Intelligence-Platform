package com.akiip.query.application.answer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks, after generation, that the answer says what its cited sources say (Day 14).
 *
 * <p>An LLM can cite [2] for a sentence that source 2 does not support. Asking a second LLM to judge every
 * sentence is accurate but slow; this verifier is a fast lexical check that catches the common failures:
 * <ol>
 *   <li>The answer is split into sentences (list items count as sentences).</li>
 *   <li>Each sentence's content words (3+ letters, no stop words, light stemming) are looked up in the text of
 *       the sources it cites. support = share of words found.</li>
 *   <li>Identifiers (ERR-1042, U30, 504, upi-switch-adapter) must appear in a cited source <i>exactly</i>; a
 *       missing one halves the support. Wrong error codes are the most harmful hallucination in this domain.</li>
 *   <li>A sentence is supported if support &gt;= minSupport. Short connecting sentences ("Do the following:")
 *       are not claims and are ignored.</li>
 * </ol>
 * groundedness = supported claims / claims. A citation is verified if at least one sentence citing it is supported.
 */
public final class CitationVerifier {

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+(?=[A-Z0-9\\[(\"'`*-])|\\n+");
    private static final Pattern TRAILING_MARKERS = Pattern.compile(
            "([.!?])\\s*((?:\\[\\d{1,2}(?:\\s*,\\s*\\d{1,2})*]\\s*)+)(?=\\s|$)");
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_\\-./]*");
    private static final Pattern IDENTIFIER = Pattern.compile(
            "\\b(?:[A-Z]{2,}[-_]?\\d+[A-Z0-9]*|[A-Z]\\d{2,}|\\d{3,}|[a-z]+(?:-[a-z0-9]+){2,})\\b");
    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "are", "was", "were", "with", "that", "this", "these", "those", "from", "into",
            "onto", "then", "than", "when", "what", "which", "who", "whom", "will", "would", "should", "could",
            "can", "may", "might", "must", "has", "have", "had", "not", "but", "you", "your", "its", "their",
            "there", "here", "also", "only", "very", "more", "most", "such", "each", "any", "all", "some", "out",
            "use", "used", "using", "does", "did", "done", "been", "being", "after", "before", "about", "over",
            "under", "per", "via", "how", "why", "where", "while", "until", "because", "they", "them", "first",
            "next", "finally", "step", "steps", "source", "sources", "according");
    private static final int MIN_CLAIM_WORDS = 4;

    private CitationVerifier() {
    }

    /**
     * @param claims               sentences that state something (connectors excluded)
     * @param bestSupport          per cited source number: the best support of a sentence citing it
     * @param verified             source numbers cited by at least one supported sentence
     * @param unsupportedSentences claims without a citation, or not supported by what they cite
     */
    public record Result(double groundedness, int claims, int supportedClaims, Map<Integer, Double> bestSupport,
                         Set<Integer> verified, List<String> unsupportedSentences) {
    }

    public static Result verify(String answer, List<NumberedSource> sources, double minSupport) {
        Map<Integer, Set<String>> sourceWords = new HashMap<>();
        Map<Integer, String> sourceText = new HashMap<>();
        for (NumberedSource source : sources) {
            String text = (source.title() == null ? "" : source.title()) + "\n" + source.text();
            sourceWords.put(source.n(), stems(text));
            sourceText.put(source.n(), text.toLowerCase(Locale.ROOT));
        }

        int claims = 0;
        int supportedClaims = 0;
        Map<Integer, Double> bestSupport = new LinkedHashMap<>();
        Set<Integer> verified = new HashSet<>();
        List<String> unsupported = new ArrayList<>();
        for (String sentence : sentences(answer)) {
            Set<Integer> cited = CitationParser.cited(sentence);
            String withoutMarkers = CitationParser.MARKER.matcher(sentence).replaceAll(" ");
            Set<String> words = stems(withoutMarkers);
            List<String> identifiers = identifiers(withoutMarkers);
            if (words.size() < MIN_CLAIM_WORDS && identifiers.isEmpty() && cited.isEmpty()) {
                continue;   // a connector like "Do the following:" or "In short:" is not a claim
            }
            claims++;
            cited.retainAll(sourceWords.keySet());
            if (cited.isEmpty()) {
                unsupported.add(sentence.strip());
                continue;
            }
            Set<String> available = new HashSet<>();
            StringBuilder availableText = new StringBuilder();
            for (int n : cited) {
                available.addAll(sourceWords.get(n));
                availableText.append(sourceText.get(n)).append('\n');
            }
            double support = words.isEmpty() ? 1.0
                    : words.stream().filter(available::contains).count() / (double) words.size();
            for (String identifier : identifiers) {
                if (!availableText.toString().contains(identifier.toLowerCase(Locale.ROOT))) {
                    support /= 2;   // an error code / number / name the cited sources do not contain
                }
            }
            for (int n : cited) {
                bestSupport.merge(n, support, Math::max);
            }
            if (support >= minSupport) {
                supportedClaims++;
                verified.addAll(cited);
            } else {
                unsupported.add(sentence.strip());
            }
        }
        double groundedness = claims == 0 ? 0.0 : supportedClaims / (double) claims;
        return new Result(Math.round(groundedness * 100) / 100.0, claims, supportedClaims, bestSupport,
                verified, List.copyOf(unsupported));
    }

    static List<String> sentences(String text) {
        List<String> sentences = new ArrayList<>();
        if (text == null) {
            return sentences;
        }
        // a citation written after the full stop ("... restart the pods. [2] Then ...") belongs to that sentence:
        // move it in front of the full stop before splitting
        text = TRAILING_MARKERS.matcher(text).replaceAll(" $2$1");
        for (String part : SENTENCE_END.split(text)) {
            String stripped = part.strip();
            if (!stripped.isEmpty()) {
                sentences.add(stripped);
            }
        }
        // a line holding only citations belongs to the sentence before
        for (int i = sentences.size() - 1; i > 0; i--) {
            String s = sentences.get(i);
            if (CitationParser.MARKER.matcher(s).replaceAll("").isBlank()) {
                sentences.set(i - 1, sentences.get(i - 1) + " " + s);
                sentences.remove(i);
            }
        }
        return sentences;
    }

    static Set<String> stems(String text) {
        Set<String> stems = new HashSet<>();
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) {
            String word = matcher.group().toLowerCase(Locale.ROOT).replaceAll("[.\\-/]+$", "");
            if (word.length() < 3 || STOP_WORDS.contains(word)) {
                continue;
            }
            stems.add(stem(word));
        }
        return stems;
    }

    /** Very light stemming: "restarts", "restarted", "restarting" -> "restart". */
    static String stem(String word) {
        if (word.chars().anyMatch(Character::isDigit) || word.contains("-")) {
            return word;
        }
        for (String suffix : new String[]{"ing", "ies", "ed", "es", "s"}) {
            if (word.length() > suffix.length() + 3 && word.endsWith(suffix)) {
                String base = word.substring(0, word.length() - suffix.length());
                return suffix.equals("ies") ? base + "y" : base;
            }
        }
        return word;
    }

    static List<String> identifiers(String text) {
        List<String> identifiers = new ArrayList<>();
        Matcher matcher = IDENTIFIER.matcher(text);
        while (matcher.find()) {
            identifiers.add(matcher.group());
        }
        return identifiers;
    }
}
