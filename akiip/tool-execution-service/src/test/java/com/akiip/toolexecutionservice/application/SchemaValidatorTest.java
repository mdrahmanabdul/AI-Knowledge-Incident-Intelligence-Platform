package com.akiip.toolexecutionservice.application;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SchemaValidatorTest {

    private final Map<String, Object> schema = Map.of("type", "object", "additionalProperties", false,
            "required", List.of("service"),
            "properties", Map.of(
                    "service", Map.of("type", "string", "maxLength", 20),
                    "hours", Map.of("type", "integer", "minimum", 1, "maximum", 168),
                    "mode", Map.of("type", "string", "enum", List.of("fast", "safe"))));

    @Test
    void validArguments() {
        assertThat(SchemaValidator.validate(schema, Map.of("service", "upi", "hours", 6, "mode", "safe"))).isEmpty();
        assertThat(SchemaValidator.validate(schema, Map.of("service", "upi", "hours", 6.0))).isEmpty();
    }

    @Test
    void everyProblemIsReported() {
        assertThat(SchemaValidator.validate(schema, Map.of("hours", 500, "mode", "yolo", "extra", true)))
                .containsExactlyInAnyOrder("'service' is required", "'hours' must be at most 168",
                        "'mode' must be one of [fast, safe]", "'extra' is not a parameter of this tool");
        assertThat(SchemaValidator.validate(schema, Map.of("service", 42))).containsExactly("'service' must be of type string");
        assertThat(SchemaValidator.validate(schema, Map.of("service", "x".repeat(21))))
                .containsExactly("'service' is longer than 20 characters");
    }
}
