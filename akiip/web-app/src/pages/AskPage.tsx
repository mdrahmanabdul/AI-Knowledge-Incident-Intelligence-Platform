import { useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { api, formatDate, postStream } from '../api';
import { Badge, CitationDrawer, ErrorBox, confidenceTone, statusTone, useLoad } from '../components/Common';
import { Markdown } from '../components/Markdown';
import type { ActionView, Answer, Citation, ConversationSummary, SourceView, StoredMessage } from '../types';

const DOC_TYPES = ['RUNBOOK', 'POSTMORTEM', 'INCIDENT_REPORT', 'API_SPEC', 'DESIGN_DOC', 'GUIDE', 'CHAT_THREAD', 'OTHER'];
const REASONS = ['WRONG', 'INCOMPLETE', 'OUTDATED', 'BAD_CITATION', 'NOT_RELEVANT', 'SHOULD_HAVE_ANSWERED', 'SHOULD_HAVE_ABSTAINED'];

interface Live { question: string; stage: string; text: string; sources: SourceView[]; actions: ActionView[]; answer?: Answer }

/** Days 15-16 + 28: conversations with streamed, cited answers, citation preview, tools and feedback. */
export function AskPage() {
  const { conversationId } = useParams();
  const navigate = useNavigate();
  const [conversations, , reloadList] = useLoad<ConversationSummary[]>(() => api.get('/api/v1/conversations?limit=50'));
  const [detail, detailError, reloadDetail] = useLoad<{ messages: StoredMessage[] } | null>(
    () => (conversationId ? api.get(`/api/v1/conversations/${conversationId}`) : Promise.resolve(null)), [conversationId]);
  const [question, setQuestion] = useState('');
  const [docType, setDocType] = useState('');
  const [allowTools, setAllowTools] = useState(false);
  const [live, setLive] = useState<Live | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [preview, setPreview] = useState<{ chunkId: string | null; title?: string } | null>(null);

  async function ask() {
    const content = question.trim();
    if (!content || live) return;
    setError(null);
    let id = conversationId;
    try {
      if (!id) {
        id = (await api.post<ConversationSummary>('/api/v1/conversations', {})).id;
        navigate(`/ask/${id}`, { replace: true });
      }
      setQuestion('');
      const state: Live = { question: content, stage: 'starting', text: '', sources: [], actions: [] };
      setLive({ ...state });
      await postStream(`/api/v1/conversations/${id}/messages`, { content, docTypes: docType ? [docType] : null, allowTools },
        (event, data) => {
          if (event === 'status') state.stage = data.stage;
          if (event === 'sources') state.sources = data;
          if (event === 'action') state.actions = [...state.actions, data];
          if (event === 'token') state.text += data.text;
          if (event === 'done') state.answer = data;
          if (event === 'error') setError(new Error(data.detail));
          setLive({ ...state });
        });
      reloadDetail();
      reloadList();
    } catch (e) {
      setError(e);
    } finally {
      setLive(null);
    }
  }

  const openCitation = (citations: (Citation | SourceView)[], n: number) => {
    const c = citations.find((x) => x.n === n);
    if (c) setPreview({ chunkId: c.chunkId, title: c.title });
  };

  return (
    <div className="ask">
      <aside className="sidebar">
        <button className="primary wide" onClick={() => navigate('/ask')}>+ New conversation</button>
        {(conversations ?? []).map((c) => (
          <button key={c.id} className={`conversation ${c.id === conversationId ? 'active' : ''}`} onClick={() => navigate(`/ask/${c.id}`)}>
            <span>{c.title}</span><small>{formatDate(c.updatedAt)}</small>
          </button>
        ))}
      </aside>
      <section className="thread">
        <ErrorBox error={detailError} />
        {!conversationId && !live && (
          <div className="empty">
            <h2>Ask the knowledge base</h2>
            <p>Answers come only from your runbooks, postmortems, API specs and guides, with numbered citations you can open.
              If nothing relevant exists, AKIIP says so instead of guessing.</p>
            <p className="muted">Try: "How do I fix UPI switch timeouts with ERR-1042?" or "What caused the March switch outage?"</p>
          </div>
        )}
        {(detail?.messages ?? []).map((m) => m.role === 'USER'
          ? <div key={m.id} className="bubble user">{m.content}</div>
          : <StoredAnswer key={m.id} message={m} onCite={(n) => openCitation(m.citations, n)} />)}
        {live && (
          <>
            <div className="bubble user">{live.question}</div>
            <div className="answer streaming">
              <div className="muted">{live.answer ? 'done' : `${live.stage}…`}</div>
              <Actions actions={live.actions} />
              <Markdown text={live.answer?.answer ?? live.text} onCite={(n) => openCitation(live.sources, n)} />
            </div>
          </>
        )}
        <ErrorBox error={error} />
        <div className="composer">
          <textarea value={question} placeholder="Ask about a runbook, an incident, an API…" rows={3}
            onChange={(e) => setQuestion(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); ask(); } }} />
          <div className="composer-bar">
            <select value={docType} onChange={(e) => setDocType(e.target.value)}>
              <option value="">All document types</option>
              {DOC_TYPES.map((t) => <option key={t} value={t}>{t}</option>)}
            </select>
            <label title="Allow live data (metrics, deploys, pods) and proposing actions you confirm">
              <input type="checkbox" checked={allowTools} onChange={(e) => setAllowTools(e.target.checked)} /> Use tools
            </label>
            <button className="primary" disabled={!question.trim() || !!live} onClick={ask}>{live ? 'Answering…' : 'Ask'}</button>
          </div>
        </div>
      </section>
      <CitationDrawer chunkId={preview?.chunkId ?? null} title={preview?.title} onClose={() => setPreview(null)} />
    </div>
  );
}

function StoredAnswer({ message, onCite }: { message: StoredMessage; onCite: (n: number) => void }) {
  return (
    <div className={`answer ${message.abstained ? 'abstained' : ''}`}>
      <div className="answer-head">
        <Badge tone={confidenceTone(message.confidence)}>{message.abstained ? 'No answer' : `${message.confidence} confidence`}</Badge>
        {!message.abstained && message.groundedness != null && <span className="muted">grounded {Math.round(message.groundedness * 100)}%</span>}
        <span className="muted">{formatDate(message.createdAt)}</span>
      </div>
      <Markdown text={message.content} onCite={onCite} />
      {message.citations.length > 0 && (
        <ol className="citations">
          {message.citations.map((c) => (
            <li key={c.n}>
              <button className="link" onClick={() => onCite(c.n)}>[{c.n}] {c.title}</button>
              {c.section && <span className="muted"> · {c.section}</span>}
              {c.versionNo != null && <span className="muted"> · v{c.versionNo}</span>}
              {c.verified ? <Badge tone="good">verified</Badge> : <Badge tone="warn">not verified</Badge>}
            </li>
          ))}
        </ol>
      )}
      {message.warnings.map((w, i) => <div key={i} className="warning">{w}</div>)}
      <FeedbackBar messageId={message.id} />
    </div>
  );
}

function Actions({ actions }: { actions: ActionView[] }) {
  const [state, setState] = useState<Record<string, string>>({});
  if (!actions.length) return null;
  async function confirm(id: string) {
    try {
      const done = await api.post<{ status: string }>(`/api/v1/actions/${id}/confirm`);
      setState((s) => ({ ...s, [id]: done.status }));
    } catch (e) {
      setState((s) => ({ ...s, [id]: `failed: ${String((e as Error).message)}` }));
    }
  }
  return (
    <div className="actions">
      {actions.map((a, i) => {
        const status = (a.actionId && state[a.actionId]) || a.status;
        return (
          <div key={i} className="action">
            <code>{a.tool}</code> <Badge tone={statusTone(status)}>{status}</Badge> <span className="muted">tier {a.riskTier}</span>
            {a.summary && <div className="muted small">{a.summary}</div>}
            {a.actionId && status === 'PENDING_CONFIRMATION' && (
              <button className="small" onClick={() => confirm(a.actionId!)}>Confirm {a.tool}</button>
            )}
          </div>
        );
      })}
    </div>
  );
}

function FeedbackBar({ messageId }: { messageId: string }) {
  const [sent, setSent] = useState<string | null>(null);
  const [open, setOpen] = useState(false);
  const [reasons, setReasons] = useState<string[]>([]);
  const [comment, setComment] = useState('');
  async function send(rating: 'UP' | 'DOWN', why: string[] = [], text = '') {
    await api.post(`/api/v1/messages/${messageId}/feedback`, { rating, reasons: rating === 'UP' ? ['HELPFUL'] : why, comment: text || null });
    setSent(rating);
    setOpen(false);
  }
  if (sent) return <div className="muted small">Thanks for the feedback ({sent === 'UP' ? 'helpful' : 'not helpful'}).</div>;
  return (
    <div className="feedback">
      <button className="small" onClick={() => send('UP')}>Helpful</button>
      <button className="small" onClick={() => setOpen(!open)}>Not helpful</button>
      {open && (
        <div className="feedback-form">
          {REASONS.map((r) => (
            <label key={r}><input type="checkbox" checked={reasons.includes(r)}
              onChange={(e) => setReasons(e.target.checked ? [...reasons, r] : reasons.filter((x) => x !== r))} /> {r.replace(/_/g, ' ').toLowerCase()}</label>
          ))}
          <input placeholder="What was wrong? (optional)" value={comment} onChange={(e) => setComment(e.target.value)} />
          <button className="small primary" onClick={() => send('DOWN', reasons, comment)}>Send</button>
        </div>
      )}
    </div>
  );
}
