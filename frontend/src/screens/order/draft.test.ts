import { describe, expect, it } from 'vitest';
import { parseEnquiry } from '../../mocks/parser';
import { seedDemoShop } from '../../mocks/seed';
import { draftFromEnquiry, openPoints, toRequest, workingTotals } from './draft';

const db = seedDemoShop();
const zone = db.zone;
const read = (text: string) => draftFromEnquiry(parseEnquiry(db, text), db.shop.settings, null);

describe('a draft from an enquiry', () => {
  it('is complete when everything was clear', () => {
    const draft = read('need 2 speakers and a mixer from 14th to 16th, Rakesh 9800000099');
    expect(openPoints(draft, zone)).toEqual([]);
    expect(workingTotals(draft, zone)).toEqual({ days: 3, rental: '6600.00', deposit: '8000.00' });
    const request = toRequest(draft, zone);
    expect(request.lines.map((line) => line.quantity)).toEqual([2, 1]);
    expect(request.newCustomer).toEqual({ name: 'Rakesh', phone: '9800000099', email: null });
    expect(request.startAt).toMatch(/T04:30:00Z$/);
    expect(request.endAt).toMatch(/T12:30:00Z$/);
  });

  it('asks a person to check an uncertain match', () => {
    const draft = read('2 cameras from 14th to 16th, Rakesh');
    expect(openPoints(draft, zone)).toEqual(['Check that "cameras" means Full Frame Camera Body.']);
    const checked = { ...draft, lines: draft.lines.map((l) => ({ ...l, needsReview: false })) };
    expect(openPoints(checked, zone)).toEqual([]);
  });

  it('never turns an unknown item into a line of the quote', () => {
    const draft = read('two projectors from 14th to 16th, Rakesh');
    expect(draft.lines[0]?.item).toBeNull();
    expect(openPoints(draft, zone)).toEqual(['Pick an item for "projectors", or remove the line.']);
  });

  it('asks for dates and a customer that the message did not have', () => {
    const draft = read('2 speakers please');
    expect(openPoints(draft, zone)).toEqual([
      'Fill in when the rental starts and ends.',
      'Fill in the customer name.',
    ]);
    expect(workingTotals(draft, zone).rental).toBeNull();
  });

  it('refuses the same item on two lines and amounts that are not whole', () => {
    const draft = read('2 speakers from 14th to 16th, Rakesh');
    const [line] = draft.lines;
    if (!line) throw new Error('no line');
    const lines = [line, { ...line, key: 'copy', quantity: '1.5' }];
    expect(openPoints({ ...draft, lines }, zone)).toEqual([
      'Fill in how many of Powered Speaker 15 inch.',
      'The same item is listed twice. Put the quantity on one line.',
    ]);
  });
});
