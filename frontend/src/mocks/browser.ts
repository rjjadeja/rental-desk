import { delay, http } from 'msw';
import { setupWorker } from 'msw/browser';
import { createMockBackend } from './handlers';
import { seedDemoShop } from './seed';

/** `?asleep` in the address keeps the server unreachable for a while, like a cold start. */
const asleepUntil = new URLSearchParams(location.search).has('asleep') ? Date.now() + 15_000 : 0;

const wakeUp = http.all('*/*', async ({ request }) => {
  const { pathname } = new URL(request.url);
  if (pathname !== '/health' && !pathname.startsWith('/api/')) return undefined;
  if (Date.now() < asleepUntil) return new Response('Bad gateway', { status: 502 });
  await delay(150);
  return undefined;
});

export async function startMocks(): Promise<void> {
  const backend = createMockBackend(seedDemoShop());
  await setupWorker(wakeUp, ...backend.handlers).start({
    onUnhandledFrame: 'bypass',
    quiet: true,
  });
}
