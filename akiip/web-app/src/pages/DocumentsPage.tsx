import { useState } from 'react';
import { api, formatDate } from '../api';
import { isAdmin } from '../auth';
import { Badge, ErrorBox, statusTone, useLoad } from '../components/Common';
import type { DocumentSummary } from '../types';

const DOC_TYPES = ['RUNBOOK', 'POSTMORTEM', 'INCIDENT_REPORT', 'API_SPEC', 'DESIGN_DOC', 'GUIDE', 'CHAT_THREAD', 'CODE', 'OTHER'];

/** Days 5-9, 17 + 28: upload documents (optionally restricted to groups), watch them get indexed, manage access. */
export function DocumentsPage() {
  const [filter, setFilter] = useState({ docType: '', q: '' });
  const [docs, error, reload] = useLoad<DocumentSummary[]>(
    () => api.get(`/api/v1/documents?limit=100&docType=${filter.docType}&q=${encodeURIComponent(filter.q)}`), [filter]);
  const [file, setFile] = useState<File | null>(null);
  const [upload, setUpload] = useState({ docType: 'RUNBOOK', title: '', allowedGroups: '' });
  const [status, setStatus] = useState<string | null>(null);
  const [uploadError, setUploadError] = useState<unknown>(null);

  async function send() {
    if (!file) return;
    setUploadError(null);
    const form = new FormData();
    form.append('file', file);
    form.append('docType', upload.docType);
    if (upload.title.trim()) form.append('title', upload.title.trim());
    if (upload.allowedGroups.trim()) form.append('allowedGroups', upload.allowedGroups.trim());
    try {
      const result = await api.post<{ duplicate: boolean; jobUrl: string | null; versionNo: number }>('/api/v1/documents', form);
      if (result.duplicate) { setStatus('Same content already uploaded: nothing new to index.'); return; }
      setStatus(`Version ${result.versionNo} accepted. Indexing…`);
      for (let i = 0; i < 90 && result.jobUrl; i++) {
        await new Promise((r) => setTimeout(r, 2000));
        const job = await api.get<{ status: string; versionStatus: string; chunksIndexed: number; errorSample: unknown }>(result.jobUrl);
        setStatus(`Job ${job.status}, version ${job.versionStatus}${job.chunksIndexed ? `, ${job.chunksIndexed} chunks indexed` : ''}`);
        if (job.status === 'SUCCEEDED' || job.status === 'FAILED') break;
      }
      reload();
    } catch (e) {
      setUploadError(e);
    }
  }

  async function changeAcl(doc: DocumentSummary) {
    const value = window.prompt('Groups that may read this document (comma-separated, empty = everyone):', doc.allowedGroups.join(','));
    if (value === null) return;
    await api.put(`/api/v1/documents/${doc.id}/acl`, { allowedGroups: value.split(',').map((g) => g.trim()).filter(Boolean) });
    reload();
  }

  async function remove(doc: DocumentSummary) {
    if (!window.confirm(`Delete "${doc.title}"? It disappears from search at once; its files are purged in the background.`)) return;
    await api.del(`/api/v1/documents/${doc.id}`);
    reload();
  }

  return (
    <div className="page">
      <h2>Documents</h2>
      <div className="card">
        <h3>Upload</h3>
        <div className="form-row">
          <input type="file" accept=".pdf,.docx,.md,.markdown,.txt,.log,.html,.htm,.json,.yaml,.yml" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          <select value={upload.docType} onChange={(e) => setUpload({ ...upload, docType: e.target.value })}>
            {DOC_TYPES.map((t) => <option key={t}>{t}</option>)}
          </select>
          <input placeholder="Title (optional)" value={upload.title} onChange={(e) => setUpload({ ...upload, title: e.target.value })} />
          <input placeholder="Only for groups, e.g. sre (optional)" value={upload.allowedGroups}
            onChange={(e) => setUpload({ ...upload, allowedGroups: e.target.value })} />
          <button className="primary" disabled={!file} onClick={send}>Upload</button>
        </div>
        {status && <div className="muted">{status}</div>}
        <ErrorBox error={uploadError} />
      </div>
      <div className="form-row">
        <select value={filter.docType} onChange={(e) => setFilter({ ...filter, docType: e.target.value })}>
          <option value="">All types</option>{DOC_TYPES.map((t) => <option key={t}>{t}</option>)}
        </select>
        <input placeholder="Search titles" value={filter.q} onChange={(e) => setFilter({ ...filter, q: e.target.value })} />
      </div>
      <ErrorBox error={error} />
      <table>
        <thead><tr><th>Title</th><th>Type</th><th>Version</th><th>Status</th><th>Chunks</th><th>Readable by</th><th>Updated</th>{isAdmin() && <th />}</tr></thead>
        <tbody>
          {(docs ?? []).map((d) => (
            <tr key={d.id}>
              <td>{d.title}</td><td>{d.docType}</td><td>{d.versionNo ?? '-'}</td>
              <td>{d.versionStatus && <Badge tone={statusTone(d.versionStatus)}>{d.versionStatus}</Badge>}</td>
              <td>{d.chunkCount ?? '-'}</td>
              <td>{d.allowedGroups.length ? d.allowedGroups.join(', ') : <span className="muted">everyone</span>}</td>
              <td>{formatDate(d.updatedAt)}</td>
              {isAdmin() && <td className="nowrap"><button className="small" onClick={() => changeAcl(d)}>Access</button> <button className="small danger" onClick={() => remove(d)}>Delete</button></td>}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
