package com.akiip.query.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.query.application.port.out.ChunkLookupPort;
import com.akiip.query.domain.answer.SourceChunk;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * GET /api/v1/chunks/{chunkId}: citation preview (Day 14). Shows the exact text a citation points to, plus
 * the surrounding PARENT section, so a reader can check the answer against the source in one click.
 *
 * <p>Access is checked again here, not trusted from the answer: the chunk must belong to the caller's tenant
 * and (Day 17) the caller must be allowed to read its document. Anything else is 404, so the endpoint does not
 * reveal that a chunk exists. Superseded or deleted chunks are still shown, flagged, so old conversations keep
 * working: {@code latest=false} means a newer version of the document exists.
 */
@RestController
@RequestMapping("/api/v1/chunks")
class ChunkController {

    private final ChunkLookupPort chunks;

    ChunkController(ChunkLookupPort chunks) {
        this.chunks = chunks;
    }

    @GetMapping("/{chunkId}")
    ChunkPreview preview(@PathVariable UUID chunkId, CurrentUser user) {
        SourceChunk chunk = chunks.findById(user.tenantId(), chunkId)
                .filter(c -> c.visibleTo(user.groups()))
                .orElseThrow(() -> new ResourceNotFoundException("Chunk", chunkId));
        SourceChunk parent = chunk.parentChunkId() == null ? null
                : chunks.findById(user.tenantId(), chunk.parentChunkId()).orElse(null);
        return new ChunkPreview(chunk.id(), chunk.documentId(), chunk.title(), chunk.docType(), chunk.versionNo(),
                chunk.chunkLevel(), chunk.sectionPath(), chunk.pageNo(), chunk.uri(), chunk.content(),
                parent == null ? null : parent.content(), chunk.latest(), "DELETED".equals(chunk.documentStatus()));
    }

    /**
     * @param parentContent the whole section around the chunk (what the model read, small-to-big), null if none
     * @param latest        false: a newer version of the document replaced this text
     * @param deleted       true: the document was deleted after the answer was given
     */
    public record ChunkPreview(UUID chunkId, UUID documentId, String title, String docType, Integer versionNo,
                               String chunkLevel, String section, Integer pageNo, String uri, String content,
                               String parentContent, boolean latest, boolean deleted) {
    }
}
