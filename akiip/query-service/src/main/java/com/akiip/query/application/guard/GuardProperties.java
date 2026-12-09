package com.akiip.query.application.guard;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * akiip.guard.* (Day 19).
 *
 * @param enabled                 master switch for all answer guardrails
 * @param blockInjectedQuestions  refuse questions that try to override the assistant's instructions
 * @param filterInjectedSources   leave out retrieved sources that contain instructions aimed at the model
 */
@ConfigurationProperties(prefix = "akiip.guard")
public record GuardProperties(@DefaultValue("true") boolean enabled,
                              @DefaultValue("true") boolean blockInjectedQuestions,
                              @DefaultValue("true") boolean filterInjectedSources) {

    public static GuardProperties defaults() {
        return new GuardProperties(true, true, true);
    }
}
