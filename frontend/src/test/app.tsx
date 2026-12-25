import { render } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router';
import { App, createQueryClient } from '../App';
import type { Role } from '../api/types';
import { createMockBackend } from '../mocks/handlers';
import { seedDemoShop } from '../mocks/seed';
import type { BookingRecord } from '../mocks/shop';
import { server } from './server';

function Address() {
  const { pathname, search } = useLocation();
  return <output data-testid="address">{pathname + search}</output>;
}

/** The whole application at one address, against a fresh demo shop. */
export function openApp(path: string, role: Role | null = 'OWNER') {
  const backend = createMockBackend(seedDemoShop());
  server.use(...backend.handlers);
  if (role) localStorage.setItem('rental-desk.refresh-token', backend.signIn(role));
  const user = userEvent.setup();
  render(
    <MemoryRouter initialEntries={[path]}>
      <App queryClient={createQueryClient()} />
      <Address />
    </MemoryRouter>,
  );
  return { ...backend, user };
}

export function bookingWhere(
  bookings: BookingRecord[],
  test: (booking: BookingRecord) => boolean,
): BookingRecord {
  const booking = bookings.find(test);
  if (!booking) throw new Error('The demo shop has no such booking');
  return booking;
}

/** Records the requests to one path, with their idempotency keys. */
export function watchRequests(method: string, path: RegExp) {
  const seen: { key: string | null; body: unknown }[] = [];
  server.events.on('request:start', async ({ request }) => {
    if (request.method !== method || !path.test(new URL(request.url).pathname)) return;
    const entry = { key: request.headers.get('Idempotency-Key'), body: null as unknown };
    seen.push(entry);
    entry.body = await request
      .clone()
      .json()
      .catch(() => null);
  });
  return seen;
}
