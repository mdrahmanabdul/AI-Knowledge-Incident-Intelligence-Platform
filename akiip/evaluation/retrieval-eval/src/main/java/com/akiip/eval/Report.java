package com.akiip.eval;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** Collects per-question results and renders the Markdown / JSON report (Day 18). */
final class Report {

    final String goldenSet;
    final LocalDateTime startedAt;
    final List<RetrievalRow> retrieval = new ArrayList<>();
    final List<AnswerRow> answers = new ArrayList<>();

    Report(String goldenSet, LocalDateTime startedAt) {
        this.goldenSet = goldenSet;
        this.startedAt = startedAt;
    }

    record PerQuestion(String id, double hit1, double hitK, double recall5, double recallK, double rr, double ndcg,
                       long millis, String top) {
    }

    static final class RetrievalRow {
        final String config;
        final List<PerQuestion> questions = new ArrayList<>();

        RetrievalRow(String config) {
            this.config = config;
        }

        void add(String id, double hit1, double hitK, double recall5, double recallK, double rr, double ndcg,
                 long millis, String top) {
            questions.add(new PerQuestion(id, hit1, hitK, recall5, recallK, rr, ndcg, millis, top));
        }

        double mean(Function<PerQuestion, Double> metric) {
            return Metrics.mean(questions.stream().map(metric).toList());
        }

        static double recallAtK(PerQuestion q) {
            return q.recallK();
        }

        long p95() {
            return Metrics.percentile(questions.stream().map(PerQuestion::millis).toList(), 95);
        }
    }

    record AnswerRow(String id, boolean answerable, boolean abstained, Double factRecall, Double citationPrecision,
                     int citations, int verifiedCitations, double groundedness, String confidence, long millis) {

        boolean correctDecision() {
            return answerable != abstained;
        }
    }

    String markdown(int k) {
        StringBuilder md = new StringBuilder();
        md.append("# Evaluation: ").append(goldenSet).append(" (").append(startedAt.withNano(0)).append(")\n\n");
        md.append("## Retrieval (").append(retrieval.isEmpty() ? 0 : retrieval.getFirst().questions.size())
                .append(" answerable questions)\n\n");
        md.append("| Configuration | hit@1 | hit@").append(k).append(" | recall@5 | recall@").append(k)
                .append(" | MRR@").append(k).append(" | nDCG@").append(k).append(" | p95 ms |\n");
        md.append("|---|---|---|---|---|---|---|---|\n");
        for (RetrievalRow row : retrieval) {
            md.append(String.format("| %s | %.2f | %.2f | %.2f | %.2f | %.3f | %.3f | %d |%n", row.config,
                    row.mean(PerQuestion::hit1), row.mean(PerQuestion::hitK), row.mean(PerQuestion::recall5),
                    row.mean(PerQuestion::recallK), row.mean(PerQuestion::rr), row.mean(PerQuestion::ndcg), row.p95()));
        }
        if (!retrieval.isEmpty()) {
            RetrievalRow best = retrieval.getLast();
            List<String> misses = best.questions.stream().filter(q -> q.hitK() == 0).map(PerQuestion::id).toList();
            md.append("\nMissed by ").append(best.config).append(" (no expected document in the top ").append(k)
                    .append("): ").append(misses.isEmpty() ? "none" : String.join(", ", misses)).append('\n');
        }
        if (!answers.isEmpty()) {
            long answerable = answers.stream().filter(AnswerRow::answerable).count();
            long negatives = answers.size() - answerable;
            md.append("\n## Answers\n\n| Metric | Value |\n|---|---|\n");
            md.append(String.format("| Answered when it should (of %d answerable) | %.2f |%n", answerable,
                    rate(answers.stream().filter(AnswerRow::answerable).map(a -> !a.abstained()).toList())));
            md.append(String.format("| Abstained when it should (of %d unanswerable) | %.2f |%n", negatives,
                    rate(answers.stream().filter(a -> !a.answerable()).map(AnswerRow::abstained).toList())));
            md.append(String.format("| Fact recall (expected facts in the answer) | %.2f |%n",
                    Metrics.mean(answers.stream().map(AnswerRow::factRecall).filter(Objects::nonNull).toList())));
            md.append(String.format("| Citation precision (cited documents that are expected) | %.2f |%n",
                    Metrics.mean(answers.stream().filter(AnswerRow::answerable).map(AnswerRow::citationPrecision)
                            .filter(Objects::nonNull).toList())));
            int cited = answers.stream().mapToInt(AnswerRow::citations).sum();
            int verified = answers.stream().mapToInt(AnswerRow::verifiedCitations).sum();
            md.append(String.format("| Verified citations | %d of %d |%n", verified, cited));
            md.append(String.format("| Mean groundedness (answered) | %.2f |%n",
                    Metrics.mean(answers.stream().filter(a -> !a.abstained()).map(AnswerRow::groundedness).toList())));
            md.append(String.format("| Latency p50 / p95 ms | %d / %d |%n",
                    Metrics.percentile(answers.stream().map(AnswerRow::millis).toList(), 50),
                    Metrics.percentile(answers.stream().map(AnswerRow::millis).toList(), 95)));
            md.append("\n| Question | Should answer | Abstained | Fact recall | Citation precision | Confidence |\n|---|---|---|---|---|---|\n");
            for (AnswerRow a : answers) {
                md.append(String.format("| %s | %s | %s | %s | %s | %s |%n", a.id(), a.answerable(), a.abstained(),
                        a.factRecall() == null ? "-" : String.format("%.2f", a.factRecall()),
                        a.citationPrecision() == null ? "-" : String.format("%.2f", a.citationPrecision()), a.confidence()));
            }
        }
        return md.toString();
    }

    Map<String, Object> summary(int k) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("goldenSet", goldenSet);
        summary.put("startedAt", startedAt.toString());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (RetrievalRow row : retrieval) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("configuration", row.config);
            r.put("hitAt1", row.mean(PerQuestion::hit1));
            r.put("hitAt" + k, row.mean(PerQuestion::hitK));
            r.put("recallAt" + k, row.mean(PerQuestion::recallK));
            r.put("mrr", row.mean(PerQuestion::rr));
            r.put("ndcg", row.mean(PerQuestion::ndcg));
            r.put("perQuestion", row.questions);
            rows.add(r);
        }
        summary.put("retrieval", rows);
        summary.put("answers", answers);
        return summary;
    }

    private static double rate(List<Boolean> values) {
        return values.isEmpty() ? 0 : values.stream().filter(b -> b).count() / (double) values.size();
    }
}
