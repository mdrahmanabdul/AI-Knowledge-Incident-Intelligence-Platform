package com.akiip.query.application.answer;

import com.akiip.commons.security.CurrentUser;
import com.akiip.query.application.port.out.ChunkLookupPort;
import com.akiip.query.application.port.out.LlmPort;
import com.akiip.query.application.port.out.LlmRequest;
import com.akiip.query.application.port.out.LlmResult;
import com.akiip.query.application.port.out.ToolExecutionPort;
import com.akiip.query.application.search.SearchCommand;
import com.akiip.query.application.search.SearchOutcome;
import com.akiip.query.application.search.SearchResultItem;
import com.akiip.query.application.search.SearchService;
import com.akiip.query.domain.answer.SourceChunk;
import com.akiip.query.domain.search.ChunkHit;
import com.akiip.query.domain.search.SearchMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Grounded answers (Days 13-14): the 7 steps of the platform, minus tools.
 * <pre>
 *  question -> search (hybrid + rerank, Days 10-12) -> abstain if nothing relevant
 *           -> small-to-big context, numbered sources, token budget        (ContextAssembler)
 *           -> prompt: rules + &lt;source id="n"&gt; blocks + question         (PromptBuilder)
 *           -> LLM (qwen3:4b) -> "NOT_FOUND"? abstain
 *           -> drop citations of unknown sources, verify the rest           (CitationVerifier)
 *           -> answer + citations + groundedness + confidence
 * </pre>
 * Day 25, with {@code allowTools}: after search, {@link ToolPlanner} may pick one of the user's tools. A read-only
 * tool runs and its output becomes one more numbered source ("live data"); a tool that changes something is only
 * proposed (PENDING_CONFIRMATION) and returned in {@code actions} for the user to confirm.
 */
@Service
public class AnswerService {

    private static final Logger log = LoggerFactory.getLogger(AnswerService.class);

    public static final String NOT_FOUND_MESSAGE =
            "I could not find this in the knowledge base. Try rephrasing the question, or check that the "
                    + "relevant runbook or document has been uploaded.";

    private final SearchService search;
    private final ChunkLookupPort chunks;
    private final LlmPort llm;
    private final AnswerProperties properties;
    private final SystemPromptProvider systemPrompt;
    private final AnswerGuard guard;
    private final ToolPlanner toolPlanner;
    private final ToolExecutionPort tools;

    public AnswerService(SearchService search, ChunkLookupPort chunks, LlmPort llm, AnswerProperties properties,
                         SystemPromptProvider systemPrompt, AnswerGuard guard, ToolPlanner toolPlanner,
                         ToolExecutionPort tools) {
        this.search = search;
        this.chunks = chunks;
        this.llm = llm;
        this.properties = properties;
        this.systemPrompt = systemPrompt;
        this.guard = guard;
        this.toolPlanner = toolPlanner;
        this.tools = tools;
    }

    public AnswerOutcome answer(CurrentUser user, AnswerCommand command) {
        return answer(user, command, AnswerListener.NONE);
    }

    public AnswerOutcome answer(CurrentUser user, AnswerCommand command, AnswerListener listener) {
        long start = System.nanoTime();
        Map<String, Long> timings = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();

        // Day 19: input guardrail (prompt injection, abuse) before anything is searched or generated
        AnswerGuard.Verdict input = guard.checkQuestion(command.question());
        if (input.blocked()) {
            return abstain(null, command.question(), AbstainReason.BLOCKED, input.message(), false, null,
                    List.of(), warnings, timings, start, List.of());
        }

        // 1-3. Receive, retrieve, rank
        listener.stage("retrieving");
        long t = System.nanoTime();
        int maxSources = command.maxSources() == null ? properties.maxSources()
                : Math.max(1, Math.min(command.maxSources(), properties.maxSources()));
        SearchOutcome found = search.search(user, new SearchCommand(command.question(), command.docTypes(),
                SearchMode.HYBRID, null, maxSources));
        timings.put("search", millisSince(t));
        warnings.addAll(found.warnings());
        if (found.rerankFallback() != null) {
            warnings.add("Sources were not reranked (" + found.rerankFallback() + "); answer quality may be lower.");
        }
        // 7. Act (Day 25): a read-only tool may add live data; a change is only proposed
        List<ActionView> actions = new ArrayList<>();
        String liveData = null;
        if (command.allowTools()) {
            listener.stage("using-tools");
            t = System.nanoTime();
            List<ToolExecutionPort.ToolInfo> available = tools.tools();
            var plan = toolPlanner.plan(found.query(), available);
            if (plan.isPresent()) {
                ToolExecutionPort.ActionResult result = tools.propose(plan.get().tool(), plan.get().arguments(),
                        "While answering: " + found.query(), command.conversationId());
                ActionView view = new ActionView(result.id(), result.tool(), result.arguments(), result.riskTier(),
                        result.status(), result.error() != null ? result.error() : result.resultText());
                actions.add(view);
                listener.action(view);
                if ("SUCCEEDED".equals(result.status()) && result.resultText() != null) {
                    liveData = guard.cleanAnswer(result.resultText());
                } else if (result.status() != null && result.status().startsWith("PENDING")) {
                    warnings.add("An action was prepared and waits for your confirmation: " + result.tool() + ".");
                } else {
                    warnings.add("The tool " + result.tool() + " failed: " + result.error());
                }
            }
            timings.put("tools", millisSince(t));
        }
        boolean nothingRelevant = found.results().isEmpty() || found.abstained();
        if (nothingRelevant && liveData == null) {
            AbstainReason reason = found.results().isEmpty() ? AbstainReason.NO_RESULTS : AbstainReason.LOW_RELEVANCE;
            return abstain(found.retrievalLogId(), found.query(), reason, null, found.reranked(), found.topScore(),
                    List.of(), warnings, timings, start, actions);
        }

        // 4. Context: parents of the matched chunks, numbered, within the token budget
        t = System.nanoTime();
        List<NumberedSource> sources = List.of();
        if (!nothingRelevant) {
            Map<UUID, SourceChunk> details = chunks.findByIds(user.tenantId(), idsToLookUp(found.results()));
            sources = ContextAssembler.assemble(found.results(), details, maxSources,
                    properties.contextTokenBudget(), properties.maxSourceTokens());
            // Day 19: drop sources that contain instructions aimed at the model (indirect prompt injection)
            AnswerGuard.Filtered filtered = guard.filterSources(sources);
            sources = filtered.sources();
            warnings.addAll(filtered.warnings());
        }
        if (liveData != null) {
            List<NumberedSource> withLive = new ArrayList<>(sources);
            ActionView live = actions.getFirst();
            withLive.add(new NumberedSource(withLive.size() + 1, null, null, null, "Live data: " + live.tool(),
                    "LIVE_DATA", live.tool(), null, null, null, liveData, ContextAssembler.snippet(liveData), null,
                    ContextAssembler.estimateTokens(liveData)));
            sources = List.copyOf(withLive);
        }
        timings.put("context", millisSince(t));
        if (sources.isEmpty()) {
            return abstain(found.retrievalLogId(), found.query(), AbstainReason.NO_RESULTS, null, found.reranked(),
                    found.topScore(), List.of(), warnings, timings, start, actions);
        }
        listener.sources(sources);

        // 5. Generate (streamed token by token when the caller listens, Day 16)
        listener.stage("generating");
        t = System.nanoTime();
        LlmRequest request = new LlmRequest("ANSWER", systemPrompt.systemPrompt(user.tenantId()),
                List.of(com.akiip.query.application.port.out.LlmMessage.user(
                        PromptBuilder.userMessage(found.query(), sources))),
                properties.temperature(), properties.maxAnswerTokens());
        LlmResult generated = listener.streaming() ? llm.stream(request, listener::token) : llm.generate(request);
        timings.put("generate", millisSince(t));

        if (PromptBuilder.isNotFound(generated.text())) {
            AnswerOutcome outcome = abstain(found.retrievalLogId(), found.query(), AbstainReason.NOT_IN_SOURCES, null,
                    found.reranked(), found.topScore(), sources, warnings, timings, start, actions);
            return withUsage(outcome, generated);
        }

        // 6. Reference: drop citations of sources that do not exist, verify the others (Day 14)
        listener.stage("verifying");
        t = System.nanoTime();
        String answer = CitationParser.removeUnknown(generated.text(), sources.size());
        if (!answer.equals(generated.text())) {
            warnings.add("The model cited sources that do not exist; those citations were removed.");
        }
        answer = guard.cleanAnswer(answer);   // Day 19: no personal data or secrets in what we return
        CitationVerifier.Result check = CitationVerifier.verify(answer, sources, properties.minSupport());
        List<Citation> citations = new ArrayList<>();
        Set<Integer> cited = CitationParser.cited(answer);
        for (NumberedSource source : sources) {
            if (cited.contains(source.n())) {
                citations.add(Citation.of(source, check.verified().contains(source.n()),
                        check.bestSupport().getOrDefault(source.n(), 0.0)));
            }
        }
        if (citations.isEmpty()) {
            warnings.add("The answer does not cite any source; treat it with care.");
        } else if (!check.unsupportedSentences().isEmpty()) {
            warnings.add(check.unsupportedSentences().size() + " statement(s) are not clearly supported by the "
                    + "sources they cite.");
        }
        Confidence confidence = Confidence.of(check.groundedness(), found.reranked(), found.topScore(), properties);
        timings.put("verify", millisSince(t));

        log.info("Answered with {} sources, {} citations, groundedness {}, confidence {}", sources.size(),
                citations.size(), check.groundedness(), confidence);
        return new AnswerOutcome(found.retrievalLogId(), found.query(), answer, false, null, List.copyOf(citations),
                sources, check.groundedness(), confidence, found.reranked(), found.topScore(), generated.model(),
                generated.promptTokens(), generated.completionTokens(), List.copyOf(warnings), Map.copyOf(timings),
                millisSince(start), actions);
    }

    /** The matched chunks and their parents. */
    private static Set<UUID> idsToLookUp(List<SearchResultItem> results) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (SearchResultItem result : results) {
            ChunkHit hit = result.hit().chunk();
            ids.add(hit.chunkId());
            if (hit.parentChunkId() != null) {
                ids.add(hit.parentChunkId());
            }
        }
        return ids;
    }

    private AnswerOutcome abstain(UUID retrievalLogId, String question, AbstainReason reason, String message,
                                  boolean reranked, Double topScore, List<NumberedSource> sources,
                                  List<String> warnings, Map<String, Long> timings, long start,
                                  List<ActionView> actions) {
        log.info("Abstained: {}", reason);
        return new AnswerOutcome(retrievalLogId, question, message == null ? NOT_FOUND_MESSAGE : message, true, reason,
                List.of(), sources, 0.0, Confidence.NONE, reranked, topScore, null, null, null,
                List.copyOf(warnings), Map.copyOf(timings), millisSince(start), actions);
    }

    private static AnswerOutcome withUsage(AnswerOutcome o, LlmResult generated) {
        return new AnswerOutcome(o.retrievalLogId(), o.question(), o.answer(), o.abstained(), o.abstainReason(),
                o.citations(), o.sources(), o.groundedness(), o.confidence(), o.reranked(), o.topScore(),
                generated.model(), generated.promptTokens(), generated.completionTokens(), o.warnings(),
                o.timingsMs(), o.latencyMs(), o.actions());
    }

    private static long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
