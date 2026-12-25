import createClient, { type FetchResponse } from 'openapi-fetch';
import { apiUrl } from './config';
import { hasCode } from './errors';
import type { paths } from './schema';
import {
  endSession,
  getAccessToken,
  hasStoredSession,
  refreshSession,
  send,
  toApiError,
} from './session';

const NO_TOKEN = /^\/(health$|api\/v1\/(auth|public)\/)/;

function isRepeatable(request: Request): boolean {
  return (
    request.method === 'GET' ||
    request.headers.has('Idempotency-Key') ||
    request.url.endsWith('/auth/login')
  );
}

function withToken(request: Request, token: string | null): Request {
  const copy = request.clone();
  if (token) copy.headers.set('Authorization', `Bearer ${token}`);
  return copy;
}

/**
 * Adds the access token and renews it once when it has expired. The repeated request is the
 * same one, with the same idempotency key.
 */
async function authorisedFetch(request: Request): Promise<Response> {
  const repeatable = isRepeatable(request);
  if (NO_TOKEN.test(new URL(request.url).pathname)) return send(request, repeatable);

  const token = getAccessToken() ?? (hasStoredSession() ? await refreshSession() : null);
  const response = await send(withToken(request, token), repeatable);
  if (response.status !== 401) return response;

  const error = await toApiError(response.clone());
  if (!hasCode(error, 'TOKEN_EXPIRED', 'UNAUTHENTICATED')) return response;
  if (!hasStoredSession()) {
    if (getAccessToken()) endSession();
    return response;
  }
  const current = getAccessToken();
  const renewed = current !== null && current !== token ? current : await refreshSession();
  return send(withToken(request, renewed), repeatable);
}

export const client = createClient<paths>({ baseUrl: apiUrl(), fetch: authorisedFetch });

/** Gives the body of a successful answer and throws an ApiError for any other. */
export async function unwrap<
  T extends Record<string | number, unknown>,
  O,
  M extends `${string}/${string}`,
>(call: Promise<FetchResponse<T, O, M>>): Promise<NonNullable<FetchResponse<T, O, M>['data']>> {
  const { data, error, response } = await call;
  if (!response.ok) {
    throw await toApiError(Response.json(error, { headers: response.headers }));
  }
  return data as NonNullable<FetchResponse<T, O, M>['data']>;
}
