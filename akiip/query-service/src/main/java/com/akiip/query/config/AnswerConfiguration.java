package com.akiip.query.config;

import com.akiip.query.application.answer.DefaultSystemPromptProvider;
import com.akiip.query.application.answer.SystemPromptProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Beans of the answer flow that have a replaceable default. */
@Configuration(proxyBeanMethods = false)
class AnswerConfiguration {

    /** The built-in system prompt, unless an adapter (Day 26: tenant prompts from the database) provides one. */
    @Bean
    @ConditionalOnMissingBean(SystemPromptProvider.class)
    SystemPromptProvider defaultSystemPromptProvider() {
        return new DefaultSystemPromptProvider();
    }
}
