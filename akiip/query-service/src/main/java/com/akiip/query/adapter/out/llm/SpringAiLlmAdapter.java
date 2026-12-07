package com.akiip.query.adapter.out.llm;

import com.akiip.query.application.port.out.LlmPort;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * ADAPTER: implements LlmPort with Spring AI's ChatClient.
 * The only class that knows Spring AI exists. Which model it talks to
 * (Ollama qwen3:4b today, Bedrock later) is decided by configuration.
 */
@Component
class SpringAiLlmAdapter implements LlmPort {

    static final String SYSTEM_PROMPT = "You are a concise assistant for software engineers. Answer in at most 5 sentences.";

    /** Reasoning models (Qwen3, DeepSeek-R1) may put their private reasoning in front of the answer. */
    private static final Pattern THINK_BLOCK = Pattern.compile("(?s)<think>.*?</think>");

    private final ChatClient chatClient;

    SpringAiLlmAdapter(ChatClient.Builder chatClientBuilder,
                       @Value("${akiip.llm.disable-thinking:true}") boolean disableThinking) {
        // "/no_think" is Qwen3's switch for "answer directly"; other models simply ignore it.
        this.chatClient = chatClientBuilder
                .defaultSystem(disableThinking ? SYSTEM_PROMPT + " /no_think" : SYSTEM_PROMPT)
                .build();
    }

    @Override
    public String ask(String question) {
        String answer = chatClient.prompt()
                .user(question)
                .call()
                .content();
        return stripThinking(answer);
    }

    static String stripThinking(String answer) {
        return answer == null ? null : THINK_BLOCK.matcher(answer).replaceAll("").strip();
    }
}
