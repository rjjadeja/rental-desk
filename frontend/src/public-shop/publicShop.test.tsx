import { fireEvent, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { addDays, today } from '../lib/dates';
import { openApp, watchRequests } from '../test/app';

describe('public shop page', () => {
  it('takes a request without signing in', async () => {
    const { user, db } = openApp('/s/demo-rentals', null);
    const requests = watchRequests('POST', /booking-requests$/);
    const day = today(db.zone);
    expect(await screen.findByRole('heading', { level: 1, name: 'Demo Rentals' })).toBeVisible();
    expect(screen.getByText(/Demo shop with made up data/)).toBeVisible();

    fireEvent.change(screen.getByLabelText('From'), { target: { value: addDays(day, 14) } });
    fireEvent.change(screen.getByLabelText(/^Until/), { target: { value: addDays(day, 16) } });
    expect(await screen.findByText('200 free')).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Add Banquet Chair' }));
    await user.click(screen.getByRole('button', { name: 'One Banquet Chair more' }));
    expect(screen.getByText('Rent for 3 days').parentElement).toHaveTextContent('₹90');

    await user.type(screen.getByLabelText('Your name'), 'Ira Example');
    await user.type(screen.getByLabelText('Phone'), '9800000077');
    await user.click(screen.getByRole('button', { name: 'Send the request' }));
    expect(await screen.findByText('Your request is at the counter')).toBeVisible();
    expect(requests).toHaveLength(1);
    expect(db.bookings.at(-1)).toMatchObject({ status: 'QUOTE', source: 'PUBLIC' });
  });

  it('says so when the shop does not exist', async () => {
    openApp('/s/no-such-shop', null);
    expect(await screen.findByText('There is no shop at this address')).toBeVisible();
  });
});
