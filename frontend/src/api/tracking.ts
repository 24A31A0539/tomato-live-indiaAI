import {
  ApiClientError,
  clearStoredToken,
  getStoredToken,
} from '../lib/apiClient';
import type {
  TrackingLocationPayload,
  TrackingRiderAssignedPayload,
  TrackingRiderOfflinePayload,
  TrackingSnapshotPayload,
  TrackingStatusPayload,
} from '../types/api';

export type TrackingEventName =
  | 'snapshot'
  | 'status'
  | 'rider_assigned'
  | 'location'
  | 'rider_offline';

export type ParsedTrackingEvent =
  | { event: 'snapshot'; id: string | null; data: TrackingSnapshotPayload }
  | { event: 'status'; id: string | null; data: TrackingStatusPayload }
  | { event: 'rider_assigned'; id: string | null; data: TrackingRiderAssignedPayload }
  | { event: 'location'; id: null; data: TrackingLocationPayload }
  | { event: 'rider_offline'; id: string | null; data: TrackingRiderOfflinePayload };

export interface StreamFrame {
  event: string;
  id: string | null;
  data: string;
}

/**
 * Incremental SSE line parser supporting multi-line `data:`, `event:`, `id:`,
 * comment heartbeats (`:heartbeat`), and both `\r\n` and `\n` delimiters.
 */
export class SseParser {
  private buffer = '';
  private currentEvent = 'message';
  private currentId: string | null = null;
  private dataLines: string[] = [];

  feed(chunk: string): StreamFrame[] {
    this.buffer += chunk;
    const frames: StreamFrame[] = [];

    let lineEnd = this.buffer.indexOf('\n');
    while (lineEnd !== -1) {
      let line = this.buffer.slice(0, lineEnd);
      this.buffer = this.buffer.slice(lineEnd + 1);
      if (line.endsWith('\r')) {
        line = line.slice(0, -1);
      }

      if (line === '') {
        if (this.dataLines.length > 0) {
          frames.push({
            event: this.currentEvent,
            id: this.currentId,
            data: this.dataLines.join('\n'),
          });
        }
        this.currentEvent = 'message';
        this.currentId = null;
        this.dataLines = [];
      } else if (line.startsWith(':')) {
        // SSE comment (e.g. `:heartbeat`) — ignore safely
      } else {
        const colon = line.indexOf(':');
        const field = colon === -1 ? line : line.slice(0, colon);
        let value = colon === -1 ? '' : line.slice(colon + 1);
        if (value.startsWith(' ')) {
          value = value.slice(1);
        }
        if (field === 'event') {
          this.currentEvent = value;
        } else if (field === 'id') {
          // Reject null bytes per SSE spec
          if (!value.includes('\0')) {
            this.currentId = value.trim() || null;
          }
        } else if (field === 'data') {
          this.dataLines.push(value);
        }
      }

      lineEnd = this.buffer.indexOf('\n');
    }

    return frames;
  }
}

export function parseTrackingFrame(frame: StreamFrame): ParsedTrackingEvent | null {
  let json: unknown;
  try {
    json = JSON.parse(frame.data);
  } catch {
    return null;
  }

  switch (frame.event) {
    case 'snapshot':
      return { event: 'snapshot', id: frame.id, data: json as TrackingSnapshotPayload };
    case 'status':
      return { event: 'status', id: frame.id, data: json as TrackingStatusPayload };
    case 'rider_assigned':
      return { event: 'rider_assigned', id: frame.id, data: json as TrackingRiderAssignedPayload };
    case 'location':
      // Location frames never update Last-Event-ID
      return { event: 'location', id: null, data: json as TrackingLocationPayload };
    case 'rider_offline':
      return { event: 'rider_offline', id: frame.id, data: json as TrackingRiderOfflinePayload };
    default:
      return null;
  }
}

export interface ConnectTrackingOptions {
  orderId: string;
  lastEventId: string | null;
  signal: AbortSignal;
  onOpen?: () => void;
  onHeartbeat?: () => void;
  onEvent: (event: ParsedTrackingEvent) => void;
  onUnauthorized?: () => void;
}

/**
 * Opens an authenticated SSE connection using fetch + ReadableStream so
 * `Authorization: Bearer` and `Last-Event-ID` headers are transmitted safely.
 * Resolves cleanly when the server ends the stream or `signal` is aborted;
 * throws ApiClientError for non-2xx HTTP statuses (401/403/404/5xx).
 */
export async function connectOrderTrackingStream({
  orderId,
  lastEventId,
  signal,
  onOpen,
  onHeartbeat,
  onEvent,
  onUnauthorized,
}: ConnectTrackingOptions): Promise<void> {
  const token = getStoredToken();
  const headers: Record<string, string> = {
    Accept: 'text/event-stream',
    'Cache-Control': 'no-cache',
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  if (lastEventId) {
    headers['Last-Event-ID'] = lastEventId;
  }

  const response = await fetch(`/api/orders/${encodeURIComponent(orderId)}/track`, {
    method: 'GET',
    headers,
    signal,
    cache: 'no-store',
  });

  if (!response.ok) {
    let code = `HTTP_${response.status}`;
    let message = 'Unable to connect to live order updates.';
    try {
      const body = (await response.json()) as { code?: string; message?: string };
      if (body.code) code = body.code;
      if (body.message) message = body.message;
    } catch {
      if (response.status === 401) message = 'Please sign in again to continue tracking.';
      if (response.status === 403) message = 'You do not have permission to track this order.';
      if (response.status === 404) message = 'Order not found.';
    }

    if (response.status === 401 && token) {
      clearStoredToken();
      onUnauthorized?.();
    }
    throw new ApiClientError(response.status, code, message);
  }

  if (!response.body) {
    throw new ApiClientError(0, 'STREAM_UNSUPPORTED', 'Live updates are not supported in this browser.');
  }

  onOpen?.();

  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  const parser = new SseParser();

  try {
    while (!signal.aborted) {
      const { value, done } = await reader.read();
      if (done) break;
      const text = decoder.decode(value, { stream: true });
      if (text.includes(':heartbeat')) {
        onHeartbeat?.();
      }
      const frames = parser.feed(text);
      for (const frame of frames) {
        const parsed = parseTrackingFrame(frame);
        if (parsed) {
          onEvent(parsed);
        }
      }
    }
  } finally {
    try {
      await reader.cancel();
    } catch {
      // Ignore already-closed stream
    }
  }
}
