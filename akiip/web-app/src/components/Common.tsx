import { useEffect, useState, type ReactNode } from 'react';
import { api, ApiError } from '../api';
import type { ChunkPreview } from '../types';

export function Badge({ children, tone = 'neutral' }: { children: ReactNode; tone?: string }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}

export const confidenceTone = (c: string | null) =>
  c === 'HIGH' ? 'good' : c === 'MEDIUM' ? 'warn' : c === 'LOW' ? 'bad' : 'neutral';
export const severityTone = (s: string) => (s === 'SEV1' ? 'bad' : s === 'SEV2' ? 'warn' : 'neutral');
export const statusTone = (s: string) =>
  ['RESOLVED', 'SUCCEEDED', 'INDEXED', 'APPROVED'].includes(s) ? 'good'
    : ['FAILED', 'REJECTED', 'EXPIRED', 'TRIGGERED'].includes(s) ? 'bad'
      : s.startsWith('PENDING') || s === 'ACKNOWLEDGED' || s === 'MITIGATED' ? 'warn' : 'neutral';

export function ErrorBox({ error }: { error: unknown }) {
  if (!error) return null;
  const text = error instanceof ApiError ? `${error.message} (${error.status})` : String(error);
  return <div className="error">{text}</div>;
}

/** Loads data once (and again when `deps` change); returns [data, error, reload]. */
export function useLoad<T>(load: () => Promise<T>, deps: unknown[] = []): [T | null, unknown, () => void] {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [tick, setTick] = useState(0);
  useEffect(() => {
    let live = true;
    load().then((d) => live && (setData(d), setError(null))).catch((e) => live && setError(e));
    return () => { live = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, tick]);
  return [data, error, () => setTick((t) => t + 1)];
}

/** Side panel with the exact text a citation points to (GET /api/v1/chunks/{id}, permission-checked). */
export function CitationDrawer({ chunkId, title, onClose }: { chunkId: string | null; title?: string; onClose: () => void }) {
  const [chunk, error] = useLoad<ChunkPreview | null>(() => (chunkId ? api.get(`/api/v1/chunks/${chunkId}`) : Promise.resolve(null)), [chunkId]);
  if (!chunkId) return null;
  return (
    <aside className="drawer">
      <div className="drawer-head">
        <strong>{chunk?.title ?? title ?? 'Source'}</strong>
        <button className="link" onClick={onClose}>Close</button>
      </div>
      <ErrorBox error={error} />
      {chunk && (
        <>
          <div className="muted">{chunk.docType} · version {chunk.versionNo}{chunk.section ? ` · ${chunk.section}` : ''}</div>
          {!chunk.latest && <div className="warning">A newer version of this document exists.</div>}
          {chunk.deleted && <div className="warning">This document was deleted after the answer was given.</div>}
          <h4>Matched text</h4>
          <pre className="source-text">{chunk.content}</pre>
          {chunk.parentContent && (<><h4>Whole section (what the model read)</h4><pre className="source-text">{chunk.parentContent}</pre></>)}
        </>
      )}
    </aside>
  );
}
