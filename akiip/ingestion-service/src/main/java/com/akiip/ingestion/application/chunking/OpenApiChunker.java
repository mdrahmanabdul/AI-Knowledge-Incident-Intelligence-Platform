package com.akiip.ingestion.application.chunking;

import com.akiip.ingestion.domain.ChunkLevel;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;

/**
 * OpenAPI / Swagger specs: one chunk per operation (e.g. "POST /payments/{id}/refund") instead of
 * cutting the YAML every 400 tokens. Each operation chunk is self-contained: method, path, summary,
 * parameters, request body and responses, rendered as readable text. One SUMMARY chunk describes
 * the API and lists all operations ("which endpoints does the payments API have?").
 *
 * Not a spec (no "openapi"/"swagger" + "paths" at the top) -> {@link Optional#empty()}, and the
 * file is chunked like normal text.
 */
final class OpenApiChunker {

    private static final List<String> METHODS = List.of("get", "put", "post", "delete", "patch", "options", "head", "trace");

    private final JsonMapper json;

    OpenApiChunker(JsonMapper json) {
        this.json = json;
    }

    Optional<List<ChunkDraft>> tryChunk(String mimeType, String title, String text) {
        Map<String, Object> spec = load(mimeType, text);
        if (spec == null || !(spec.containsKey("openapi") || spec.containsKey("swagger"))
                || !(spec.get("paths") instanceof Map<?, ?> paths)) {
            return Optional.empty();
        }

        Map<String, Object> info = map(spec.get("info"));
        String apiTitle = text(info.get("title"), title);
        List<ChunkDraft> chunks = new ArrayList<>();
        StringJoiner operationList = new StringJoiner("\n");

        int ordinal = 0;
        for (Map.Entry<?, ?> pathEntry : paths.entrySet()) {
            String path = String.valueOf(pathEntry.getKey());
            Map<String, Object> pathItem = map(pathEntry.getValue());
            List<Object> pathParameters = list(pathItem.get("parameters"));
            for (Map.Entry<String, Object> item : pathItem.entrySet()) {   // keep the spec's own order
                String method = item.getKey().toLowerCase();
                if (!METHODS.contains(method) || !(item.getValue() instanceof Map<?, ?>)) {
                    continue;   // "parameters", "summary", "servers", "x-..." are not operations
                }
                Map<String, Object> operation = map(item.getValue());
                String content = renderOperation(apiTitle, method, path, operation, pathParameters);
                List<String> tags = strings(operation.get("tags"));

                Map<String, Object> metadata = new LinkedHashMap<>(ChunkMetadataExtractor.extract(content));
                metadata.put("httpMethod", method.toUpperCase());
                metadata.put("path", path);
                if (operation.get("operationId") != null) {
                    metadata.put("operationId", String.valueOf(operation.get("operationId")));
                }
                if (!tags.isEmpty()) {
                    metadata.put("tags", tags);
                }
                List<String> statuses = new ArrayList<>();
                map(operation.get("responses")).keySet().forEach(code -> statuses.add(String.valueOf(code)));
                if (!statuses.isEmpty()) {
                    metadata.put("httpStatuses", statuses);
                }

                List<String> headingPath = new ArrayList<>();
                headingPath.add(apiTitle);
                if (!tags.isEmpty()) {
                    headingPath.add(tags.getFirst());
                }
                headingPath.add(method.toUpperCase() + " " + path);
                chunks.add(new ChunkDraft(ChunkLevel.CHILD, ordinal++, null, headingPath, null,
                        content, TokenCounter.count(content), metadata));

                String summary = text(operation.get("summary"), "");
                operationList.add("- " + method.toUpperCase() + " " + path + (summary.isEmpty() ? "" : ": " + summary));
            }
        }
        if (chunks.isEmpty()) {
            return Optional.empty();
        }

        StringBuilder overview = new StringBuilder("API: ").append(apiTitle);
        String version = text(info.get("version"), "");
        if (!version.isEmpty()) {
            overview.append(" (version ").append(version).append(')');
        }
        String description = text(info.get("description"), "");
        if (!description.isEmpty()) {
            overview.append("\n\n").append(description.strip());
        }
        overview.append("\n\nOperations:\n").append(operationList);
        String overviewText = overview.toString();
        Map<String, Object> overviewMetadata = new LinkedHashMap<>();
        overviewMetadata.put("apiTitle", apiTitle);
        overviewMetadata.put("operationCount", chunks.size());
        chunks.addFirst(new ChunkDraft(ChunkLevel.SUMMARY, 0, null, List.of(apiTitle), null,
                overviewText, TokenCounter.count(overviewText), overviewMetadata));
        return Optional.of(chunks);
    }

    private Map<String, Object> load(String mimeType, String text) {
        try {
            Object parsed = "application/json".equals(mimeType)
                    ? json.readValue(text, Map.class)
                    : new Yaml(new SafeConstructor(new LoaderOptions())).load(text);   // safe: no custom Java types
            return parsed instanceof Map<?, ?> ? map(parsed) : null;
        } catch (RuntimeException notJsonOrYaml) {
            return null;
        }
    }

    private static String renderOperation(String apiTitle, String method, String path,
                                          Map<String, Object> operation, List<Object> pathParameters) {
        StringBuilder text = new StringBuilder();
        text.append(method.toUpperCase()).append(' ').append(path).append("  (").append(apiTitle).append(")\n");
        appendLine(text, "Operation", operation.get("operationId"));
        appendLine(text, "Tags", String.join(", ", strings(operation.get("tags"))));
        appendLine(text, "Summary", operation.get("summary"));
        appendLine(text, "Description", operation.get("description"));
        if (Boolean.TRUE.equals(operation.get("deprecated"))) {
            text.append("Deprecated: yes\n");
        }

        List<Object> parameters = new ArrayList<>(pathParameters);
        parameters.addAll(list(operation.get("parameters")));
        if (!parameters.isEmpty()) {
            text.append("Parameters:\n");
            for (Object parameter : parameters) {
                Map<String, Object> p = map(parameter);
                if (p.containsKey("$ref")) {
                    text.append("- ").append(refName(p.get("$ref"))).append('\n');
                    continue;
                }
                text.append("- ").append(text(p.get("name"), "?"))
                        .append(" (").append(text(p.get("in"), "?"))
                        .append(Boolean.TRUE.equals(p.get("required")) ? ", required" : "")
                        .append(schemaType(p.get("schema")).map(type -> ", " + type).orElse(""))
                        .append(')');
                String description = text(p.get("description"), "");
                text.append(description.isEmpty() ? "" : ": " + description.strip()).append('\n');
            }
        }

        Map<String, Object> requestBody = map(operation.get("requestBody"));
        if (!requestBody.isEmpty()) {
            text.append("Request body:");
            map(requestBody.get("content")).forEach((mediaType, body) -> {
                text.append(' ').append(mediaType);
                schemaType(map(body).get("schema")).ifPresent(type -> text.append(" -> ").append(type));
            });
            text.append('\n');
        }

        Map<String, Object> responses = map(operation.get("responses"));
        if (!responses.isEmpty()) {
            text.append("Responses:\n");
            responses.forEach((code, response) ->
                    text.append("- ").append(code).append(": ")
                            .append(text(map(response).get("description"), "")).append('\n'));
        }
        return text.toString().strip();
    }

    /** "$ref: #/components/schemas/Refund" -> "Refund"; inline object -> "object {amount, reason}". */
    private static Optional<String> schemaType(Object schemaValue) {
        Map<String, Object> schema = map(schemaValue);
        if (schema.isEmpty()) {
            return Optional.empty();
        }
        if (schema.containsKey("$ref")) {
            return Optional.of(refName(schema.get("$ref")));
        }
        String type = text(schema.get("type"), "object");
        if ("array".equals(type)) {
            return Optional.of("array of " + schemaType(schema.get("items")).orElse("items"));
        }
        Map<String, Object> properties = map(schema.get("properties"));
        if (!properties.isEmpty()) {
            return Optional.of(type + " {" + String.join(", ", properties.keySet()) + "}");
        }
        return Optional.of(type);
    }

    private static String refName(Object ref) {
        String value = String.valueOf(ref);
        return value.substring(value.lastIndexOf('/') + 1);
    }

    private static void appendLine(StringBuilder text, String label, Object value) {
        String clean = text(value, "");
        if (!clean.isEmpty()) {
            text.append(label).append(": ").append(clean.strip()).append('\n');
        }
    }

    /** YAML keys can be numbers (response code 200), so every key is turned into a String. */
    private static Map<String, Object> map(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> source) {
            source.forEach((key, item) -> result.put(String.valueOf(key), item));
        }
        return result;
    }

    private static List<Object> list(Object value) {
        return value instanceof List<?> source ? new ArrayList<>(source) : new ArrayList<>();
    }

    private static List<String> strings(Object value) {
        List<String> result = new ArrayList<>();
        for (Object item : list(value)) {
            result.add(String.valueOf(item));
        }
        return result;
    }

    private static String text(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }
}
