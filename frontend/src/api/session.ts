import { answered, answerLimitMs, waitForServer, watchSlowRequest } from '../server/wake';
import { apiUrl } from './config';
import { ApiError, NetworkError } from './errors';
import type { ProblemDetail, Shop, TokenResponse, User } from './types';

/**
 * The access token lives in memory only. The refresh token is kept in local storage so that a
 * reload does not sign the person out; it works once and is replaced on every use.
 */
const STORAGE_KEY = 'rental-desk.refresh-token';
const LOCK_NAME = 'rental-desk.refresh';

export interface Session {
  user: User;
  shop: Shop;
}

export type SessionEvent =
  { type: 'signed-in'; session: Session } | { type: 'signed-out'; chosen: boolean };

let accessToken: string | null = null;
let refreshing: Promise<string> | null = null;
const listeners = new Set<(event: SessionEvent) => void>();

export function onSession(listener: (event: SessionEvent) => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

function publish(event: SessionEvent) {
  listeners.forEach((listener) => {
    listener(event);
  });
}

export function getAccessToken(): string | null {
  return accessToken;
}

export function readRefreshToken(): string | null {
  return localStorage.getItem(STORAGE_KEY);
}

export function hasStoredSession(): boolean {
  return readRefreshToken() !== null;
}

export function startSession(tokens: TokenResponse): void {
  accessToken = tokens.accessToken;
  localStorage.setItem(STORAGE_KEY, tokens.refreshToken);
  publish({ type: 'signed-in', session: { user: tokens.user, shop: tokens.shop } });
}

/** `chosen` is true when the person signed out, false when the session came to an end. */
export function endSession(chosen = false): void {
  accessToken = null;
  localStorage.removeItem(STORAGE_KEY);
  publish({ type: 'signed-out', chosen });
}

/** Signs this tab out when another tab did. */
export function watchOtherTabs(): () => void {
  const listener = (event: StorageEvent) => {
    if (event.key === STORAGE_KEY && event.newValue === null && accessToken) endSession(true);
  };
  window.addEventListener('storage', listener);
  return () => {
    window.removeEventListener('storage', listener);
  };
}

export async function toApiError(response: Response): Promise<ApiError | NetworkError> {
  const problem = (await response.json().catch(() => null)) as ProblemDetail | null;
  if (!problem?.code) return new NetworkError();
  const retryAfter = Number(response.headers.get('Retry-After'));
  return new ApiError(problem, retryAfter > 0 ? retryAfter : null);
}

function isProblem(response: Response): boolean {
  return response.headers.get('Content-Type')?.includes('application/problem+json') ?? false;
}

/** 502, 503 and 504 without a problem body come from the host while the server is starting. */
function isHostError(response: Response): boolean {
  return [502, 503, 504].includes(response.status) && !isProblem(response);
}

/**
 * Sends a request and sits out a sleeping server. Only requests that are safe to send twice
 * are repeated; for the others the person decides.
 */
export async function send(request: Request, repeatable: boolean): Promise<Response> {
  const attempt = async () => {
    const stopWatching = watchSlowRequest();
    try {
      // An answer can get lost on the way. Without a limit the request would wait for ever.
      const limit = AbortSignal.timeout(answerLimitMs());
      const response = await fetch(request.clone(), {
        signal: AbortSignal.any([request.signal, limit]),
      });
      if (isHostError(response)) return null;
      answered();
      return response;
    } catch {
      return null;
    } finally {
      stopWatching();
    }
  };

  const first = await attempt();
  if (first) return first;
  const awake = waitForServer();
  if (!repeatable || !(await awake)) throw new NetworkError();
  const second = await attempt();
  if (!second) throw new NetworkError();
  return second;
}

async function exchangeRefreshToken(): Promise<string> {
  const refreshToken = readRefreshToken();
  if (!refreshToken) {
    endSession();
    throw new NetworkError();
  }
  const response = await send(
    new Request(apiUrl('/api/v1/auth/refresh'), {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    }),
    true,
  );
  if (!response.ok) {
    const error = await toApiError(response);
    if (error instanceof ApiError && response.status === 401) endSession();
    throw error;
  }
  const tokens = (await response.json()) as TokenResponse;
  startSession(tokens);
  return tokens.accessToken;
}

async function exchangeUnderLock(): Promise<string> {
  if (!('locks' in navigator)) return exchangeRefreshToken();
  return await navigator.locks.request(LOCK_NAME, exchangeRefreshToken);
}

/**
 * Gets a new access token. Requests that expire together share one exchange, and the lock
 * keeps two tabs from spending the same refresh token.
 */
export function refreshSession(): Promise<string> {
  refreshing ??= exchangeUnderLock().finally(() => {
    refreshing = null;
  });
  return refreshing;
}
