import { screen, waitFor, within } from '@testing-library/react';
import { getResponse, http, HttpResponse } from 'msw';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiUrl } from '../../api/config';
import { bookingWhere, openApp, watchRequests } from '../../test/app';
import { server } from '../../test/server';

/** Opens a booking of the demo shop. Ids are the same in every fresh shop. */
async function open(
  test: Parameters<typeof bookingWhere>[1],
  options: { role?: 'OWNER' | 'STAFF'; page?: string } = {},
) {
  const { seedDemoShop } = await import('../../mocks/seed');
  const { id, reference } = bookingWhere(seedDemoShop().bookings, test);
  const app = openApp(`/bookings/${id}${options.page ?? ''}`, options.role ?? 'OWNER');
  await screen.findByRole('heading', { level: 1, name: new RegExp(reference) });
  return { ...app, id, booking: () => app.db.booking(id) };
}

describe('booking', () => {
  it('confirms a hold with the advance', async () => {
    const { user, booking } = await open((b) => b.status === 'HOLD');
    await user.click(screen.getByRole('button', { name: 'Record advance' }));
    expect(screen.getByLabelText('Advance received')).toHaveValue('1875.00');
    await user.click(screen.getByRole('button', { name: 'Record and confirm' }));
    expect(await screen.findByText(/Take the deposit of/)).toBeVisible();
    expect(booking().status).toBe('CONFIRMED');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('explains an advance that is too low', async () => {
    const { user } = await open((b) => b.status === 'HOLD');
    await user.click(screen.getByRole('button', { name: 'Record advance' }));
    await user.clear(screen.getByLabelText('Advance received'));
    await user.type(screen.getByLabelText('Advance received'), '100');
    await user.click(screen.getByRole('button', { name: 'Record and confirm' }));
    expect(await screen.findByText(/between ₹1,875 and ₹7,500/)).toBeVisible();
  });

  it('records a payment once although its answer got lost', async () => {
    const { user, booking, handlers } = await open(
      (b) => b.status === 'CONFIRMED' && b.ledger.every((e) => e.type !== 'DEPOSIT_IN'),
    );
    const payments = watchRequests('POST', /\/payments$/);
    server.use(
      http.post(
        apiUrl('/api/v1/bookings/:id/payments'),
        async ({ request }) => {
          // The payment is saved, but the connection breaks on the way back.
          await getResponse(handlers, request.clone());
          return HttpResponse.error();
        },
        { once: true },
      ),
    );
    await user.click(screen.getByRole('button', { name: 'Take deposit' }));
    await user.click(screen.getByRole('button', { name: 'Record payment' }));
    expect(await screen.findByText('Ready to hand over')).toBeVisible();
    expect(payments).toHaveLength(2);
    expect(payments[0]?.key).toBe(payments[1]?.key);
    expect(booking().ledger.filter((e) => e.type === 'DEPOSIT_IN')).toHaveLength(1);
  });

  it('says which unit is still out, and hands over after the unit is changed', async () => {
    const { user, booking } = await open(
      (b) => b.status === 'CONFIRMED' && b.lines.some((l) => l.rate === '1200.00'),
    );
    const handOver = async () => {
      await user.click(screen.getByRole('button', { name: 'Hand over' }));
      const dialog = screen.getByRole('dialog');
      for (const box of within(dialog).getAllByRole('checkbox')) await user.click(box);
      await user.click(within(dialog).getByRole('button', { name: 'Hand over' }));
      return dialog;
    };
    const dialog = await handOver();
    expect(
      await within(dialog).findByText('Some of these items are still out with another customer.'),
    ).toBeVisible();
    expect(within(dialog).getByText('Standard Zoom Lens 24-70mm LENS-01')).toBeVisible();
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));

    await user.click(screen.getByRole('button', { name: /Change units/ }));
    await user.click(await screen.findByRole('radio', { name: /LENS-02/ }));
    await user.click(screen.getByRole('button', { name: 'Change units' }));
    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });
    await handOver();
    expect(await screen.findByText('With the customer.')).toBeVisible();
    expect(booking().status).toBe('HANDED_OVER');
  });

  it('offers to reload when someone else changed the booking', async () => {
    const { user, booking } = await open((b) => b.status === 'QUOTE');
    booking().version += 1;
    booking().notes = 'Written by a colleague';
    await user.click(screen.getByRole('button', { name: 'Add notes' }));
    await user.type(screen.getByLabelText('Notes'), 'Mine');
    await user.click(screen.getByRole('button', { name: 'Save notes' }));
    expect(
      await screen.findByText('Someone else changed this while you were editing.'),
    ).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Reload' }));
    expect(await screen.findByText('Written by a colleague')).toBeVisible();
  });

  it('shows only what the booking allows', async () => {
    await open((b) => b.status === 'CLOSED');
    expect(screen.queryByRole('button', { name: /Cancel|Hand over|Edit/ })).toBeNull();
  });
});

describe('return', () => {
  const late = (b: { status: string; lines: unknown[] }) =>
    b.status === 'HANDED_OVER' && b.lines.length === 2;
  const overdue = (b: Parameters<typeof late>[0] & { endAt: string }) =>
    late(b) && Date.parse(b.endAt) < Date.now();

  afterEach(() => {
    vi.useRealTimers();
  });

  it('takes items back, records damage and settles the deposit', async () => {
    // The late fee grows with every day, so the hour decides whether deposit is left over.
    vi.setSystemTime('2026-03-10T12:00:00+05:30');
    const { user, booking } = await open(overdue, { page: '/return' });
    expect(await screen.findByText(/days? late\. The fee is/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Take back all items' }));

    await user.click(await screen.findByRole('button', { name: 'Record damage' }));
    await user.type(screen.getByLabelText('What happened'), 'Cone is torn');
    await user.clear(screen.getByLabelText('Charge'));
    await user.type(screen.getByLabelText('Charge'), '1500');
    await user.click(screen.getByRole('button', { name: 'Save damage' }));
    expect(await screen.findByText('Cone is torn')).toBeVisible();

    await user.click(screen.getByRole('button', { name: 'Settle and close' }));
    expect(await screen.findByText(/went back to the customer/)).toBeVisible();
    expect(booking().status).toBe('CLOSED');
  });

  it('lets only an owner lower the late fee', async () => {
    await open(overdue, { page: '/return', role: 'STAFF' });
    expect(screen.getByText('Only an owner can lower the late fee.')).toBeVisible();
    expect(screen.queryByLabelText('Charge a lower late fee')).toBeNull();
  });
});
