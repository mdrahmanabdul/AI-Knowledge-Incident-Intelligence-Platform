import { Fragment, type ReactNode } from 'react';

/**
 * A small Markdown renderer for answers and briefings: headings, lists, code, bold, inline code, and citations [n]
 * as clickable chips. No HTML from the model is ever interpreted (everything is rendered as text nodes).
 */
export function Markdown({ text, onCite }: { text: string; onCite?: (n: number) => void }) {
  const blocks: ReactNode[] = [];
  const lines = text.replace(/\r/g, '').split('\n');
  let list: { ordered: boolean; items: string[] } | null = null;
  let code: string[] | null = null;
  let paragraph: string[] = [];

  const flushParagraph = () => {
    if (paragraph.length) blocks.push(<p key={blocks.length}>{inline(paragraph.join(' '), onCite)}</p>);
    paragraph = [];
  };
  const flushList = () => {
    if (list) {
      const items = list.items.map((item, i) => <li key={i}>{inline(item, onCite)}</li>);
      blocks.push(list.ordered ? <ol key={blocks.length}>{items}</ol> : <ul key={blocks.length}>{items}</ul>);
    }
    list = null;
  };

  for (const line of lines) {
    if (code) {
      if (line.startsWith('```')) {
        blocks.push(<pre key={blocks.length}><code>{code.join('\n')}</code></pre>);
        code = null;
      } else {
        code.push(line);
      }
      continue;
    }
    if (line.startsWith('```')) { flushParagraph(); flushList(); code = []; continue; }
    const heading = /^(#{1,4})\s+(.*)$/.exec(line);
    const bullet = /^\s*[-*]\s+(.*)$/.exec(line);
    const numbered = /^\s*\d+[.)]\s+(.*)$/.exec(line);
    if (heading) {
      flushParagraph(); flushList();
      const level = Math.min(heading[1].length + 2, 6);
      const Tag = `h${level}` as 'h3' | 'h4' | 'h5' | 'h6';
      blocks.push(<Tag key={blocks.length}>{inline(heading[2], onCite)}</Tag>);
    } else if (bullet || numbered) {
      flushParagraph();
      const ordered = !!numbered;
      if (!list || list.ordered !== ordered) { flushList(); list = { ordered, items: [] }; }
      list.items.push((bullet ?? numbered)![1]);
    } else if (line.trim() === '') {
      flushParagraph(); flushList();
    } else {
      flushList();
      paragraph.push(line.trim());
    }
  }
  flushParagraph(); flushList();
  if (code) blocks.push(<pre key={blocks.length}><code>{(code as string[]).join('\n')}</code></pre>);
  return <div className="markdown">{blocks}</div>;
}

function inline(text: string, onCite?: (n: number) => void): ReactNode[] {
  const parts: ReactNode[] = [];
  const pattern = /(\[\d{1,2}(?:\s*,\s*\d{1,2})*\])|(\*\*[^*]+\*\*)|(`[^`]+`)/g;
  let last = 0;
  let match: RegExpExecArray | null;
  while ((match = pattern.exec(text))) {
    if (match.index > last) parts.push(text.slice(last, match.index));
    if (match[1]) {
      match[1].slice(1, -1).split(',').map((n) => Number(n.trim())).forEach((n) =>
        parts.push(<button key={parts.length} className="cite" onClick={() => onCite?.(n)} title={`Source ${n}`}>{n}</button>));
    } else if (match[2]) {
      parts.push(<strong key={parts.length}>{match[2].slice(2, -2)}</strong>);
    } else if (match[3]) {
      parts.push(<code key={parts.length}>{match[3].slice(1, -1)}</code>);
    }
    last = match.index + match[0].length;
  }
  if (last < text.length) parts.push(text.slice(last));
  return parts.map((p, i) => <Fragment key={i}>{p}</Fragment>);
}
