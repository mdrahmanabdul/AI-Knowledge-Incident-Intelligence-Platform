package com.akiip.ingestion.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEventEntity, Long> {

    /** Oldest unpublished events first (read-only look, e.g. for tests and admin screens). */
    List<OutboxEventEntity> findTop100ByPublishedAtIsNullOrderByIdAsc();

    /**
     * What the outbox relay publishes next. FOR UPDATE locks the rows until the relay's
     * transaction commits; SKIP LOCKED lets a second relay instance take the NEXT rows
     * instead of waiting, so two instances never publish the same event at the same time.
     */
    @Query(value = """
            SELECT * FROM outbox
            WHERE published_at IS NULL
            ORDER BY id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEventEntity> lockNextBatch(@Param("limit") int limit);
}
