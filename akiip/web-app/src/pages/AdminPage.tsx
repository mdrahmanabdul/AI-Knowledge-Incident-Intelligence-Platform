import { useState } from 'react';
import { api, formatDate } from '../api';
import { Badge, ErrorBox, useLoad } from '../components/Common';
import type { Tool } from '../types';
import { Bars, Stat } from './IncidentsPage';

type Row = Record<string, any>;

/** Day 26 + 29: usage and cost, quality, knowledge gaps, feedback, prompts, tools, audit (platform admins). */
export function AdminPage() {
  const [tab, setTab] = useState('usage');
  const tabs = ['usage', 'quality', 'gaps', 'feedback', 'prompts', 'tools', 'audit'];
  return (
    <div className="page">
      <h2>Admin</h2>
      <div className="tabs">{tabs.map((t) => <button key={t} className={tab === t ? 'active' : ''} onClick={() => setTab(t)}>{t}</button>)}</div>
      {tab === 'usage' && <Usage />}
      {tab === 'quality' && <Quality />}
      {tab === 'gaps' && <Gaps />}
      {tab === 'feedback' && <FeedbackList />}
      {tab === 'prompts' && <Prompts />}
      {tab === 'tools' && <ToolSettings />}
      {tab === 'audit' && <Audit />}
    </div>
  );
}

function Usage() {
  const [u, error] = useLoad<Row>(() => api.get('/api/v1/admin/usage?days=30'));
  if (!u) return <ErrorBox error={error} />;
  return (
    <>
      <div className="stats">
        <Stat label="LLM requests (30 days)" value={u.totals.requests} />
        <Stat label="Tokens" value={Number(u.totals.prompt_tokens) + Number(u.totals.completion_tokens)} />
        <Stat label="Cache hits" value={u.totals.cache_hits} /><Stat label="Errors" value={u.totals.errors} />
        <Stat label="p95 latency" value={`${u.totals.p95_latency_ms ?? '-'} ms`} /><Stat label="Estimated cost" value={`$${u.estimatedCostUsd}`} />
      </div>
      <div className="columns">
        <Bars title="Tokens per day" rows={u.byDay.map((d: Row) => ({ label: d.day, value: Number(d.tokens) }))} />
        <Bars title="Tokens per purpose" rows={u.byPurpose.map((d: Row) => ({ label: d.purpose, value: Number(d.tokens), note: `${d.avg_latency_ms} ms avg` }))} />
        <Bars title="Top users" rows={u.topUsers.map((d: Row) => ({ label: d.user_subject, value: Number(d.tokens) }))} />
      </div>
    </>
  );
}

function Quality() {
  const [q, error] = useLoad<Row>(() => api.get('/api/v1/admin/quality?days=30'));
  if (!q) return <ErrorBox error={error} />;
  return (
    <>
      <div className="stats">
        <Stat label="Answers" value={q.answers.answers} />
        <Stat label="Abstain rate" value={`${Math.round(Number(q.answers.abstain_rate ?? 0) * 100)}%`} />
        <Stat label="Mean groundedness" value={q.answers.avg_groundedness ?? '-'} />
        <Stat label="Feedback up / down" value={`${q.feedback.up} / ${q.feedback.down}`} />
        <Stat label="Searches" value={q.search.searches} /><Stat label="Search p95" value={`${q.search.p95_latency_ms ?? '-'} ms`} />
      </div>
      <div className="columns">
        <Bars title="Confidence" rows={q.byConfidence.map((r: Row) => ({ label: r.confidence ?? '-', value: Number(r.answers) }))} />
        <Bars title="Why it abstained" rows={q.abstainReasons.map((r: Row) => ({ label: r.reason, value: Number(r.answers) }))} />
        <Bars title="Feedback reasons" rows={q.feedbackReasons.map((r: Row) => ({ label: r.reason, value: Number(r.times) }))} />
      </div>
    </>
  );
}

function Gaps() {
  const [g, error] = useLoad<Row>(() => api.get('/api/v1/admin/knowledge-gaps?days=30'));
  if (!g) return <ErrorBox error={error} />;
  return (
    <div className="card">
      <h3>Questions the knowledge base could not answer: document these next</h3>
      <table><thead><tr><th>Times</th><th>Question</th><th>Best score</th><th>Last asked</th></tr></thead>
        <tbody>{g.unanswered.map((r: Row, i: number) => <tr key={i}><td>{r.times}</td><td>{r.example}</td><td>{r.best_score ?? '-'}</td><td>{formatDate(r.last_asked)}</td></tr>)}</tbody></table>
      <h3>Answers users disliked</h3>
      <table><thead><tr><th>Question</th><th>Reasons</th><th>Comment</th></tr></thead>
        <tbody>{g.disliked.map((r: Row, i: number) => <tr key={i}><td>{r.question}</td><td>{r.reasons ?? ''}</td><td>{r.comment}</td></tr>)}</tbody></table>
    </div>
  );
}

function FeedbackList() {
  const [rows, error] = useLoad<Row[]>(() => api.get('/api/v1/admin/feedback?days=30'));
  return (
    <div className="card"><ErrorBox error={error} />
      <table><thead><tr><th>When</th><th>Rating</th><th>Question</th><th>Answer</th><th>Reasons</th></tr></thead>
        <tbody>{(rows ?? []).map((r, i) => (
          <tr key={i}><td>{formatDate(r.created_at)}</td><td><Badge tone={r.rating === 'UP' ? 'good' : 'bad'}>{r.rating}</Badge></td>
            <td>{r.question}</td><td className="small">{r.answer}</td><td>{r.reasons ?? ''} {r.comment}</td></tr>))}</tbody></table>
    </div>
  );
}

function Prompts() {
  const [rows, error, reload] = useLoad<Row[]>(() => api.get('/api/v1/admin/prompts'));
  const [content, setContent] = useState('');
  const [note, setNote] = useState('');
  const [saveError, setSaveError] = useState<unknown>(null);
  async function save() {
    setSaveError(null);
    try { await api.post('/api/v1/admin/prompts', { name: 'ANSWER_SYSTEM', content, note }); setContent(''); setNote(''); reload(); }
    catch (e) { setSaveError(e); }
  }
  return (
    <div className="card">
      <h3>Answer system prompt</h3>
      <p className="muted">Versions are kept; one is active. With none active the built-in prompt is used. Run the golden-set evaluation before activating a new version.</p>
      <ErrorBox error={error} />
      {(rows ?? []).map((p) => (
        <details key={p.id}><summary>v{p.version} {p.active && <Badge tone="good">active</Badge>} {p.note} <span className="muted">· {p.created_by} · {formatDate(p.created_at)}</span>
          {!p.active && <button className="small" onClick={async () => { await api.post(`/api/v1/admin/prompts/${p.id}/activate`); reload(); }}>Activate</button>}</summary>
          <pre>{p.content}</pre></details>
      ))}
      <button className="small" onClick={async () => { await api.post('/api/v1/admin/prompts/deactivate'); reload(); }}>Use the built-in prompt</button>
      <h4>New version</h4>
      <textarea rows={8} value={content} onChange={(e) => setContent(e.target.value)} placeholder="Must keep the [1] citation rule and the NOT_FOUND rule" />
      <input placeholder="Why this change?" value={note} onChange={(e) => setNote(e.target.value)} />
      <button className="primary" disabled={!content.trim()} onClick={save}>Save version</button>
      <ErrorBox error={saveError} />
    </div>
  );
}

function ToolSettings() {
  const [tools, error, reload] = useLoad<Tool[]>(() => api.get('/api/v1/tools/admin'));
  const [saveError, setSaveError] = useState<unknown>(null);
  async function patch(name: string, body: Partial<Tool>) {
    setSaveError(null);
    try { await api.patch(`/api/v1/tools/${name}`, body); reload(); } catch (e) { setSaveError(e); }
  }
  return (
    <div className="card"><ErrorBox error={error} /><ErrorBox error={saveError} />
      <button className="small" onClick={async () => { await api.post('/api/v1/tools/sync'); reload(); }}>Re-sync from MCP servers</button>
      <table><thead><tr><th>Tool</th><th>Enabled</th><th>Tier</th><th>Allowed groups</th><th>Approvers</th></tr></thead>
        <tbody>{(tools ?? []).map((t) => (
          <tr key={t.name}><td><code>{t.name}</code> {t.readOnly && <Badge tone="good">read-only</Badge>}</td>
            <td><input type="checkbox" checked={t.enabled} onChange={(e) => patch(t.name, { enabled: e.target.checked })} /></td>
            <td><select value={t.riskTier} onChange={(e) => patch(t.name, { riskTier: Number(e.target.value) })}>{[0, 1, 2].map((n) => <option key={n}>{n}</option>)}</select></td>
            <td><button className="link" onClick={() => { const v = window.prompt('Allowed groups (empty = everyone)', t.allowedGroups.join(',')); if (v !== null) patch(t.name, { allowedGroups: v.split(',').map((x) => x.trim()).filter(Boolean) }); }}>{t.allowedGroups.join(', ') || 'everyone'}</button></td>
            <td><button className="link" onClick={() => { const v = window.prompt('Approver groups', t.approverGroups.join(',')); if (v !== null) patch(t.name, { approverGroups: v.split(',').map((x) => x.trim()).filter(Boolean) }); }}>{t.approverGroups.join(', ') || '-'}</button></td></tr>))}</tbody></table>
    </div>
  );
}

function Audit() {
  const [rows, error] = useLoad<Row[]>(() => api.get('/api/v1/audit?limit=200'));
  const [verify, verifyError] = useLoad<Row>(() => api.get('/api/v1/audit/verify'));
  return (
    <div className="card"><ErrorBox error={error} /><ErrorBox error={verifyError} />
      {verify && (verify.intact ? <Badge tone="good">hash chain intact</Badge> : <Badge tone="bad">chain broken at event {verify.firstBrokenEventId}</Badge>)}
      <table><thead><tr><th>#</th><th>When</th><th>Actor</th><th>Event</th><th>Details</th></tr></thead>
        <tbody>{(rows ?? []).map((r) => <tr key={r.id}><td>{r.id}</td><td>{formatDate(r.at)}</td><td>{r.actor}</td><td>{r.type}</td><td className="small"><code>{JSON.stringify(r.details)}</code></td></tr>)}</tbody></table>
    </div>
  );
}
