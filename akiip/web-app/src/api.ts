import { token } from './auth';

/** An RFC 9457 problem returned by any AKIIP service. */
export class ApiError extends Error {
  constructor(public status: number, public type: string, detail: string) {
    super(detail);
  }
}

async function request<T>(method: string, path: string, body?: unknown, extraHeaders: Record<string, string> = {}): Promise<T> {
  const headers: Record<string, string> = { Authorization: `Bearer ${await token()}`, Accept: 'application/json', ...extraHeaders };
  let payload: BodyInit | undefined;
  if (body instanceof FormData) {
    payload = body;
  } else if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  const response = await fetch(path, { method, headers, body: payload });
  const text = await response.text();
  const json = text ? JSON.parse(text) : null;
  if (!response.ok) {
    throw new ApiError(response.status, String(json?.type ?? 'error'), String(json?.detail ?? json?.title ?? response.statusText));
  }
  return json as T;
}

export const api = {
  get: <T>(path: string) => request<T>('GET', path),
  post: <T>(path: string, body?: unknown, headers?: Record<string, string>) => request<T>('POST', path, body ?? {}, headers),
  patch: <T>(path: string, body: unknown) => request<T>('PATCH', path, body),
  put: <T>(path: string, body: unknown) => request<T>('PUT', path, body),
  del: <T>(path: string) => request<T>('DELETE', path),
};

/**
 * POST with Accept: text/event-stream (Day 16). EventSource can't POST or send an Authorization header, so the
 * stream is read with fetch and parsed here: "event: name" + "data: json" lines, an empty line ends an event.
 */
export async function postStream(path: string, body: unknown, onEvent: (event: string, data: any) => void): Promise<void> {
  const response = await fetch(path, {
    method: 'POST',
    headers: { Authorization: `Bearer ${await token()}`, Accept: 'text/event-stream', 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  if (!response.ok || !response.body) {
    const json = await response.json().catch(() => null);
    throw new ApiError(response.status, String(json?.type ?? 'error'), String(json?.detail ?? response.statusText));
  }
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = '';
  let event = 'message';
  let data = '';
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += value;
    let newline: number;
    while ((newline = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, newline).replace(/\r$/, '');
      buffer = buffer.slice(newline + 1);
      if (line === '') {
        if (data) onEvent(event, JSON.parse(data));
        event = 'message';
        data = '';
      } else if (line.startsWith('event:')) {
        event = line.slice(6).trim();
      } else if (line.startsWith('data:')) {
        data += line.slice(5).trimStart();
      }
    }
  }
}

export const formatDate = (iso: string | null | undefined) =>
  iso ? new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' }) : '-';
