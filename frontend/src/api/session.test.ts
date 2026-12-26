import { delay, http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createMockBackend, type MockBackend } from '../mocks/handlers';
import { seedDemoShop } from '../mocks/seed';
import { waitForServer } from '../server/wake';
import { server } from '../test/server';
import { client, unwrap } from './client';
import { apiUrl } from './config';
import { ApiError, NetworkError } from './errors';
import { endSession, hasStoredSession, onSession, refreshSession } from './session';

let backend: MockBackend;

const getShop = () => unwrap(client.GET('/api/v1/shop'));

function count(path: string) {
  const requests: Request[] = [];
  server.events.on('request:start', ({ request }) => {
    if (new URL(request.url).pathname === path) requests.push(request.clone());
  });
  return requests;
}

beforeEach(async () => {
  backend = createMockBackend(seedDemoShop());
  server.use(...backend.handlers);
  localStorage.setItem('rental-desk.refresh-token', backend.signIn('OWNER'));
  await refreshSession();
});

describe('access tokens', () => {
  it('renews an expired token once for requests that fail together', async () => {
    backend.expireAccessTokens();
    const refreshes = count('/api/v1/auth/refresh');
    const answers = await Promise.all([getShop(), getShop(), getShop()]);
    expect(answers.map((shop) => shop.slug)).toEqual(Array(3).fill('demo-rentals'));
    expect(refreshes).toHaveLength(1);
  });

  it('repeats the request with the same body and idempotency key', async () => {
    backend.expireAccessTokens();
    const payments = count('/api/v1/bookings');
    const customer = backend.db.customers[0];
    const item = backend.db.items.find((i) => i.name === 'Banquet Chair');
    const booking = await unwrap(
      client.POST('/api/v1/bookings', {
        params: { header: { 'Idempotency-Key': 'key-for-this-test' } },
        body: {
          customerId: customer?.id ?? '',
          startAt: new Date(Date.now() + 86_400_000).toISOString(),
          endAt: new Date(Date.now() + 2 * 86_400_000).toISOString(),
          lines: [{ itemId: item?.id ?? '', quantity: 2 }],
        },
      }),
    );
    expect(booking.status).toBe('HOLD');
    expect(payments.map((r) => r.headers.get('Idempotency-Key'))).toEqual([
      'key-for-this-test',
      'key-for-this-test',
    ]);
  });

  it('ends the session when the refresh token is refused', async () => {
    const events: string[] = [];
    const stop = onSession((event) => events.push(event.type));
    backend.revokeSessions();
    await expect(getShop()).rejects.toMatchObject({ code: 'REFRESH_TOKEN_INVALID' });
    stop();
    expect(events).toEqual(['signed-out']);
    expect(hasStoredSession()).toBe(false);
  });

  it('keeps the session when the server is only out of reach', async () => {
    backend.expireAccessTokens();
    server.use(
      http.post(apiUrl('/api/v1/auth/refresh'), () =>
        HttpResponse.json(
          {
            type: 'urn:rental-desk:problem:rate-limited',
            title: 'Too many requests',
            status: 429,
            detail: 'Too many requests',
            instance: '/api/v1/auth/refresh',
            code: 'RATE_LIMITED',
            traceId: 'test',
          },
          {
            status: 429,
            headers: { 'Content-Type': 'application/problem+json', 'Retry-After': '30' },
          },
        ),
      ),
    );
    await expect(getShop()).rejects.toMatchObject({ retryAfterSeconds: 30 });
    expect(hasStoredSession()).toBe(true);
  });

  it('does not renew anything after signing out', async () => {
    endSession(true);
    const refreshes = count('/api/v1/auth/refresh');
    await expect(getShop()).rejects.toBeInstanceOf(ApiError);
    expect(refreshes).toHaveLength(0);
  });
});

describe('a sleeping server', () => {
  const asleep = (times: number, path: string, method: 'get' | 'post' = 'get') =>
    server.use(
      ...Array.from({ length: times }, () =>
        http[method](apiUrl(path), () => new HttpResponse('Bad gateway', { status: 502 }), {
          once: true,
        }),
      ),
    );

  it('waits for the server and then repeats a read', async () => {
    asleep(1, '/api/v1/shop');
    await expect(getShop()).resolves.toMatchObject({ slug: 'demo-rentals' });
  });

  it('repeats a quote with the same key when its answer got lost', async () => {
    const timeout = AbortSignal.timeout.bind(AbortSignal);
    vi.spyOn(AbortSignal, 'timeout').mockImplementation(() => timeout(300));
    server.use(http.post(apiUrl('/api/v1/quotes'), () => delay('infinite'), { once: true }));
    const sent = count('/api/v1/quotes');
    const item = backend.db.items.find((i) => i.name === 'Banquet Chair');
    const booking = await unwrap(
      client.POST('/api/v1/quotes', {
        params: { header: { 'Idempotency-Key': 'key-of-the-quote' } },
        body: {
          customerId: backend.db.customers[0]?.id ?? '',
          startAt: new Date(Date.now() + 86_400_000).toISOString(),
          endAt: new Date(Date.now() + 2 * 86_400_000).toISOString(),
          lines: [{ itemId: item?.id ?? '', quantity: 2 }],
        },
      }),
    );
    expect(booking.status).toBe('QUOTE');
    expect(sent.map((r) => r.headers.get('Idempotency-Key'))).toEqual([
      'key-of-the-quote',
      'key-of-the-quote',
    ]);
  });

  it('asks for the health every 5 seconds until it answers', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    asleep(2, '/health');
    const checks = count('/health');
    const awake = waitForServer();
    await vi.advanceTimersByTimeAsync(4_000);
    await vi.waitFor(() => {
      expect(checks).toHaveLength(1);
    });
    await vi.advanceTimersByTimeAsync(12_000);
    await expect(awake).resolves.toBe(true);
    expect(checks).toHaveLength(3);
  });

  it('gives up after 5 minutes', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    server.use(http.get(apiUrl('/health'), () => new HttpResponse(null, { status: 503 })));
    const gaveUp = vi.fn();
    const awake = waitForServer().finally(gaveUp);
    await vi.advanceTimersByTimeAsync(200_000);
    expect(gaveUp).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(120_000);
    await expect(awake).resolves.toBe(false);
  });

  it('never sends a change twice by itself', async () => {
    const booking = backend.db.bookings.find((b) => b.status === 'QUOTE');
    const path = `/api/v1/quotes/${booking?.id ?? ''}/accept`;
    asleep(1, path, 'post');
    const sent = count(path);
    await expect(
      unwrap(
        client.POST('/api/v1/quotes/{quoteId}/accept', {
          params: { path: { quoteId: booking?.id ?? '' } },
        }),
      ),
    ).rejects.toBeInstanceOf(NetworkError);
    expect(sent).toHaveLength(1);
  });

  it('does not mistake a busy row for a sleeping server', async () => {
    const quoteId = backend.db.bookings.find((b) => b.status === 'QUOTE')?.id ?? '';
    const path = `/api/v1/quotes/${quoteId}/accept`;
    server.use(
      http.post(apiUrl(path), () =>
        HttpResponse.json(
          {
            type: 'urn:rental-desk:problem:lock-timeout',
            title: 'The booking is busy',
            status: 503,
            detail: 'Another change is in progress',
            instance: path,
            code: 'LOCK_TIMEOUT',
            traceId: 'test',
          },
          { status: 503, headers: { 'Content-Type': 'application/problem+json' } },
        ),
      ),
    );
    const checks = count('/health');
    await expect(
      unwrap(client.POST('/api/v1/quotes/{quoteId}/accept', { params: { path: { quoteId } } })),
    ).rejects.toMatchObject({ code: 'LOCK_TIMEOUT' });
    expect(checks).toHaveLength(0);
  });
});
