package com.akiip.query;

import com.akiip.query.application.port.out.LlmPort;
import com.akiip.query.application.port.out.LlmRequest;
import com.akiip.query.application.port.out.LlmResult;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces the LLM in Spring tests (Days 13-16). By default it behaves like an obedient model:
 * <ul>
 *   <li>ANSWER: repeats the first sentence of source 1 and cites it: "... [1]."</li>
 *   <li>REWRITE: returns the last question with " (standalone)" appended</li>
 * </ul>
 * Tests can replace {@link FakeLlm#behaviour} and inspect {@link FakeLlm#requests}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FakeLlmConfig {

    @Bean
    @Primary
    FakeLlm fakeLlm() {
        return new FakeLlm();
    }

    public static class FakeLlm implements LlmPort {

        private static final Pattern FIRST_SOURCE = Pattern.compile("<source id=\"1\"[^>]*>\\n(?:[^\\n]*\\n)?([^.\\n]+\\.)");
        private static final Pattern LAST_QUESTION = Pattern.compile("Last question: (.*)\\n");

        public static final Function<LlmRequest, String> OBEDIENT = request -> {
            String message = request.messages().getLast().content();
            if (request.purpose().equals("REWRITE")) {
                Matcher m = LAST_QUESTION.matcher(message);
                return m.find() ? m.group(1) + " (standalone)" : "?";
            }
            Matcher m = FIRST_SOURCE.matcher(message);
            return m.find() ? m.group(1).replaceAll("\\.$", "") + " [1]." : "NOT_FOUND";
        };

        public volatile Function<LlmRequest, String> behaviour = OBEDIENT;
        public final List<LlmRequest> requests = new CopyOnWriteArrayList<>();

        public void reset() {
            behaviour = OBEDIENT;
            requests.clear();
        }

        @Override
        public String ask(String question) {
            return "fake answer to " + question;
        }

        @Override
        public LlmResult generate(LlmRequest request) {
            requests.add(request);
            return new LlmResult(behaviour.apply(request), "fake-llm", 500, 40);
        }

        @Override
        public LlmResult stream(LlmRequest request, Consumer<String> onToken) {
            LlmResult result = generate(request);
            for (String piece : result.text().split("(?<= )")) {
                onToken.accept(piece);
            }
            return result;
        }
    }
}
