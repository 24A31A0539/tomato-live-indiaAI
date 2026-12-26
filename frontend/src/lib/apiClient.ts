import type { ApiErrorBody } from '../types/api';

const TOKEN_STORAGE_KEY = 'tomato_live_access_token';

export function getStoredToken(): string | null {
  try {
    return window.sessionStorage.getItem(TOKEN_STORAGE_KEY);
  } catch {
    return null;
  }
}

export function setStoredToken(token: string): void {
  try {
    window.sessionStorage.setItem(TOKEN_STORAGE_KEY, token);
  } catch {
    // Ignore storage quota/privacy mode failures
  }
}

export function clearStoredToken(): void {
  try {
    window.sessionStorage.removeItem(TOKEN_STORAGE_KEY);
  } catch {
    // Ignore
  }
}

export class ApiClientError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details?: Record<string, string>;

  constructor(status: number, code: string, message: string, details?: Record<string, string>) {
    super(message);
    this.name = 'ApiClientError';
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

let unauthorizedHandler: (() => void) | null = null;

export function registerUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedHandler = handler;
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  auth?: boolean;
  headers?: Record<string, string>;
  signal?: AbortSignal;
}

export interface ApiResponseWithMeta<T> {
  data: T;
  status: number;
  headers: Headers;
}

/**
 * Same-origin API request returning both parsed body and HTTP response metadata/headers.
 */
export async function apiRequestWithMeta<T>(
  path: string,
  options: RequestOptions = {}
): Promise<ApiResponseWithMeta<T>> {
  const { method = 'GET', body, auth = false, headers: customHeaders, signal } = options;
  const headers: Record<string, string> = {
    Accept: 'application/json',
    ...customHeaders,
  };

  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }

  let attachedToken = false;
  if (auth) {
    const token = getStoredToken();
    if (token) {
      headers.Authorization = `Bearer ${token}`;
      attachedToken = true;
    }
  }

  let response: Response;
  try {
    response = await fetch(path, {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal,
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw err;
    }
    throw new ApiClientError(
      0,
      'NETWORK_ERROR',
      'Unable to reach Tomato Live right now. Please check your connection and try again.'
    );
  }

  if (response.ok) {
    if (response.status === 204) {
      return { data: undefined as T, status: response.status, headers: response.headers };
    }
    const text = await response.text();
    const data = (text ? JSON.parse(text) : undefined) as T;
    return { data, status: response.status, headers: response.headers };
  }

  let errorBody: Partial<ApiErrorBody> = {};
  let hasStructuredJson = false;
  try {
    const parsed = (await response.json()) as Partial<ApiErrorBody> | null;
    if (parsed && typeof parsed === 'object' && (typeof parsed.code === 'string' || typeof parsed.message === 'string')) {
      errorBody = parsed;
      hasStructuredJson = true;
    }
  } catch {
    // Non-JSON error response (e.g., Vite proxy 500 on ECONNREFUSED or NGINX 502/504)
  }

  if (response.status === 401 && attachedToken) {
    clearStoredToken();
    unauthorizedHandler?.();
  }

  if (!hasStructuredJson && response.status >= 500) {
    throw new ApiClientError(
      response.status,
      'SERVER_UNAVAILABLE',
      'The service is temporarily unavailable right now. Please make sure the server is running and try again shortly.'
    );
  }

  throw new ApiClientError(
    response.status,
    errorBody.code ?? `HTTP_${response.status}`,
    errorBody.message ?? fallbackMessageForStatus(response.status),
    errorBody.details
  );
}

/**
 * Same-origin API client targeting `/api/...` (proxied to NGINX/Spring Boot in dev via Vite).
 */
export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const result = await apiRequestWithMeta<T>(path, options);
  return result.data;
}

function fallbackMessageForStatus(status: number): string {
  if (status === 401) return 'Please sign in to continue.';
  if (status === 403) return 'You do not have permission to perform this action.';
  if (status === 404) return 'The requested resource could not be found.';
  if (status === 429) return 'Too many requests. Please wait a moment and try again.';
  if (status >= 500) return 'Something went wrong on our side. Please try again shortly.';
  return 'Request could not be completed.';
}
