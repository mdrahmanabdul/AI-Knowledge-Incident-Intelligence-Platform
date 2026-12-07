package com.akiip.ingestion.application.events;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads event messages as plain JSON maps. Reading fields by name (instead of mapping the whole
 * message onto a class) means producers can add new fields without breaking older consumers.
 */
public final class EventPayloads {

    private EventPayloads() {
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> read(JsonMapper json, String payload) {
        try {
            Object value = json.readValue(payload, Map.class);
            if (value == null) {
                throw new MalformedEventException("Message is empty", null);
            }
            return (Map<String, Object>) value;
        } catch (JacksonException e) {
            throw new MalformedEventException("Message is not valid JSON", e);
        }
    }

    public static UUID uuid(Map<String, Object> json, String field) {
        try {
            return UUID.fromString(text(json, field));
        } catch (IllegalArgumentException e) {
            throw new MalformedEventException("Field '" + field + "' is not a UUID", e);
        }
    }

    /** A JSON array of strings ([] when the field is missing). */
    public static List<String> strings(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> items)) {
            throw new MalformedEventException("Field '" + field + "' is not a list", null);
        }
        List<String> result = new ArrayList<>();
        for (Object item : items) {
            result.add(String.valueOf(item));
        }
        return result;
    }

    public static String text(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            throw new MalformedEventException("Field '" + field + "' is missing", null);
        }
        return value.toString();
    }
}
