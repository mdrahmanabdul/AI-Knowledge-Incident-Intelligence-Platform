package com.akiip.query.application.port.out;

import java.util.Objects;

/** One turn of a conversation sent to the LLM. */
public record LlmMessage(Role role, String content) {

    public enum Role { USER, ASSISTANT }

    public LlmMessage {
        Objects.requireNonNull(role, "role");
        content = content == null ? "" : content;
    }

    public static LlmMessage user(String content) {
        return new LlmMessage(Role.USER, content);
    }

    public static LlmMessage assistant(String content) {
        return new LlmMessage(Role.ASSISTANT, content);
    }
}
