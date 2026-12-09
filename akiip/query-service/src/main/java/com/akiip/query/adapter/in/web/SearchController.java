package com.akiip.query.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.query.application.search.InvalidSearchRequestException;
import com.akiip.query.application.search.SearchCommand;
import com.akiip.query.application.search.SearchService;
import com.akiip.query.domain.search.SearchMode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * POST /api/v1/search: hybrid search over the caller's tenant (Days 10-12).
 * <pre>
 * { "query": "ERR-1042 after a deployment",            required
 *   "docTypes": ["RUNBOOK", "POSTMORTEM"],             optional, default all
 *   "mode": "HYBRID",                                  optional: HYBRID | KEYWORD | VECTOR
 *   "rerank": true,                                    optional, default true (if the reranker is enabled)
 *   "limit": 8 }                                       optional
 * </pre>
 * Any authenticated user of a tenant may search; results only come from that tenant.
 */
@RestController
@RequestMapping("/api/v1/search")
class SearchController {

    private final SearchService searchService;

    SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    @PostMapping
    SearchResponse search(@RequestBody SearchRequest request, CurrentUser user) {
        SearchCommand command = new SearchCommand(
                request.query(),
                request.docTypes() == null ? null : new LinkedHashSet<>(request.docTypes()),
                mode(request.mode()),
                request.rerank(),
                request.limit());
        return SearchResponse.from(searchService.search(user, command));
    }

    private static SearchMode mode(String mode) {
        if (mode == null || mode.isBlank()) {
            return SearchMode.HYBRID;
        }
        try {
            return SearchMode.valueOf(mode.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidSearchRequestException("Unknown mode '" + mode + "'. Allowed: "
                    + Arrays.toString(SearchMode.values()));
        }
    }

    /** JSON body; a public record so Jackson can always create it. */
    public record SearchRequest(String query, List<String> docTypes, String mode, Boolean rerank, Integer limit) {
    }
}
