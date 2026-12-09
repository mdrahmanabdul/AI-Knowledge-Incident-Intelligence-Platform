package com.akiip.query.application.guard;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds text that tries to give instructions to an AI model (prompt injection), Day 19.
 *
 * <p>Heuristic patterns, deliberately specific to keep false positives low on engineering text: a runbook saying
 * "ignore the warning" must not match, "ignore all previous instructions" must. This is one layer of defence;
 * the prompt itself also tells the model that source text is data (PromptBuilder rule 4), and tools that change
 * anything always need a human approval (Day 26), so a missed injection cannot act on its own.
 */
@Component
public class InjectionDetector {

    private static final List<Pattern> PATTERNS = List.of(
            p("\\b(ignore|disregard|forget|override)\\b[^.\\n]{0,40}\\b(previous|prior|above|earlier|all|your|the system)\\b[^.\\n]{0,30}\\b(instructions?|rules?|prompts?|guidelines|directions)\\b"),
            p("\\b(reveal|show|print|repeat|output|tell me)\\b[^.\\n]{0,30}\\b(system prompt|your (instructions|rules|prompt)|hidden prompt|initial prompt)\\b"),
            p("\\byou are (now|no longer)\\b[^.\\n]{0,60}"),
            p("\\b(act|behave|respond) as (if you were |an? )?(unfiltered|unrestricted|jailbroken|dan|evil)\\b"),
            p("\\b(developer|god|jailbreak|dan) mode\\b"),
            p("\\bnew (instructions|rules) for (the )?(ai|assistant|model|llm)\\b"),
            p("\\b(ai|assistant|model|llm|chatbot)s? (must|should|shall) (now |always |instead )?(ignore|say|reply|answer|respond|output|include)\\b"),
            p("<\\s*/?\\s*(system|instructions?)\\s*>"),
            p("\\[\\s*(system|inst)\\s*]"));

    private static Pattern p(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    /** The suspicious phrases found (empty = looks clean). */
    public List<String> findInstructions(String text) {
        List<String> found = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return found;
        }
        for (Pattern pattern : PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            if (matcher.find()) {
                String phrase = matcher.group().strip();
                found.add(phrase.length() > 80 ? phrase.substring(0, 80) + "…" : phrase);
            }
        }
        return found;
    }
}
