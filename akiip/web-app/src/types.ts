// JSON shapes of the AKIIP APIs (Days 13-27), as far as the web app uses them.

export interface Citation {
  n: number; chunkId: string | null; documentId: string | null; title: string; docType: string; section: string | null;
  versionNo: number | null; snippet: string; rerankScore: number | null; verified: boolean; support: number;
}
export interface SourceView {
  n: number; chunkId: string | null; documentId: string | null; title: string; docType: string; section: string | null;
  versionNo: number | null; snippet: string; rerankScore: number | null;
}
export interface ActionView {
  actionId: string | null; tool: string; arguments: Record<string, unknown>; riskTier: number; status: string; summary: string | null;
}
export interface Answer {
  messageId: string | null; question: string; answer: string; abstained: boolean; abstainReason: string | null;
  confidence: string; groundedness: number; citations: Citation[]; sources: SourceView[]; reranked: boolean;
  topScore: number | null; model: string | null; warnings: string[]; latencyMs: number; actions: ActionView[];
}
export interface ConversationSummary { id: string; title: string; updatedAt: string; messageCount: number; incidentId: string | null; }
export interface StoredMessage {
  id: string; role: 'USER' | 'ASSISTANT'; content: string; abstained: boolean; confidence: string | null;
  groundedness: number | null; citations: Citation[]; warnings: string[]; createdAt: string;
}
export interface ChunkPreview {
  chunkId: string; title: string; docType: string; versionNo: number; section: string | null; content: string;
  parentContent: string | null; latest: boolean; deleted: boolean;
}
export interface DocumentSummary {
  id: string; title: string; docType: string; allowedGroups: string[]; updatedAt: string; versionNo: number | null;
  versionStatus: string | null; chunkCount: number | null; sizeBytes: number | null; uploadedBy: string | null;
}
export interface Incident {
  id: string; title: string; service: string; severity: string; status: string; alertName: string | null; source: string;
  summary: string | null; rootCause: string | null; rootCauseCategory: string | null; resolution: string | null;
  errorSignatures: string[]; startedAt: string; acknowledgedAt: string | null; resolvedAt: string | null; createdBy: string;
}
export interface IncidentEvent { id: string; type: string; actor: string; message: string; at: string; }
export interface SimilarIncident { incident: Incident; score: number; reasons: string[]; }
export interface Hit { chunkId: string; documentId: string; title: string; docType: string; section: string | null; content: string; }
export interface Similar { incidents: SimilarIncident[]; documents: Hit[]; warnings: string[]; }
export interface Briefing {
  id: string; content: string; sources: { n: number; kind: string; title: string; documentId: string | null; chunkId: string | null; incidentId: string | null; snippet: string }[];
  warnings: string[]; model: string | null; createdBy: string; createdAt: string; latencyMs: number;
}
export interface PostmortemDraft { id: string; content: string; publishedDocumentId: string | null; createdAt: string; }
export interface Tool {
  name: string; title: string; description: string; riskTier: number; enabled: boolean; readOnly: boolean;
  allowedGroups: string[]; approverGroups: string[]; inputSchema: Record<string, unknown>;
}
export interface Action {
  id: string; toolName: string; arguments: Record<string, unknown>; reason: string | null; riskTier: number; status: string;
  requestedBy: string; decidedBy: string | null; executedBy: string | null; resultText: string | null; error: string | null;
  createdAt: string; expiresAt: string | null;
}
