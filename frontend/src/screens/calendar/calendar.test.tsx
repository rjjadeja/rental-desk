import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { openApp } from '../../test/app';
import { type Block, packLanes } from './lanes';

const block = (from: string, to: string): Block => ({
  bookingId: from,
  reference: from,
  customerName: 'Demo',
  status: 'CONFIRMED',
  unitId: null,
  quantity: 1,
  from: `2027-01-${from}T10:00:00Z`,
  rentalEnd: `2027-01-${to}T10:00:00Z`,
  to: `2027-01-${to}T10:00:00Z`,
  overdue: false,
});

describe('lanes for counted stock', () => {
  it('shares a lane when one booking ends as the next starts', () => {
    const lanes = packLanes([block('16', '18'), block('14', '16')]);
    expect(lanes.map((lane) => lane.map((b) => b.reference))).toEqual([['14', '16']]);
  });

  it('opens a lane for every booking that overlaps', () => {
    const lanes = packLanes([block('14', '18'), block('15', '16'), block('16', '19')]);
    expect(lanes.map((lane) => lane.map((b) => b.reference))).toEqual([['14'], ['15', '16']]);
  });
});

describe('calendar', () => {
  it('describes each reservation in shop time', async () => {
    openApp('/calendar?q=zoom');
    const lens = await screen.findByRole('region', { name: 'Standard Zoom Lens 24-70mm' });
    const bars = await within(lens).findAllByRole('link', { name: /LENS-01/ });
    expect(bars[0]).toHaveAccessibleName(
      /^RD-\d+, Harsh Testcase, Standard Zoom Lens 24-70mm LENS-01, .+, 10:00 to .+, 18:00, Overdue$/,
    );
  });

  it('starts a booking from a free day', async () => {
    const { user } = openApp('/calendar');
    const chairs = await screen.findByRole('region', { name: 'Banquet Chair' });
    const free = await within(chairs).findAllByTitle(/Click to book/);
    const day = free.findLast((cell) => !cell.hasAttribute('disabled'));
    if (!day) throw new Error('no free day');
    await user.click(day);
    expect(await screen.findByLabelText('Quantity of Banquet Chair')).toHaveValue('1');
    expect(screen.getByLabelText('Pickup day')).not.toHaveValue('');
  });
});
