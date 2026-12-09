package com.akiip.ingestion.adapter.out.llm;

import com.akiip.commons.llm.ThinkFilter;
import com.akiip.ingestion.application.port.out.ContextGeneratorPort;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * {@link ContextGeneratorPort} with Spring AI and local Ollama (Day 27). Like embeddings, this is system work done
 * by the ingestion pipeline (no user is waiting and there is no user token), so it calls Ollama directly instead of
 * llm-gateway-service. Only created when akiip.contextual.enabled=true.
 */
@Component
@ConditionalOnProperty(name = "akiip.contextual.enabled", havingValue = "true")
class SpringAiContextGenerator implements ContextGeneratorPort {

    static final String SYSTEM_PROMPT = """
            You situate a chunk of a document within the whole document, to improve search retrieval.
            Reply with ONE sentence of at most 40 words: what the chunk is about and where it belongs in the document.
            Use the document's own names, services and error codes. No preamble, no quotes. /no_think""";

    private final ChatClient client;
    private final String model;

    SpringAiContextGenerator(ChatModel chatModel, @Value("${akiip.contextual.model:qwen3:4b}") String model) {
        this.client = ChatClient.create(chatModel);
        this.model = model;
    }

    @Override
    public String situate(String documentTitle, String documentText, String chunkText) {
        String user = "<document title=\"" + documentTitle.replace("\"", "'") + "\">\n" + documentText
                + "\n</document>\n\nHere is the chunk to situate within the whole document:\n<chunk>\n" + chunkText
                + "\n</chunk>";
        String text = client.prompt().system(SYSTEM_PROMPT).user(user)
                .options(ChatOptions.builder().model(model).temperature(0.0).maxTokens(120))
                .call().content();
        String sentence = ThinkFilter.stripThinking(text);
        return sentence == null ? null : sentence.replaceAll("\\s+", " ").strip();
    }
}
