package com.akiip.query.adapter.out.llm;

import com.akiip.commons.llm.ThinkFilter;
import com.akiip.query.application.port.out.LlmMessage;
import com.akiip.query.application.port.out.LlmPort;
import com.akiip.query.application.port.out.LlmRequest;
import com.akiip.query.application.port.out.LlmResult;
import com.akiip.query.application.port.out.LlmUnavailableException;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * ADAPTER: implements LlmPort with Spring AI's ChatClient, talking to Ollama directly.
 * The only class that knows Spring AI exists. Which model it talks to
 * (Ollama qwen3:4b today, Bedrock later) is decided by configuration.
 *
 * <p>Active when {@code akiip.llm.mode=direct} (the default before Day 20). With {@code akiip.llm.mode=gateway}
 * {@code LlmGatewayAdapter} is used instead and every call goes through llm-gateway-service.
 */
@Component
@ConditionalOnProperty(name = "akiip.llm.mode", havingValue = "direct", matchIfMissing = true)
class SpringAiLlmAdapter implements LlmPort {

    static final String SYSTEM_PROMPT = "You are a concise assistant for software engineers. Answer in at most 5 sentences.";

    /** Qwen3's switch for "answer directly, no reasoning"; other models simply ignore it. */
    static final String NO_THINK = " /no_think";

    private final ChatClient devClient;
    private final ChatClient client;
    private final boolean disableThinking;
    private final Duration timeout;

    SpringAiLlmAdapter(ChatClient.Builder chatClientBuilder,
                       @Value("${akiip.llm.disable-thinking:true}") boolean disableThinking,
                       @Value("${akiip.llm.timeout:120s}") Duration timeout) {
        this.disableThinking = disableThinking;
        this.timeout = timeout;
        this.devClient = chatClientBuilder.clone()
                .defaultSystem(disableThinking ? SYSTEM_PROMPT + NO_THINK : SYSTEM_PROMPT)
                .build();
        this.client = chatClientBuilder.clone().build();
    }

    @Override
    public String ask(String question) {
        String answer = devClient.prompt()
                .user(question)
                .call()
                .content();
        return stripThinking(answer);
    }

    @Override
    public LlmResult generate(LlmRequest request) {
        try {
            ChatResponse response = spec(request).call().chatResponse();
            if (response == null || response.getResult() == null) {
                throw new LlmUnavailableException("The model returned no answer.");
            }
            Usage usage = response.getMetadata().getUsage();
            return new LlmResult(stripThinking(response.getResult().getOutput().getText()),
                    response.getMetadata().getModel(),
                    usage == null ? null : usage.getPromptTokens(),
                    usage == null ? null : usage.getCompletionTokens());
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new LlmUnavailableException("The language model is not reachable or failed: " + e.getMessage(), e);
        }
    }

    @Override
    public LlmResult stream(LlmRequest request, Consumer<String> onToken) {
        ThinkFilter filter = new ThinkFilter();
        StringBuilder text = new StringBuilder();
        AtomicReference<ChatResponse> last = new AtomicReference<>();
        try {
            spec(request).stream().chatResponse()
                    .doOnNext(response -> {
                        last.set(response);
                        String piece = response.getResult() == null ? null : response.getResult().getOutput().getText();
                        String visible = filter.accept(piece);
                        if (!visible.isEmpty()) {
                            text.append(visible);
                            onToken.accept(visible);
                        }
                    })
                    .blockLast(timeout);
        } catch (RuntimeException e) {
            throw new LlmUnavailableException("The language model is not reachable or failed: " + e.getMessage(), e);
        }
        String rest = filter.finish();
        if (!rest.isEmpty()) {
            text.append(rest);
            onToken.accept(rest);
        }
        ChatResponse response = last.get();
        Usage usage = response == null ? null : response.getMetadata().getUsage();
        return new LlmResult(text.toString().strip(),
                response == null ? null : response.getMetadata().getModel(),
                usage == null ? null : usage.getPromptTokens(),
                usage == null ? null : usage.getCompletionTokens());
    }

    private ChatClient.ChatClientRequestSpec spec(LlmRequest request) {
        ChatClient.ChatClientRequestSpec spec = client.prompt();
        if (request.system() != null) {
            spec = spec.system(disableThinking ? request.system() + NO_THINK : request.system());
        }
        spec = spec.messages(toMessages(request.messages()));
        if (request.temperature() != null || request.maxTokens() != null) {
            spec = spec.options(ChatOptions.builder().temperature(request.temperature()).maxTokens(request.maxTokens()));
        }
        return spec;
    }

    private static List<Message> toMessages(List<LlmMessage> messages) {
        return messages.stream()
                .map(m -> m.role() == LlmMessage.Role.USER
                        ? (Message) new UserMessage(m.content())
                        : new AssistantMessage(m.content()))
                .toList();
    }

    static String stripThinking(String answer) {
        return ThinkFilter.stripThinking(answer);
    }
}
