package com.akiip.query.application.port.out;

import com.akiip.query.domain.answer.SourceChunk;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * PORT: reads chunks by id (Day 13 small-to-big: the PARENT around a matched CHILD; Day 14 citation preview).
 * Only chunks of the given tenant are returned.
 */
public interface ChunkLookupPort {

    /** The chunks with these ids that belong to the tenant, by id. Unknown ids are simply missing. */
    Map<UUID, SourceChunk> findByIds(UUID tenantId, Collection<UUID> chunkIds);

    /** One chunk of the tenant, whatever its version or document status (the caller decides what to show). */
    default Optional<SourceChunk> findById(UUID tenantId, UUID chunkId) {
        return Optional.ofNullable(findByIds(tenantId, java.util.List.of(chunkId)).get(chunkId));
    }
}
