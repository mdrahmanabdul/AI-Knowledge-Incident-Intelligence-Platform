package com.akiip.eval;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Retrieval and answer metrics (Day 18). Pure functions, unit-tested.
 *
 * <ul>
 *   <li><b>hit@k</b>: 1 if any expected document is in the top k, else 0.</li>
 *   <li><b>recall@k</b>: share of the expected documents found in the top k.</li>
 *   <li><b>MRR</b>: 1 / rank of the first expected document (0 if none in the list). Rewards putting it first.</li>
 *   <li><b>nDCG@k</b>: like recall, but a hit at rank 1 counts more than at rank 9 (log2 discount), normalised by the
 *       best possible order.</li>
 * </ul>
 * Rankings are lists of document titles; several chunks of one document count once, at the best rank.
 */
public final class Metrics {

    private Metrics() {
    }

    /** Document titles in rank order, each document once. */
    public static List<String> distinctDocuments(List<String> chunkTitles) {
        return List.copyOf(new LinkedHashSet<>(chunkTitles));
    }

    public static double hitAt(List<String> ranking, Collection<String> expected, int k) {
        return ranking.stream().limit(k).anyMatch(expected::contains) ? 1.0 : 0.0;
    }

    public static double recallAt(List<String> ranking, Collection<String> expected, int k) {
        if (expected.isEmpty()) {
            return 0.0;
        }
        return ranking.stream().limit(k).filter(expected::contains).distinct().count() / (double) Set.copyOf(expected).size();
    }

    public static double reciprocalRank(List<String> ranking, Collection<String> expected) {
        for (int i = 0; i < ranking.size(); i++) {
            if (expected.contains(ranking.get(i))) {
                return 1.0 / (i + 1);
            }
        }
        return 0.0;
    }

    public static double ndcgAt(List<String> ranking, Collection<String> expected, int k) {
        double dcg = 0;
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < Math.min(k, ranking.size()); i++) {
            if (expected.contains(ranking.get(i)) && seen.add(ranking.get(i))) {
                dcg += 1 / log2(i + 2);
            }
        }
        double ideal = 0;
        for (int i = 0; i < Math.min(k, Set.copyOf(expected).size()); i++) {
            ideal += 1 / log2(i + 2);
        }
        return ideal == 0 ? 0 : dcg / ideal;
    }

    /** Share of the expected facts that appear in the answer (case-insensitive). 1 if none are expected. */
    public static double factRecall(String answer, Collection<String> facts) {
        if (facts.isEmpty()) {
            return 1.0;
        }
        String text = answer == null ? "" : answer.toLowerCase(Locale.ROOT);
        return facts.stream().filter(f -> text.contains(f.toLowerCase(Locale.ROOT))).count() / (double) facts.size();
    }

    /** Share of cited documents that are among the expected ones. Null if nothing was cited. */
    public static Double citationPrecision(List<String> citedTitles, Collection<String> expected) {
        if (citedTitles.isEmpty()) {
            return null;
        }
        return citedTitles.stream().filter(expected::contains).count() / (double) citedTitles.size();
    }

    public static double mean(Collection<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
    }

    /** Nearest-rank percentile (p in 0..100) of the values. */
    public static long percentile(Collection<Long> values, int p) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Long::compare);
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, rank - 1)));
    }

    private static double log2(double x) {
        return Math.log(x) / Math.log(2);
    }
}
