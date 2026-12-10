import { useState } from 'react';
import { api, formatDate } from '../api';
import { currentUser } from '../auth';
import { Badge, ErrorBox, statusTone, useLoad } from '../components/Common';
import type { Action, Tool } from '../types';

/** Days 25-26 + 29: the approval inbox, my actions, and the tools I may run. */
export function ApprovalsPage() {
  const [pending, pendingError, reloadPending] = useLoad<Action[]>(() => api.get('/api/v1/actions?status=PENDING_APPROVAL'));
  const [recent, , reloadRecent] = useLoad<Action[]>(() => api.get('/api/v1/actions?limit=30'));
  const [tools, toolsError] = useLoad<Tool[]>(() => api.get('/api/v1/tools'));
  const [error, setError] = useState<unknown>(null);
  const me = currentUser().username;

  async function act(path: string, body?: unknown) {
    setError(null);
    try {
      await api.post(path, body);
      reloadPending(); reloadRecent();
    } catch (e) {
      setError(e);
    }
  }

  return (
    <div className="page">
      <h2>Approvals</h2>
      <ErrorBox error={pendingError} /><ErrorBox error={error} />
      <div className="card">
        <h3>Waiting for approval</h3>
        {(pending ?? []).length === 0 && <p className="muted">Nothing to approve.</p>}
        {(pending ?? []).map((a) => (
          <div key={a.id} className="action-row">
            <div><code>{a.toolName}</code> <Badge tone="warn">tier {a.riskTier}</Badge> requested by <strong>{a.requestedBy}</strong> · {formatDate(a.createdAt)}
              {a.expiresAt && <span className="muted"> · expires {formatDate(a.expiresAt)}</span>}</div>
            <pre className="small">{JSON.stringify(a.arguments, null, 2)}</pre>
            {a.reason && <div className="muted small">Reason: {a.reason}</div>}
            {a.requestedBy === me
              ? <div className="muted small">Your own request: another approver must decide (four-eyes rule). <button className="small" onClick={() => act(`/api/v1/actions/${a.id}/reject`, { comment: 'cancelled' })}>Cancel</button></div>
              : <div className="form-row">
                  <button className="primary small" onClick={() => act(`/api/v1/actions/${a.id}/approve`, { comment: window.prompt('Comment (optional)') ?? '' })}>Approve and run</button>
                  <button className="danger small" onClick={() => act(`/api/v1/actions/${a.id}/reject`, { comment: window.prompt('Why rejected?') ?? '' })}>Reject</button>
                </div>}
          </div>
        ))}
      </div>
      <div className="card">
        <h3>Recent actions</h3>
        <table>
          <thead><tr><th>When</th><th>Tool</th><th>Status</th><th>Requested</th><th>Decided</th><th>Result</th><th /></tr></thead>
          <tbody>
            {(recent ?? []).map((a) => (
              <tr key={a.id}>
                <td>{formatDate(a.createdAt)}</td><td><code>{a.toolName}</code></td>
                <td><Badge tone={statusTone(a.status)}>{a.status}</Badge></td><td>{a.requestedBy}</td><td>{a.decidedBy ?? '-'}</td>
                <td className="small">{a.error ?? a.resultText ?? ''}</td>
                <td>{a.status === 'PENDING_CONFIRMATION' && a.requestedBy === me &&
                  <button className="small" onClick={() => act(`/api/v1/actions/${a.id}/confirm`)}>Confirm</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="card">
        <h3>Tools you may use</h3>
        <ErrorBox error={toolsError} />
        {(tools ?? []).map((t) => <ToolRunner key={t.name} tool={t} onDone={reloadRecent} />)}
      </div>
    </div>
  );
}

function ToolRunner({ tool, onDone }: { tool: Tool; onDone: () => void }) {
  const properties = (tool.inputSchema.properties ?? {}) as Record<string, { type?: string; description?: string }>;
  const [values, setValues] = useState<Record<string, string>>({});
  const [result, setResult] = useState<Action | null>(null);
  const [error, setError] = useState<unknown>(null);
  async function run() {
    setError(null);
    const args: Record<string, unknown> = {};
    for (const [name, spec] of Object.entries(properties)) {
      const v = values[name];
      if (v !== undefined && v !== '') args[name] = spec.type === 'integer' || spec.type === 'number' ? Number(v) : v;
    }
    try {
      setResult(await api.post<Action>('/api/v1/actions', { tool: tool.name, arguments: args, reason: 'Run from the web app' },
        { 'Idempotency-Key': crypto.randomUUID() }));
      onDone();
    } catch (e) {
      setError(e);
    }
  }
  return (
    <details className="tool">
      <summary><code>{tool.name}</code> <Badge tone={tool.riskTier === 0 ? 'good' : tool.riskTier === 1 ? 'warn' : 'bad'}>tier {tool.riskTier}</Badge> {tool.description}</summary>
      <div className="form-row">
        {Object.entries(properties).map(([name, spec]) => (
          <input key={name} placeholder={`${name}${spec.description ? `: ${spec.description}` : ''}`}
            value={values[name] ?? ''} onChange={(e) => setValues({ ...values, [name]: e.target.value })} />
        ))}
        <button onClick={run}>{tool.riskTier === 0 ? 'Run' : 'Request'}</button>
      </div>
      <ErrorBox error={error} />
      {result && <div className="small"><Badge tone={statusTone(result.status)}>{result.status}</Badge> {result.resultText ?? result.error ?? (result.riskTier > 0 ? 'Confirm it in "Recent actions".' : '')}</div>}
    </details>
  );
}
