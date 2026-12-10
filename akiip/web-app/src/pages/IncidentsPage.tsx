import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, formatDate } from '../api';
import { Badge, CitationDrawer, ErrorBox, severityTone, statusTone, useLoad } from '../components/Common';
import { Markdown } from '../components/Markdown';
import type { Briefing, Incident, IncidentEvent, PostmortemDraft, Similar } from '../types';

/** Days 21-23 + 29: incident list with a form to open one by hand. */
export function IncidentsPage() {
  const [status, setStatus] = useState('');
  const [incidents, error, reload] = useLoad<Incident[]>(() => api.get(`/api/v1/incidents?limit=100&status=${status}`), [status]);
  const [form, setForm] = useState({ title: '', service: '', severity: 'SEV3', summary: '' });
  const navigate = useNavigate();

  async function create() {
    const incident = await api.post<Incident>('/api/v1/incidents', form);
    navigate(`/incidents/${incident.id}`);
  }

  return (
    <div className="page">
      <h2>Incidents <Link className="small-link" to="/incidents/trends">Trends</Link></h2>
      <div className="form-row">
        <select value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">All</option>{['TRIGGERED', 'ACKNOWLEDGED', 'MITIGATED', 'RESOLVED'].map((s) => <option key={s}>{s}</option>)}
        </select>
        <button onClick={reload}>Refresh</button>
      </div>
      <ErrorBox error={error} />
      <table>
        <thead><tr><th>Started</th><th>Severity</th><th>Status</th><th>Title</th><th>Service</th><th>Source</th></tr></thead>
        <tbody>
          {(incidents ?? []).map((i) => (
            <tr key={i.id} className="clickable" onClick={() => navigate(`/incidents/${i.id}`)}>
              <td>{formatDate(i.startedAt)}</td><td><Badge tone={severityTone(i.severity)}>{i.severity}</Badge></td>
              <td><Badge tone={statusTone(i.status)}>{i.status}</Badge></td><td>{i.title}</td><td>{i.service}</td><td>{i.source}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <div className="card">
        <h3>Open an incident by hand</h3>
        <div className="form-row">
          <input placeholder="Title" value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} />
          <input placeholder="Service" value={form.service} onChange={(e) => setForm({ ...form, service: e.target.value })} />
          <select value={form.severity} onChange={(e) => setForm({ ...form, severity: e.target.value })}>
            {['SEV1', 'SEV2', 'SEV3', 'SEV4'].map((s) => <option key={s}>{s}</option>)}
          </select>
        </div>
        <textarea placeholder="What is happening? Error codes help: ERR-1042, U30 …" value={form.summary}
          onChange={(e) => setForm({ ...form, summary: e.target.value })} />
        <button className="primary" disabled={!form.title.trim()} onClick={create}>Open incident</button>
      </div>
    </div>
  );
}

/** One incident: status, timeline, similar incidents, copilot briefing, postmortem draft. */
export function IncidentDetailPage() {
  const { id } = useParams();
  const [incident, error, reload] = useLoad<Incident>(() => api.get(`/api/v1/incidents/${id}`), [id]);
  const [timeline, , reloadTimeline] = useLoad<IncidentEvent[]>(() => api.get(`/api/v1/incidents/${id}/timeline`), [id]);
  const [similar, similarError] = useLoad<Similar>(() => api.get(`/api/v1/incidents/${id}/similar?limit=5`), [id]);
  const [briefing, , reloadBriefing] = useLoad<Briefing | null>(
    () => api.get<Briefing>(`/api/v1/incidents/${id}/briefing`).catch(() => null), [id]);
  const [draft, setDraft] = useState<PostmortemDraft | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [actionError, setActionError] = useState<unknown>(null);
  const [note, setNote] = useState('');
  const [preview, setPreview] = useState<{ chunkId: string | null; title?: string } | null>(null);

  async function run(label: string, work: () => Promise<unknown>) {
    setBusy(label);
    setActionError(null);
    try { await work(); } catch (e) { setActionError(e); } finally { setBusy(null); }
  }
  const setStatus = (status: string) => run(status, async () => {
    const extra = status === 'RESOLVED'
      ? { rootCause: window.prompt('Root cause (for similar-incident search later):') ?? undefined,
          resolution: window.prompt('What fixed it?') ?? undefined }
      : {};
    await api.patch(`/api/v1/incidents/${id}`, { status, ...extra });
    reload(); reloadTimeline();
  });

  if (error) return <div className="page"><ErrorBox error={error} /></div>;
  if (!incident) return <div className="page muted">Loading…</div>;
  return (
    <div className="page incident">
      <h2><Badge tone={severityTone(incident.severity)}>{incident.severity}</Badge> {incident.title}</h2>
      <div className="meta">
        <Badge tone={statusTone(incident.status)}>{incident.status}</Badge>
        <span>service <strong>{incident.service}</strong></span>
        {incident.alertName && <span>alert <code>{incident.alertName}</code></span>}
        <span>started {formatDate(incident.startedAt)}</span>
        {incident.resolvedAt && <span>resolved {formatDate(incident.resolvedAt)}</span>}
        {incident.errorSignatures.map((s) => <code key={s}>{s}</code>)}
      </div>
      {incident.summary && <p>{incident.summary}</p>}
      <div className="form-row">
        {['ACKNOWLEDGED', 'MITIGATED', 'RESOLVED'].filter((s) => s !== incident.status).map((s) => (
          <button key={s} disabled={!!busy} onClick={() => setStatus(s)}>{s.toLowerCase()}</button>
        ))}
        <button className="primary" disabled={!!busy} onClick={() => run('briefing', async () => { await api.post(`/api/v1/incidents/${id}/briefing`); reloadBriefing(); reloadTimeline(); })}>
          {busy === 'briefing' ? 'Writing briefing…' : 'Copilot briefing'}</button>
        <button disabled={!!busy} onClick={() => run('draft', async () => { setDraft(await api.post(`/api/v1/incidents/${id}/postmortem-draft`)); reloadTimeline(); })}>
          {busy === 'draft' ? 'Drafting…' : 'Draft postmortem'}</button>
      </div>
      <ErrorBox error={actionError} />
      <div className="columns">
        <div>
          <div className="card">
            <h3>Copilot briefing</h3>
            {!briefing && <p className="muted">No briefing yet.</p>}
            {briefing && (
              <>
                <div className="muted small">{briefing.createdBy} · {formatDate(briefing.createdAt)} · {briefing.model ?? 'no LLM'} · {briefing.latencyMs} ms</div>
                {briefing.warnings.map((w, i) => <div key={i} className="warning">{w}</div>)}
                <Markdown text={briefing.content} onCite={(n) => {
                  const s = briefing.sources.find((x) => x.n === n);
                  if (s?.chunkId) setPreview({ chunkId: s.chunkId, title: s.title });
                }} />
                <ol className="citations">
                  {briefing.sources.map((s) => (
                    <li key={s.n}><Badge>{s.kind}</Badge> {s.chunkId
                      ? <button className="link" onClick={() => setPreview({ chunkId: s.chunkId, title: s.title })}>[{s.n}] {s.title}</button>
                      : s.incidentId ? <Link to={`/incidents/${s.incidentId}`}>[{s.n}] {s.title}</Link> : <span>[{s.n}] {s.title}</span>}</li>
                  ))}
                </ol>
              </>
            )}
          </div>
          {draft && (
            <div className="card">
              <h3>Postmortem draft</h3>
              <Markdown text={draft.content} />
              {draft.publishedDocumentId
                ? <div className="muted">Published to the knowledge base.</div>
                : <button onClick={() => run('publish', async () => setDraft(await api.post(`/api/v1/incidents/${id}/postmortem-draft?publish=true`)))}>
                    Publish to knowledge base</button>}
            </div>
          )}
        </div>
        <div>
          <div className="card">
            <h3>Similar incidents</h3>
            <ErrorBox error={similarError} />
            {similar?.incidents.map((s) => (
              <div key={s.incident.id} className="similar">
                <Link to={`/incidents/${s.incident.id}`}>{s.incident.title}</Link> <span className="muted">{formatDate(s.incident.startedAt)} · score {s.score}</span>
                <div className="small muted">{s.reasons.join(' · ')}</div>
                {s.incident.resolution && <div className="small">Fix: {s.incident.resolution}</div>}
              </div>
            ))}
            {similar && similar.incidents.length === 0 && <p className="muted">No similar past incidents.</p>}
            <h4>Related postmortems and reports</h4>
            {similar?.documents.map((d) => (
              <div key={d.chunkId}><button className="link" onClick={() => setPreview({ chunkId: d.chunkId, title: d.title })}>{d.title}</button> <Badge>{d.docType}</Badge></div>
            ))}
            {similar?.warnings.map((w, i) => <div key={i} className="warning">{w}</div>)}
          </div>
          <div className="card">
            <h3>Timeline</h3>
            <ul className="timeline">
              {(timeline ?? []).map((e) => <li key={e.id}><span className="muted">{formatDate(e.at)}</span> <Badge>{e.type}</Badge> {e.message} <span className="muted">({e.actor})</span></li>)}
            </ul>
            <div className="form-row">
              <input placeholder="Add a note" value={note} onChange={(e) => setNote(e.target.value)} />
              <button disabled={!note.trim()} onClick={() => run('note', async () => { await api.post(`/api/v1/incidents/${id}/notes`, { message: note }); setNote(''); reloadTimeline(); })}>Add</button>
            </div>
          </div>
        </div>
      </div>
      <CitationDrawer chunkId={preview?.chunkId ?? null} title={preview?.title} onClose={() => setPreview(null)} />
    </div>
  );
}

interface Trends {
  totals: { incidents: number; open: number; major: number; mttr_minutes: number | null };
  byMonth: { month: string; incidents: number; major: number; mttr_minutes: number | null }[];
  byService: { service: string; incidents: number; mttr_minutes: number | null }[];
  byRootCause: { category: string; incidents: number }[];
  topAlerts: { alert_name: string; incidents: number }[];
}

/** Day 23 + 29: trends as simple bars. */
export function TrendsPage() {
  const [days, setDays] = useState(365);
  const [trends, error] = useLoad<Trends>(() => api.get(`/api/v1/analytics/incidents/trends?days=${days}`), [days]);
  return (
    <div className="page">
      <h2>Incident trends <select value={days} onChange={(e) => setDays(Number(e.target.value))}>
        {[30, 90, 180, 365].map((d) => <option key={d} value={d}>last {d} days</option>)}</select></h2>
      <ErrorBox error={error} />
      {trends && (
        <>
          <div className="stats">
            <Stat label="Incidents" value={trends.totals.incidents} /><Stat label="Open" value={trends.totals.open} />
            <Stat label="SEV1/SEV2" value={trends.totals.major} /><Stat label="Mean time to resolve" value={trends.totals.mttr_minutes == null ? '-' : `${trends.totals.mttr_minutes} min`} />
          </div>
          <div className="columns">
            <Bars title="Per month" rows={trends.byMonth.map((m) => ({ label: m.month, value: m.incidents, note: m.mttr_minutes == null ? '' : `MTTR ${m.mttr_minutes} min` }))} />
            <Bars title="Per service" rows={trends.byService.map((s) => ({ label: s.service, value: s.incidents, note: s.mttr_minutes == null ? '' : `MTTR ${s.mttr_minutes} min` }))} />
            <Bars title="Root cause" rows={trends.byRootCause.map((r) => ({ label: r.category, value: r.incidents }))} />
            <Bars title="Noisiest alerts" rows={trends.topAlerts.map((a) => ({ label: a.alert_name, value: a.incidents }))} />
          </div>
        </>
      )}
    </div>
  );
}

export function Stat({ label, value }: { label: string; value: string | number }) {
  return <div className="stat"><div className="stat-value">{value}</div><div className="muted">{label}</div></div>;
}

export function Bars({ title, rows }: { title: string; rows: { label: string; value: number; note?: string }[] }) {
  const max = Math.max(1, ...rows.map((r) => Number(r.value)));
  return (
    <div className="card">
      <h3>{title}</h3>
      {rows.length === 0 && <p className="muted">No data.</p>}
      {rows.map((r) => (
        <div key={r.label} className="bar-row">
          <span className="bar-label">{r.label}</span>
          <span className="bar"><span style={{ width: `${(Number(r.value) / max) * 100}%` }} /></span>
          <span className="bar-value">{r.value}</span>{r.note && <span className="muted small"> {r.note}</span>}
        </div>
      ))}
    </div>
  );
}
