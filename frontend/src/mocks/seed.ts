import type { BookingStatus, ItemKind } from '../api/types';
import { addDays, toInstant } from '../lib/dates';
import { fromMinor, toMinor } from '../lib/money';
import { type BookingRecord, iso, MockShop, type NewLine } from './shop';

const ITEMS: [string, ItemKind, string[] | number, string, string, number, string][] = [
  [
    'Full Frame Camera Body',
    'UNIQUE',
    ['CAM-01', 'CAM-02', 'CAM-03'],
    '2500.00',
    '15000.00',
    4,
    'With two batteries, charger and strap.',
  ],
  [
    'Mirrorless Camera Body',
    'UNIQUE',
    ['MIR-01', 'MIR-02'],
    '2200.00',
    '12000.00',
    4,
    'Light body for video and travel, with two batteries.',
  ],
  [
    'Standard Zoom Lens 24-70mm',
    'UNIQUE',
    ['LENS-01', 'LENS-02'],
    '1200.00',
    '8000.00',
    4,
    'Fits the full frame body. Hood and caps included.',
  ],
  [
    'Powered Speaker 15 inch',
    'UNIQUE',
    ['SPK-01', 'SPK-02', 'SPK-03', 'SPK-04'],
    '800.00',
    '3000.00',
    2,
    'With stand and power cable.',
  ],
  [
    'Audio Mixer 10 Channel',
    'UNIQUE',
    ['MIX-01', 'MIX-02'],
    '600.00',
    '2000.00',
    2,
    'Four microphone inputs and built in effects.',
  ],
  [
    'Studio LED Light 60W',
    'UNIQUE',
    ['LED-01', 'LED-02', 'LED-03'],
    '500.00',
    '2500.00',
    2,
    'Daylight balanced, with softbox and stand.',
  ],
  [
    'Wireless Microphone',
    'BULK',
    12,
    '150.00',
    '500.00',
    1,
    'Handheld, with receiver and fresh batteries.',
  ],
  ['LED Par Light', 'BULK', 20, '120.00', '400.00', 2, 'Colour wash light for stages and walls.'],
  ['Banquet Chair', 'BULK', 200, '15.00', '20.00', 6, 'Padded seat, stackable.'],
  ['Folding Table 6 ft', 'BULK', 40, '60.00', '100.00', 6, 'Seats six to eight people.'],
];

const NAMES = [
  'Asha Demo',
  'Bilal Sample',
  'Chitra Example',
  'Dev Placeholder',
  'Esha Specimen',
  'Farhan Template',
  'Gita Mockup',
  'Harsh Testcase',
];

export function seedDemoShop(): MockShop {
  const db = new MockShop({
    id: '00000000-0000-4000-9000-000000000001',
    slug: 'demo-rentals',
    timezone: 'Asia/Kolkata',
    currency: 'INR',
    isDemo: true,
    settings: {
      name: 'Demo Rentals',
      description: 'Cameras, sound, lights and event furniture by the day.',
      contactPhone: '9800000000',
      contactEmail: 'hello@demo.example',
      pickupTime: '10:00',
      returnTime: '18:00',
      holdHours: 24,
      quoteValidDays: 7,
      advancePercent: 25,
      lateFee: { type: 'PERCENT_OF_DAILY_RATE', value: '100.00', graceMinutes: 60 },
    },
  });
  const seededAt = iso(Date.now());
  const today = db.today();
  const by = 'Demo Owner';

  db.users = [
    {
      id: db.id(),
      name: by,
      email: 'owner@demo.example',
      role: 'OWNER',
      active: true,
      createdAt: seededAt,
    },
    {
      id: db.id(),
      name: 'Demo Staff',
      email: 'staff@demo.example',
      role: 'STAFF',
      active: true,
      createdAt: seededAt,
    },
  ];
  for (const [name, kind, stock, dailyRate, deposit, bufferHours, description] of ITEMS) {
    const id = db.id();
    db.items.push({
      id,
      name,
      kind,
      dailyRate,
      deposit,
      bufferHours,
      description,
      totalQuantity: typeof stock === 'number' ? stock : 0,
      active: true,
      version: 0,
      createdAt: seededAt,
      updatedAt: seededAt,
    });
    if (typeof stock === 'number') continue;
    for (const tag of stock) {
      db.units.push({
        id: db.id(),
        itemId: id,
        tag,
        condition: tag === 'LED-03' ? 'WORN' : 'GOOD',
        notes: null,
        active: true,
      });
    }
  }
  db.customers = NAMES.map((name, i) => ({
    id: db.id(),
    name,
    phone: `980000000${i + 1}`,
    email: `${name.split(' ')[0]?.toLowerCase()}@example.com`,
    notes: null,
    source: i === 1 ? 'PUBLIC' : 'STAFF',
    createdAt: seededAt,
    updatedAt: seededAt,
  }));

  const line = (itemName: string, quantity: number, tags?: string[]): NewLine => ({
    itemId: db.items.find((i) => i.name.startsWith(itemName))?.id ?? '',
    quantity,
    unitIds: tags?.map((tag) => db.units.find((u) => u.tag === tag)?.id ?? ''),
  });
  const pickup = (offset: number) => toInstant(addDays(today, offset), '10:00', db.zone);
  const giveBack = (offset: number) => toInstant(addDays(today, offset), '18:00', db.zone);

  const add = (
    status: BookingStatus,
    from: number,
    to: number,
    customer: number,
    lines: NewLine[],
    extra: Partial<BookingRecord> & { depositPaid?: boolean } = {},
  ) => {
    const { depositPaid = true, ...fields } = extra;
    const booking = db.record({
      status,
      source: fields.source ?? 'STAFF',
      customerId: db.customers[customer]?.id ?? '',
      startAt: pickup(from),
      endAt: giveBack(to),
      lines,
      quote: fields.quote,
      createdAt: iso(Math.min(Date.parse(pickup(from)) - 3 * 86_400_000, Date.now() - 7_200_000)),
    });
    Object.assign(booking, fields);
    if (lines.every((l) => !l.unitIds) && status !== 'QUOTE') db.reserve(booking);
    db.log(
      booking,
      booking.quote ? 'BOOKING_QUOTED' : 'BOOKING_HELD',
      booking.source === 'PUBLIC' ? null : by,
      {},
      booking.createdAt,
    );
    const confirmed = !['QUOTE', 'HOLD', 'EXPIRED', 'CANCELLED'].includes(status);
    if (confirmed) {
      const prices = db.prices(booking);
      booking.confirmedAt = booking.createdAt;
      db.post(booking, 'ADVANCE', fromMinor(prices.advance), {
        method: 'UPI',
        by,
        at: booking.createdAt,
      });
      db.log(
        booking,
        'BOOKING_CONFIRMED',
        by,
        { advance: fromMinor(prices.advance) },
        booking.createdAt,
      );
      if (depositPaid) {
        db.post(booking, 'DEPOSIT_IN', fromMinor(prices.deposit), {
          method: 'CASH',
          by,
          at: booking.createdAt,
        });
      }
    }
    if (confirmed && status !== 'CONFIRMED') {
      booking.handedOverAt = booking.startAt;
      db.log(booking, 'BOOKING_HANDED_OVER', 'Demo Staff', {}, booking.startAt);
    }
    return booking;
  };
  const payBalance = (booking: BookingRecord, at: string) => {
    const due = db.settlement(booking);
    db.post(booking, 'BALANCE', fromMinor(toMinor(due.rentalTotal) - toMinor(due.rentalPaid)), {
      method: 'CASH',
      by,
      at,
    });
  };

  add('QUOTE', 9, 11, 0, [line('Powered', 2), line('Audio', 1)], {
    source: 'ENQUIRY',
    quote: { sourceText: 'Hi, I need 2 speakers and a mixer for a small function.', aiUsed: true },
  });
  add('QUOTE', 5, 6, 1, [line('Banquet', 100), line('Folding', 10)], {
    source: 'PUBLIC',
    quote: { sourceText: 'Can we collect a little before ten?', aiUsed: false },
  });
  add('HOLD', 3, 5, 2, [line('Full Frame', 1)]);
  add('CONFIRMED', 0, 2, 3, [line('Mirrorless', 1, ['MIR-01'])]);
  add('CONFIRMED', 1, 3, 4, [line('Wireless', 6), line('LED Par', 8)], { depositPaid: false });
  add('HANDED_OVER', -1, 1, 5, [line('Banquet', 60), line('Folding', 8)]);
  payBalance(
    add('HANDED_OVER', -4, -2, 6, [
      line('Powered', 2, ['SPK-01', 'SPK-02']),
      line('Audio', 1, ['MIX-01']),
    ]),
    pickup(-4),
  );
  add('HANDED_OVER', -3, -1, 7, [line('Standard', 1, ['LENS-01'])]);
  add('CONFIRMED', 0, 1, 0, [line('Standard', 1, ['LENS-01'])]);

  const settling = add('RETURNED', -6, -4, 3, [line('Full Frame', 1, ['CAM-02'])], {
    returnedAt: giveBack(-3),
  });
  payBalance(settling, pickup(-6));
  db.post(settling, 'LATE_FEE', db.lateFee(settling, Date.parse(giveBack(-3))).fee, {
    by,
    at: giveBack(-3),
  });
  db.log(
    settling,
    'BOOKING_RETURNED',
    'Demo Staff',
    { lateDays: 1, lateFee: '2500.00' },
    giveBack(-3),
  );
  const reportId = db.id();
  const damagedLine = settling.lines[0];
  settling.damageReports.push({
    id: reportId,
    lineId: damagedLine?.id ?? '',
    itemName: 'Full Frame Camera Body',
    unitId: damagedLine?.unitIds[0] ?? null,
    unitTag: 'CAM-02',
    note: 'Scratch on the rear screen, about 2 cm. Still works.',
    charge: '1500.00',
    photos: [],
    recordedBy: by,
    createdAt: giveBack(-3),
  });
  db.post(settling, 'DAMAGE_DEDUCTION', '1500.00', {
    by,
    at: giveBack(-3),
    damageReportId: reportId,
  });
  db.log(settling, 'DAMAGE_RECORDED', by, { charge: '1500.00' }, giveBack(-3));

  const past: [NewLine, NewLine][] = [
    [line('Powered', 2), line('Full Frame', 1)],
    [line('Banquet', 150), line('Mirrorless', 1)],
    [line('Studio', 3), line('Standard', 2)],
    [line('Folding', 20), line('Powered', 4)],
    [line('Wireless', 8), line('Full Frame', 2)],
    [line('LED Par', 16), line('Audio', 2)],
  ];
  past.forEach(([first, second], block) => {
    [first, second].forEach((item, half) => {
      const start = -(14 + block * 30 + half * 13);
      const closedAt = giveBack(start + 2);
      const booking = add('CLOSED', start, start + 2, (block + half) % 8, [item], {
        returnedAt: closedAt,
        closedAt,
      });
      payBalance(booking, pickup(start));
      db.post(booking, 'DEPOSIT_REFUND', db.settlement(booking).depositHeld, {
        method: 'CASH',
        by,
        at: closedAt,
      });
      db.log(booking, 'BOOKING_CLOSED', by, {}, closedAt);
    });
  });
  add('CANCELLED', 2, 3, 4, [line('Studio', 2)], {
    cancelledAt: iso(Date.now() - 3_600_000),
    cancelReason: 'The event was moved.',
  });
  add('EXPIRED', 4, 5, 5, [line('Full Frame', 1)], { expiredAt: iso(Date.now() - 1_800_000) });
  return db;
}
