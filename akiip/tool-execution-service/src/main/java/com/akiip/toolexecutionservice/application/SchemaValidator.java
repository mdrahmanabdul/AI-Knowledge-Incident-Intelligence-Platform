package com.akiip.toolexecutionservice.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Validates tool arguments against the tool's JSON Schema before anything is called (Day 25). Covers what MCP tool
 * schemas use: object with properties, required, additionalProperties=false, and per property type, enum,
 * minimum/maximum, maxLength, minLength. A model or a user cannot smuggle unexpected fields into a tool call.
 */
public final class SchemaValidator {

    private SchemaValidator() {
    }

    /** @return the problems, empty if the arguments are valid */
    @SuppressWarnings("unchecked")
    public static List<String> validate(Map<String, Object> schema, Map<String, Object> arguments) {
        List<String> errors = new ArrayList<>();
        Map<String, Object> properties = schema.get("properties") instanceof Map<?, ?> p ? (Map<String, Object>) p : Map.of();
        if (schema.get("required") instanceof Collection<?> required) {
            for (Object name : required) {
                if (!arguments.containsKey(String.valueOf(name)) || arguments.get(String.valueOf(name)) == null) {
                    errors.add("'" + name + "' is required");
                }
            }
        }
        boolean closed = Boolean.FALSE.equals(schema.get("additionalProperties"));
        for (Map.Entry<String, Object> argument : arguments.entrySet()) {
            Object rule = properties.get(argument.getKey());
            if (rule == null) {
                if (closed) {
                    errors.add("'" + argument.getKey() + "' is not a parameter of this tool");
                }
                continue;
            }
            check(argument.getKey(), argument.getValue(), (Map<String, Object>) rule, errors);
        }
        return errors;
    }

    private static void check(String name, Object value, Map<String, Object> rule, List<String> errors) {
        if (value == null) {
            return;
        }
        String type = String.valueOf(rule.getOrDefault("type", "any"));
        boolean typeOk = switch (type) {
            case "string" -> value instanceof String;
            case "integer" -> value instanceof Integer || value instanceof Long
                    || value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue());
            case "number" -> value instanceof Number;
            case "boolean" -> value instanceof Boolean;
            case "array" -> value instanceof Collection<?>;
            case "object" -> value instanceof Map<?, ?>;
            default -> true;
        };
        if (!typeOk) {
            errors.add("'" + name + "' must be of type " + type);
            return;
        }
        if (rule.get("enum") instanceof Collection<?> allowed && !allowed.contains(value)) {
            errors.add("'" + name + "' must be one of " + allowed);
        }
        if (value instanceof Number n) {
            if (rule.get("minimum") instanceof Number min && n.doubleValue() < min.doubleValue()) {
                errors.add("'" + name + "' must be at least " + min);
            }
            if (rule.get("maximum") instanceof Number max && n.doubleValue() > max.doubleValue()) {
                errors.add("'" + name + "' must be at most " + max);
            }
        }
        if (value instanceof String s) {
            if (rule.get("maxLength") instanceof Number max && s.length() > max.intValue()) {
                errors.add("'" + name + "' is longer than " + max + " characters");
            }
            if (rule.get("minLength") instanceof Number min && s.length() < min.intValue()) {
                errors.add("'" + name + "' is shorter than " + min + " characters");
            }
        }
    }
}
