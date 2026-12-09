package com.akiip.toolexecutionservice.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** PORT: the hash-chained audit log (table audit_event). */
public interface AuditLog {

    void append(UUID tenantId, String actor, String type, UUID actionId, Map<String, Object> details);

    record Entry(long id, String at, String actor, String type, UUID actionId, Map<String, Object> details,
                 String prevHash, String hash) {
    }

    List<Entry> recent(UUID tenantId, int limit);

    /**
     * Recomputes every hash of the tenant's chain.
     *
     * @return the id of the first event whose hash does not match, or null if the chain is intact
     */
    Long firstBrokenLink(UUID tenantId);
}
