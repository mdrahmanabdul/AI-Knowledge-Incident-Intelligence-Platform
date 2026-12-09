package com.akiip.eval;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Day 18: runs a golden set against a running AKIIP stack and writes a report.
 * <pre>
 * java -jar evaluation/retrieval-eval/target/retrieval-eval-0.1.0-SNAPSHOT.jar [options]
 *   --golden   evaluation/golden-sets/golden-v1.json
 *   --api      http://localhost:8081            (query-service)
 *   --keycloak http://localhost:8180
 *   --user alice --password alice
 *   --answers                                   also evaluate POST /api/v1/query (needs Ollama; slow on CPU)
 *   --min-recall 0.8                            exit code 1 if HYBRID+rerank recall@10 is lower (CI gate)
 *   --out      evaluation/reports
 * </pre>
 * Retrieval is measured for four configurations, so the value of each stage is visible:
 * KEYWORD, VECTOR, HYBRID (fusion only) and HYBRID + rerank.
 */
public final class EvaluationRunner {

    static final int K = 10;

    record Config(String name, String mode, boolean rerank) {
    }

    static final List<Config> CONFIGS = List.of(
            new Config("KEYWORD", "KEYWORD", false),
            new Config("VECTOR", "VECTOR", false),
            new Config("HYBRID (RRF)", "HYBRID", false),
            new Config("HYBRID + rerank", "HYBRID", true));

    public static void main(String[] args) throws Exception {
        Map<String, String> options = options(args);
        JsonMapper json = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(SerializationFeature.INDENT_OUTPUT)
                .build();
        GoldenSet golden = json.readValue(Path.of(options.getOrDefault("golden", "evaluation/golden-sets/golden-v1.json")).toFile(),
                GoldenSet.class);
        AkiipClient client = new AkiipClient(json, options.getOrDefault("api", "http://localhost:8081"),
                options.getOrDefault("keycloak", "http://localhost:8180"),
                options.getOrDefault("user", "alice"), options.getOrDefault("password", "alice"));
        double minRecall = Double.parseDouble(options.getOrDefault("min-recall", "0.8"));

        Report report = new Report(golden.name(), LocalDateTime.now());
        List<GoldenSet.Question> answerable = golden.questions().stream().filter(GoldenSet.Question::isAnswerable).toList();

        for (Config config : CONFIGS) {
            System.out.printf("Retrieval: %s ...%n", config.name());
            Report.RetrievalRow row = new Report.RetrievalRow(config.name());
            for (GoldenSet.Question q : answerable) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("query", q.question());
                body.put("mode", config.mode());
                body.put("rerank", config.rerank());
                body.put("limit", config.rerank() ? K : 50);
                AkiipClient.Timed result = client.post("/api/v1/search", body, Duration.ofSeconds(60));
                List<String> titles = new ArrayList<>();
                for (JsonNode r : result.body().get("results")) {
                    titles.add(r.get("title").asString());
                }
                List<String> ranking = Metrics.distinctDocuments(titles);
                row.add(q.id(), Metrics.hitAt(ranking, q.expectedDocuments(), 1),
                        Metrics.hitAt(ranking, q.expectedDocuments(), K),
                        Metrics.recallAt(ranking, q.expectedDocuments(), 5),
                        Metrics.recallAt(ranking, q.expectedDocuments(), K),
                        Metrics.reciprocalRank(ranking.subList(0, Math.min(K, ranking.size())), q.expectedDocuments()),
                        Metrics.ndcgAt(ranking, q.expectedDocuments(), K), result.millis(),
                        ranking.isEmpty() ? null : ranking.getFirst());
            }
            report.retrieval.add(row);
        }

        if (options.containsKey("answers")) {
            System.out.println("Answers: POST /api/v1/query for every question (this calls the LLM) ...");
            for (GoldenSet.Question q : golden.questions()) {
                AkiipClient.Timed result = client.post("/api/v1/query", Map.of("question", q.question()),
                        Duration.ofMinutes(3));
                JsonNode body = result.body();
                boolean abstained = body.get("abstained").asBoolean();
                List<String> cited = new ArrayList<>();
                int verified = 0;
                for (JsonNode c : body.get("citations")) {
                    cited.add(c.get("title").asString());
                    verified += c.get("verified").asBoolean() ? 1 : 0;
                }
                String answer = body.get("answer").asString();
                report.answers.add(new Report.AnswerRow(q.id(), q.isAnswerable(), abstained,
                        abstained ? null : Metrics.factRecall(answer, q.expectedFacts()),
                        Metrics.citationPrecision(cited, q.expectedDocuments()), cited.size(), verified,
                        body.get("groundedness").asDouble(), body.get("confidence").asString(), result.millis()));
                System.out.printf("  %s %s%n", q.id(), abstained ? "abstained" : "answered");
            }
        }

        Path out = Path.of(options.getOrDefault("out", "evaluation/reports"));
        Files.createDirectories(out);
        String stamp = report.startedAt.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path markdown = out.resolve(golden.name() + "-" + stamp + ".md");
        Files.writeString(markdown, report.markdown(K));
        Files.writeString(out.resolve(golden.name() + "-" + stamp + ".json"), json.writeValueAsString(report.summary(K)));
        System.out.println(report.markdown(K));
        System.out.println("Report written to " + markdown.toAbsolutePath());

        double recall = report.retrieval.getLast().mean(Report.RetrievalRow::recallAtK);
        if (recall < minRecall) {
            System.err.printf("FAILED: HYBRID + rerank recall@%d = %.3f is below the gate %.2f%n", K, recall, minRecall);
            System.exit(1);
        }
    }

    static Map<String, String> options(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) {
                throw new IllegalArgumentException("Unexpected argument " + args[i]);
            }
            String key = args[i].substring(2);
            boolean flag = i + 1 >= args.length || args[i + 1].startsWith("--");
            options.put(key, flag ? "true" : args[++i]);
        }
        return options;
    }
}
