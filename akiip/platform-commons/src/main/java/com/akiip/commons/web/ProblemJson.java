package com.akiip.commons.web;

import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.Instant;

/**
 * Writes an RFC 9457 problem document directly to the servlet response.
 * Used by the security filters (401/403), which run before Spring MVC,
 * so they cannot rely on {@code @RestControllerAdvice}.
 */
public final class ProblemJson {

    /** Base URI for our problem types, e.g. https://akiip.dev/problems/unauthorized. */
    public static final String TYPE_BASE = "https://akiip.dev/problems/";
    public static final String MEDIA_TYPE = "application/problem+json";

    private ProblemJson() {
    }

    public static void write(HttpServletResponse response, int status, String typeSlug, String title,
                             String detail, String instance) throws IOException {
        response.setStatus(status);
        response.setContentType(MEDIA_TYPE);
        response.setCharacterEncoding("UTF-8");
        String json = "{"
                + "\"type\":\"" + escape(TYPE_BASE + typeSlug) + "\","
                + "\"title\":\"" + escape(title) + "\","
                + "\"status\":" + status + ","
                + "\"detail\":\"" + escape(detail) + "\","
                + "\"instance\":\"" + escape(instance) + "\","
                + "\"timestamp\":\"" + Instant.now() + "\""
                + "}";
        response.getWriter().write(json);
    }

    static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
