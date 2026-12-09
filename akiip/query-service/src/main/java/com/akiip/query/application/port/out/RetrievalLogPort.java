package com.akiip.query.application.port.out;

import com.akiip.query.application.search.SearchOutcome;
import com.akiip.query.domain.search.SearchFilter;

/** PORT: stores what each search did (retrieval_log table, migration V5). */
public interface RetrievalLogPort {

    /**
     * @param userSubject JWT "sub" of the caller
     * @param filter      the filters that were applied
     * @param outcome     the search result, including the redacted query text and the timings
     */
    void save(String userSubject, SearchFilter filter, SearchOutcome outcome);
}
