import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { apiUrl } from '../../api/config';
import { addDays, today } from '../../lib/dates';
import { openApp, watchRequests } from '../../test/app';
import { server } from '../../test/server';

const MESSAGE = 'need 2 speakers and a mixer from 14th to 16th for a wedding, Rakesh 9800000099';

async function read(text: string) {
  const app = openApp('/enquiries/new');
  const quotes = watchRequests('POST', /\/quotes$/);
  await app.user.type(await screen.findByLabelText('Message from the customer'), text);
  await app.user.click(screen.getByRole('button', { name: 'Read the message' }));
  const form = await screen.findByRole('form', { name: 'Quote' });
  return { ...app, form, quotes };
}

describe('enquiry to quote', () => {
  it('creates the quote only when a person presses the button', async () => {
    const { user, form, quotes, db } = await read(MESSAGE);
    const before = db.bookings.length;
    expect(within(form).getByText('Powered Speaker 15 inch')).toBeVisible();
    expect(within(form).getByText('Audio Mixer 10 Channel')).toBeVisible();
    expect(within(form).getByText('₹6,600')).toBeVisible();
    expect(within(form).getByLabelText('Name')).toHaveValue('Rakesh');
    expect(quotes).toHaveLength(0);
    expect(db.bookings).toHaveLength(before);

    await user.click(within(form).getByRole('button', { name: 'Create quote' }));
    expect(await screen.findByText('Waiting for the customer.')).toBeVisible();
    expect(db.bookings).toHaveLength(before + 1);
    expect(db.bookings.at(-1)).toMatchObject({ status: 'QUOTE', source: 'ENQUIRY' });
  });

  it('holds the button back until uncertain matches are settled', async () => {
    const { user, form } = await read('2 cameras and two projectors from 14th to 16th, Rakesh');
    const create = within(form).getByRole('button', { name: 'Create quote' });
    expect(create).toBeDisabled();
    expect(within(form).getByText('2 things left to settle')).toBeVisible();

    await user.click(within(form).getByRole('button', { name: 'Mirrorless Camera Body' }));
    await user.click(within(form).getByRole('button', { name: 'Remove projectors' }));
    expect(create).toBeEnabled();
    expect(within(form).getByText('Mirrorless Camera Body')).toBeVisible();
  });

  it('says when automatic reading is unavailable and opens the same form', async () => {
    const { form } = await read('fallback: 100 chairs on 14th');
    expect(screen.getByText('Automatic reading is unavailable')).toBeVisible();
    expect(within(form).getByLabelText('Quantity of Banquet Chair')).toHaveValue('100');
    expect(within(form).getByText('The message was not clear about the dates.')).toBeVisible();
  });

  it('keeps the idempotency key when the answer got lost', async () => {
    const { user, form, quotes, db } = await read(MESSAGE);
    const before = db.bookings.length;
    server.use(http.post(apiUrl('/api/v1/quotes'), () => HttpResponse.error(), { once: true }));
    await user.click(within(form).getByRole('button', { name: 'Create quote' }));
    expect(await screen.findByText('Waiting for the customer.')).toBeVisible();
    expect(quotes).toHaveLength(2);
    expect(quotes[0]?.key).toBe(quotes[1]?.key);
    expect(db.bookings).toHaveLength(before + 1);
  });
});

describe('new booking', () => {
  it('shows what is taken and when, and uses a new key for the corrected form', async () => {
    const { user, db } = openApp('/bookings/new');
    const attempts = watchRequests('POST', /\/bookings$/);
    const day = today(db.zone);

    const items = await screen.findByRole('combobox', { name: 'Add an item' });
    await user.type(items, 'Standard Zoom');
    await user.click(await screen.findByRole('option', { name: /Standard Zoom Lens/ }));
    await user.clear(screen.getByLabelText('Quantity of Standard Zoom Lens 24-70mm'));
    await user.type(screen.getByLabelText('Quantity of Standard Zoom Lens 24-70mm'), '2');
    await user.type(screen.getByLabelText('Pickup day'), addDays(day, 1));
    await user.type(screen.getByRole('combobox', { name: 'Find a customer' }), 'Asha');
    await user.click(await screen.findByRole('option', { name: /Asha Demo/ }));
    expect(await screen.findByText(/Only 1 free|None free/)).toBeVisible();

    await user.click(screen.getByRole('button', { name: 'Put on hold' }));
    const alert = await screen.findByRole('alert');
    expect(within(alert).getByText('Some items are taken for these dates.')).toBeVisible();
    expect(within(alert).getByText(/2 asked for, \d free/)).toBeVisible();
    expect(within(alert).getAllByText(/^Taken \w{3} \d+ \w{3}, \d\d:\d\d to /)).not.toHaveLength(0);

    const later = addDays(day, 20);
    await user.clear(screen.getByLabelText('Pickup day'));
    await user.type(screen.getByLabelText('Pickup day'), later);
    await user.click(screen.getByRole('button', { name: 'Put on hold' }));
    expect(await screen.findByText(/Take the advance of/)).toBeVisible();
    await waitFor(() => {
      expect(attempts).toHaveLength(2);
    });
    expect(attempts[0]?.key).not.toBe(attempts[1]?.key);
  });
});
