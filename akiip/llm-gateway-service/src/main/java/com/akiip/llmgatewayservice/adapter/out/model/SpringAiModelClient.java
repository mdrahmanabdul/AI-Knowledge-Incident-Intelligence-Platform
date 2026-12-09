package com.akiip.llmgatewayservice.adapter.out.model;

import com.akiip.commons.llm.ThinkFilter;
import com.akiip.llmgatewayservice.application.ModelClient;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * ADAPTER: {@link ModelClient} with Spring AI. The model name is set per call, so one Ollama connection serves
 * every route (qwen3:4b for answers, a smaller model for rewriting, ...). Think blocks are removed here, once,
 * for every caller.
 */
@Component
class SpringAiModelClient implements ModelClient {

    private final ChatClient client;
    private final Duration timeout;

    SpringAiModelClient(ChatModel chatModel, @Value("${akiip.gateway.timeout:120s}") Duration timeout) {
        this.client = ChatClient.create(chatModel);
        this.timeout = timeout;
    }

    @Override
    public ModelResponse call(ModelCall call) {
        ChatResponse response = spec(call).call().chatResponse();
        if (response == null || response.getResult() == null) {
            throw new IllegalStateException("The model returned no answer");
        }
        Usage usage = response.getMetadata().getUsage();
        return new ModelResponse(ThinkFilter.stripThinking(response.getResult().getOutput().getText()),
                model(response, call), usage == null ? null : usage.getPromptTokens(),
                usage == null ? null : usage.getCompletionTokens());
    }

    @Override
    public ModelResponse stream(ModelCall call, Consumer<String> onToken) {
        ThinkFilter filter = new ThinkFilter();
        StringBuilder text = new StringBuilder();
        AtomicReference<ChatResponse> last = new AtomicReference<>();
        spec(call).stream().chatResponse()
                .doOnNext(response -> {
                    last.set(response);
                    String visible = filter.accept(response.getResult() == null ? null
                            : response.getResult().getOutput().getText());
                    if (!visible.isEmpty()) {
                        text.append(visible);
                        onToken.accept(visible);
                    }
                })
                .blockLast(timeout);
        String rest = filter.finish();
        if (!rest.isEmpty()) {
            text.append(rest);
            onToken.accept(rest);
        }
        ChatResponse response = last.get();
        Usage usage = response == null ? null : response.getMetadata().getUsage();
        return new ModelResponse(text.toString().strip(), response == null ? call.model() : model(response, call),
                usage == null ? null : usage.getPromptTokens(), usage == null ? null : usage.getCompletionTokens());
    }

    private ChatClient.ChatClientRequestSpec spec(ModelCall call) {
        ChatClient.ChatClientRequestSpec spec = client.prompt();
        if (call.system() != null) {
            spec = spec.system(call.system());
        }
        List<Message> messages = call.messages().stream()
                .map(m -> "ASSISTANT".equalsIgnoreCase(m.role())
                        ? (Message) new AssistantMessage(m.content())
                        : new UserMessage(m.content()))
                .toList();
        return spec.messages(messages)
                .options(ChatOptions.builder().model(call.model()).temperature(call.temperature()).maxTokens(call.maxTokens()));
    }

    private static String model(ChatResponse response, ModelCall call) {
        String model = response.getMetadata().getModel();
        return model == null || model.isBlank() ? call.model() : model;
    }
}
