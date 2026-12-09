package com.akiip.query.application.answer;

import java.util.UUID;

/**
 * Where the system prompt of grounded answers comes from. The default returns {@link PromptBuilder#DEFAULT_SYSTEM_PROMPT};
 * Day 26 adds an implementation that reads the tenant's active prompt from the prompt_template table
 * (managed in admin-service), falling back to the default.
 */
public interface SystemPromptProvider {

    String systemPrompt(UUID tenantId);
}
