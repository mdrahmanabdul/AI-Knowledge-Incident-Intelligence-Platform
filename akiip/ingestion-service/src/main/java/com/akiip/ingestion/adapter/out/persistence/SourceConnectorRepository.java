package com.akiip.ingestion.adapter.out.persistence;

import com.akiip.ingestion.domain.SourceType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SourceConnectorRepository extends JpaRepository<SourceConnectorEntity, UUID> {

    List<SourceConnectorEntity> findByTenantId(UUID tenantId);

    Optional<SourceConnectorEntity> findByTenantIdAndType(UUID tenantId, SourceType type);

    Optional<SourceConnectorEntity> findByTenantIdAndName(UUID tenantId, String name);

    /**
     * Creates a tenant's "Manual uploads" connector the first time it is needed.
     * ON CONFLICT DO NOTHING makes it safe when two first uploads arrive at the same moment
     * (the unique key is (tenant_id, name)). config/status/created_at use the column defaults.
     */
    @Modifying
    @Query(value = """
            INSERT INTO source_connector (id, tenant_id, type, name)
            VALUES (:id, :tenantId, 'UPLOAD', :name)
            ON CONFLICT (tenant_id, name) DO NOTHING
            """, nativeQuery = true)
    int insertUploadSourceIfAbsent(@Param("id") UUID id,
                                   @Param("tenantId") UUID tenantId,
                                   @Param("name") String name);
}
