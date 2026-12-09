package com.akiip.query.application.answer;

import java.util.UUID;

/** The built-in system prompt, used when no tenant-specific prompt is active (or the table cannot be read). */
public class DefaultSystemPromptProvider implements SystemPromptProvider {

    @Override
    public String systemPrompt(UUID tenantId) {
        return PromptBuilder.DEFAULT_SYSTEM_PROMPT;
    }
}
