import type { EnquiryLine, EnquiryParseResult } from '../api/types';
import { addDays, dayParts, rentalDays, toInstant } from '../lib/dates';
import { fromMinor, toMinor } from '../lib/money';
import type { MockShop } from './shop';

/** Words that should lead to each item, enough for the reference enquiries of the design. */
const HINTS: [RegExp, string[]][] = [
  [/speaker/, ['Powered Speaker 15 inch']],
  [/mixer/, ['Audio Mixer 10 Channel']],
  [/chair/, ['Banquet Chair']],
  [/table/, ['Folding Table 6 ft']],
  [/mirrorless/, ['Mirrorless Camera Body']],
  [/camera/, ['Full Frame Camera Body', 'Mirrorless Camera Body']],
  [/lens/, ['Standard Zoom Lens 24-70mm']],
  [/mic/, ['Wireless Microphone']],
  [/par|stage light/, ['LED Par Light']],
  [/light/, ['Studio LED Light 60W', 'LED Par Light']],
];

const WORD_NUMBERS: Record<string, number> = {
  a: 1,
  an: 1,
  one: 1,
  two: 2,
  three: 3,
  four: 4,
  five: 5,
  six: 6,
};

function nextDay(today: string, dayOfMonth: number): string {
  for (let i = 0; i < 62; i += 1) {
    const date = addDays(today, i);
    if (dayParts(date).day === dayOfMonth) return date;
  }
  return today;
}

function findDates(text: string, today: string): [string | null, string | null, boolean] {
  const range = /(\d{1,2})(?:st|nd|rd|th)?\s*(?:to|till|until|-)\s*(\d{1,2})(?:st|nd|rd|th)?/.exec(
    text,
  );
  if (range) {
    const start = nextDay(today, Number(range[1]));
    return [start, nextDay(start, Number(range[2])), false];
  }
  let start: string | null = null;
  if (text.includes('tomorrow')) start = addDays(today, 1);
  if (text.includes('saturday')) {
    start = addDays(today, 1);
    while (dayParts(start).weekday !== 'Sat') start = addDays(start, 1);
  }
  const single = /on (?:the )?(\d{1,2})(?:st|nd|rd|th)?/.exec(text);
  if (single) start = nextDay(today, Number(single[1]));
  if (!start) return [null, null, true];
  const duration = /for (\d+) days/.exec(text);
  return duration ? [start, addDays(start, Number(duration[1]) - 1), false] : [start, start, true];
}

export function parseEnquiry(db: MockShop, original: string): EnquiryParseResult {
  const text = original.toLowerCase();
  const phone = /\+?\d[\d -]{7,14}\d/.exec(original)?.[0] ?? null;
  const email = /[\w.+-]+@[\w.-]+\.\w+/.exec(original)?.[0] ?? null;
  const [startDate, endDate, datesUnsure] = findDates(text, db.today());
  const { pickupTime, returnTime } = db.shop.settings;
  const startAt = startDate && toInstant(startDate, pickupTime, db.zone);
  const endAt = endDate && toInstant(endDate, returnTime, db.zone);
  const days = startAt && endAt ? rentalDays(startAt, endAt, db.zone) : null;
  const ambiguities: EnquiryParseResult['ambiguities'] = [];
  if (!startDate)
    ambiguities.push({ field: 'DATES', lineIndex: null, message: 'No dates were found.' });
  else if (datesUnsure) {
    ambiguities.push({
      field: 'DATES',
      lineIndex: null,
      message: 'Only one day was mentioned. Check the return date.',
    });
  }

  const lines: EnquiryLine[] = [];
  const phrases = text.matchAll(
    /\b(\d{1,5}|a|an|one|two|three|four|five|six)\s+((?!st|nd|rd|th|days?\b|to\b|wedding|function|party|small)[a-z]+(?:\s+(?!and|from|for|on|to|with|this|please|tomorrow)[a-z]+)?)/g,
  );
  for (const [, amount = '1', phrase = ''] of phrases) {
    const quantity = WORD_NUMBERS[amount] ?? Number(amount);
    const names = HINTS.find(([pattern]) => pattern.test(phrase))?.[1] ?? [];
    if (names.length === 0 && amount.startsWith('a')) continue;
    const candidates = names.flatMap((name) => db.items.filter((i) => i.active && i.name === name));
    const item = candidates[0];
    const matchStatus = !item
      ? 'UNMATCHED'
      : candidates.length > 1
        ? 'NEEDS_CONFIRMATION'
        : 'MATCHED';
    const available =
      item && startAt && endAt ? db.availability(item.id, startAt, endAt).availableQuantity : null;
    const lineIndex = lines.length;
    if (matchStatus === 'UNMATCHED') {
      ambiguities.push({
        field: 'ITEM',
        lineIndex,
        message: `Nothing in the catalogue is like "${phrase}".`,
      });
    } else if (matchStatus === 'NEEDS_CONFIRMATION') {
      ambiguities.push({
        field: 'ITEM',
        lineIndex,
        message: `"${phrase}" could be more than one item.`,
      });
    }
    if (available !== null && available < quantity) {
      ambiguities.push({
        field: 'QUANTITY',
        lineIndex,
        message: `Only ${available} free for these dates.`,
      });
    }
    lines.push({
      phrase,
      quantity,
      matchStatus,
      item: item
        ? {
            itemId: item.id,
            name: item.name,
            kind: item.kind,
            dailyRate: item.dailyRate,
            deposit: item.deposit,
          }
        : null,
      candidates: candidates.map((c) => ({
        itemId: c.id,
        name: c.name,
        score: candidates.length > 1 ? 0.67 : 1,
      })),
      availableQuantity: available,
      lineTotal: item && days ? fromMinor(toMinor(item.dailyRate) * BigInt(quantity * days)) : null,
    });
  }
  if (lines.length === 0)
    ambiguities.push({ field: 'ITEM', lineIndex: null, message: 'No items were found.' });

  const priced = lines.filter((l) => l.item);
  const sum = (amounts: (string | null | undefined)[]) =>
    fromMinor(amounts.reduce((n, a) => n + toMinor(a ?? '0'), 0n));
  const enquiryId = db.id();
  db.enquiries.set(enquiryId, original);
  const fallback = text.includes('fallback');
  return {
    enquiryId,
    mode: fallback ? 'FALLBACK' : 'AI',
    fallbackReason: fallback ? 'NOT_CONFIGURED' : null,
    customer: {
      name: /,\s*([A-Z][a-z]+)\b/.exec(original)?.[1] ?? null,
      phone,
      email,
      existingCustomerId:
        db.customers.findLast((c) => c.phone !== null && c.phone === phone)?.id ?? null,
    },
    startDate,
    endDate,
    startAt,
    endAt,
    rentalDays: days,
    lines,
    ambiguities,
    rentalTotal: priced.length > 0 && days ? sum(priced.map((l) => l.lineTotal)) : null,
    depositTotal:
      priced.length > 0
        ? fromMinor(
            priced.reduce((n, l) => n + toMinor(l.item?.deposit ?? '0') * BigInt(l.quantity), 0n),
          )
        : null,
    quotable: ambiguities.length === 0,
  };
}
