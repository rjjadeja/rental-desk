import type {
  Customer,
  CustomerInput,
  EnquiryLine,
  EnquiryParseResult,
  Item,
  QuoteCreate,
} from '../../api/types';
import { formatTime, localDate, rentalDays, toInstant } from '../../lib/dates';
import { sumProducts } from '../../lib/money';

/** What a person is filling in before it becomes a quote or a booking. */
export interface PeriodDraft {
  startDate: string;
  startTime: string;
  endDate: string;
  endTime: string;
}

export interface CustomerDraft {
  kind: 'existing' | 'new';
  existing: Pick<Customer, 'id' | 'name' | 'phone'> | null;
  name: string;
  phone: string;
  email: string;
}

export interface DraftItem {
  itemId: string;
  name: string;
  kind: Item['kind'];
  dailyRate: string;
  deposit: string;
}

export interface DraftLine {
  key: string;
  item: DraftItem | null;
  quantity: string;
  unitIds: string[];
  /** The words of the customer, for lines that come from an enquiry. */
  phrase: string | null;
  /** True until a person has looked at an uncertain match. */
  needsReview: boolean;
  candidates: EnquiryLine['candidates'];
}

export interface OrderDraft {
  period: PeriodDraft;
  customer: CustomerDraft;
  lines: DraftLine[];
  notes: string;
}

export interface OpeningTimes {
  pickupTime: string;
  returnTime: string;
}

let lineCount = 0;

export function newLine(item: DraftItem | null, quantity = 1): DraftLine {
  lineCount += 1;
  return {
    key: `line-${lineCount}`,
    item,
    quantity: String(quantity),
    unitIds: [],
    phrase: null,
    needsReview: false,
    candidates: [],
  };
}

export function toDraftItem(item: Item): DraftItem {
  const { id, name, kind, dailyRate, deposit } = item;
  return { itemId: id, name, kind, dailyRate, deposit };
}

export function emptyCustomer(kind: CustomerDraft['kind'] = 'existing'): CustomerDraft {
  return { kind, existing: null, name: '', phone: '', email: '' };
}

export function emptyDraft(times: OpeningTimes): OrderDraft {
  return {
    period: {
      startDate: '',
      startTime: times.pickupTime,
      endDate: '',
      endTime: times.returnTime,
    },
    customer: emptyCustomer(),
    lines: [],
    notes: '',
  };
}

/** Fills the form from a parsed enquiry. Nothing is decided here; a person checks it. */
export function draftFromEnquiry(
  result: EnquiryParseResult,
  times: OpeningTimes,
  existing: Customer | null,
): OrderDraft {
  const { customer } = result;
  return {
    period: {
      startDate: result.startDate ?? '',
      startTime: times.pickupTime,
      endDate: result.endDate ?? '',
      endTime: times.returnTime,
    },
    customer: {
      kind: existing ? 'existing' : 'new',
      existing,
      name: customer.name ?? '',
      phone: customer.phone ?? '',
      email: customer.email ?? '',
    },
    lines: result.lines.map((line) => ({
      ...newLine(line.item, line.quantity),
      phrase: line.phrase,
      needsReview: line.matchStatus === 'NEEDS_CONFIRMATION',
      candidates: line.candidates,
    })),
    notes: '',
  };
}

export function periodInstants(
  period: PeriodDraft,
  zone: string,
): { startAt: string; endAt: string } | null {
  const { startDate, startTime, endDate, endTime } = period;
  if (!startDate || !startTime || !endDate || !endTime) return null;
  const startAt = toInstant(startDate, startTime, zone);
  const endAt = toInstant(endDate, endTime, zone);
  return Date.parse(endAt) > Date.parse(startAt) ? { startAt, endAt } : null;
}

export function periodFrom(startAt: string, endAt: string, zone: string): PeriodDraft {
  return {
    startDate: localDate(startAt, zone),
    startTime: formatTime(startAt, zone),
    endDate: localDate(endAt, zone),
    endTime: formatTime(endAt, zone),
  };
}

export function quantityOf(line: DraftLine): number | null {
  return /^[1-9]\d{0,5}$/.test(line.quantity) ? Number(line.quantity) : null;
}

/** What still has to be settled before the order can be sent, in the order of the form. */
export function openPoints(draft: OrderDraft, zone: string): string[] {
  const points: string[] = [];
  const { period, customer, lines } = draft;
  if (!period.startDate || !period.endDate || !period.startTime || !period.endTime) {
    points.push('Fill in when the rental starts and ends.');
  } else if (!periodInstants(period, zone)) {
    points.push('The end must come after the start.');
  }
  if (customer.kind === 'existing' && !customer.existing) points.push('Choose the customer.');
  if (customer.kind === 'new' && !customer.name.trim()) points.push('Fill in the customer name.');
  if (lines.length === 0) points.push('Add at least one item.');
  for (const line of lines) {
    if (!line.item) {
      points.push(
        line.phrase
          ? `Pick an item for "${line.phrase}", or remove the line.`
          : 'Pick an item for the empty line.',
      );
    } else if (line.needsReview) {
      points.push(`Check that "${line.phrase ?? ''}" means ${line.item.name}.`);
    }
    if (quantityOf(line) === null) {
      points.push(`Fill in how many of ${line.item?.name ?? `"${line.phrase ?? 'the item'}"`}.`);
    }
  }
  const ids = lines.flatMap((line) => (line.item ? [line.item.itemId] : []));
  if (new Set(ids).size < ids.length) {
    points.push('The same item is listed twice. Put the quantity on one line.');
  }
  return points;
}

/**
 * A working total while the form is open. The server prices the quote; this only saves the
 * person from guessing, and it never touches floating point numbers.
 */
export function workingTotals(
  draft: OrderDraft,
  zone: string,
): { days: number | null; rental: string | null; deposit: string } {
  const instants = periodInstants(draft.period, zone);
  const days = instants ? rentalDays(instants.startAt, instants.endAt, zone) : null;
  const counted = draft.lines.flatMap((line) => {
    const quantity = quantityOf(line);
    return line.item && quantity ? [{ item: line.item, quantity }] : [];
  });
  return {
    days,
    rental:
      days === null
        ? null
        : sumProducts(counted.map((l) => ({ amount: l.item.dailyRate, times: l.quantity * days }))),
    deposit: sumProducts(counted.map((l) => ({ amount: l.item.deposit, times: l.quantity }))),
  };
}

export function customerInput(customer: CustomerDraft): CustomerInput {
  return {
    name: customer.name.trim(),
    phone: customer.phone.trim() || null,
    email: customer.email.trim() || null,
  };
}

/** The request body shared by a quote and a booking. Call it only without open points. */
export function toRequest(draft: OrderDraft, zone: string): QuoteCreate {
  const instants = periodInstants(draft.period, zone);
  if (!instants) throw new Error('The dates are not complete.');
  const base = {
    ...instants,
    lines: draft.lines.flatMap((line) => {
      const quantity = quantityOf(line);
      return line.item && quantity ? [{ itemId: line.item.itemId, quantity }] : [];
    }),
    notes: draft.notes.trim() || null,
  };
  const { customer } = draft;
  return customer.kind === 'existing' && customer.existing
    ? { ...base, customerId: customer.existing.id }
    : { ...base, newCustomer: customerInput(customer) };
}
