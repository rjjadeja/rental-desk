import type {
  AvailabilityCalendar,
  BookingAction,
  BookingDetail,
  BookingSource,
  BookingStatus,
  BookingSummary,
  Customer,
  ErrorCode,
  HistoryEntry,
  Item,
  ItemUnit,
  LateFeeRule,
  PaymentMethod,
  ProblemDetail,
  Role,
  Shop,
  StockConflict,
  User,
} from '../api/types';
import { addDays, daysBetween, localDate, rentalDays, toInstant, today } from '../lib/dates';
import { fromMinor, toMinor } from '../lib/money';

/**
 * A small in-memory shop that follows the rules of the API contract closely enough to work on
 * the screens without a server. Used by the tests and by `npm run dev:mock` only.
 */
const HOUR = 3_600_000;
const DAY = 24 * HOUR;

export class Problem extends Error {
  readonly status: number;
  readonly code: ErrorCode;
  readonly extra: Partial<ProblemDetail>;

  constructor(status: number, code: ErrorCode, detail: string, extra: Partial<ProblemDetail> = {}) {
    super(detail);
    this.status = status;
    this.code = code;
    this.extra = extra;
  }
}

export interface LineRecord {
  id: string;
  itemId: string;
  quantity: number;
  rate: string;
  deposit: string;
  bufferHours: number;
  unitIds: string[];
}

export interface BookingRecord {
  id: string;
  reference: string;
  status: BookingStatus;
  source: BookingSource;
  customerId: string;
  startAt: string;
  endAt: string;
  holdExpiresAt: string | null;
  validUntil: string | null;
  lines: LineRecord[];
  lateFeeRule: LateFeeRule;
  advancePercent: number;
  confirmedAt: string | null;
  handedOverAt: string | null;
  returnedAt: string | null;
  closedAt: string | null;
  cancelledAt: string | null;
  expiredAt: string | null;
  cancelReason: string | null;
  notes: string | null;
  version: number;
  quote: { sourceText: string | null; aiUsed: boolean } | null;
  ledger: BookingDetail['ledger'];
  damageReports: BookingDetail['damageReports'];
  depositApplied: string;
  writtenOff: string;
  history: HistoryEntry[];
  createdAt: string;
}

export interface NewLine {
  itemId: string;
  quantity: number;
  unitIds?: string[];
}

const RESERVING: BookingStatus[] = ['HOLD', 'CONFIRMED', 'HANDED_OVER', 'RETURNED', 'CLOSED'];
const ZERO = '0.00';

export const iso = (ms: number) => new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z');
const max = (a: bigint, b: bigint) => (a > b ? a : b);
const min = (a: bigint, b: bigint) => (a < b ? a : b);
/** Percent of an amount, rounded half up. The percent has at most two decimals. */
const percentOf = (amount: bigint, percent: string) => (amount * toMinor(percent) + 5000n) / 10000n;

export class MockShop {
  shop: Shop;
  users: User[] = [];
  items: Item[] = [];
  units: ItemUnit[] = [];
  customers: Customer[] = [];
  bookings: BookingRecord[] = [];
  photos = new Map<string, { type: string; data: ArrayBuffer }>();
  /** Text of each parsed enquiry by its id. */
  enquiries = new Map<string, string>();
  private sequence = 0;

  constructor(shop: Shop) {
    this.shop = shop;
  }

  id(): string {
    this.sequence += 1;
    return `00000000-0000-4000-8000-${this.sequence.toString(16).padStart(12, '0')}`;
  }

  get zone() {
    return this.shop.timezone;
  }

  item(itemId: string): Item {
    const item = this.items.find((i) => i.id === itemId);
    if (!item) throw new Problem(404, 'NOT_FOUND', 'Item not found');
    const usable = this.units.filter(
      (u) => u.itemId === itemId && u.active && u.condition !== 'NEEDS_REPAIR',
    );
    return item.kind === 'UNIQUE' ? { ...item, totalQuantity: usable.length } : item;
  }

  booking(id: string): BookingRecord {
    const booking = this.bookings.find((b) => b.id === id);
    if (!booking) throw new Problem(404, 'NOT_FOUND', 'Booking not found');
    this.expire(booking);
    return booking;
  }

  private expire(booking: BookingRecord) {
    const deadline = booking.status === 'HOLD' ? booking.holdExpiresAt : booking.validUntil;
    if (!['HOLD', 'QUOTE'].includes(booking.status) || !deadline) return;
    if (Date.parse(deadline) <= Date.now()) {
      booking.status = 'EXPIRED';
      booking.expiredAt = deadline;
    }
  }

  customer(id: string): Customer {
    const customer = this.customers.find((c) => c.id === id);
    if (!customer) throw new Problem(404, 'NOT_FOUND', 'Customer not found');
    return customer;
  }

  isOverdue(b: BookingRecord): boolean {
    return b.status === 'HANDED_OVER' && Date.parse(b.endAt) < Date.now();
  }

  private reservations(itemId: string, exceptBooking?: string) {
    return this.bookings
      .filter((b) => b.id !== exceptBooking && RESERVING.includes(b.status))
      .flatMap((booking) =>
        booking.lines
          .filter((line) => line.itemId === itemId)
          .map((line) => {
            const end = booking.returnedAt
              ? Date.parse(booking.returnedAt)
              : this.isOverdue(booking)
                ? Date.now() + DAY
                : Date.parse(booking.endAt);
            return {
              booking,
              line,
              from: Date.parse(booking.startAt),
              rentalEnd: end,
              to: end + line.bufferHours * HOUR,
            };
          }),
      );
  }

  availability(itemId: string, from: string, to: string, exceptBooking?: string) {
    const item = this.item(itemId);
    const start = Date.parse(from);
    const end = Date.parse(to) + item.bufferHours * HOUR;
    const taken = this.reservations(itemId, exceptBooking).filter(
      (r) => r.from < end && r.to > start,
    );
    const units = this.units
      .filter((u) => u.itemId === itemId && u.active)
      .sort((a, b) => a.tag.localeCompare(b.tag))
      .map((u) => ({
        unitId: u.id,
        tag: u.tag,
        condition: u.condition,
        available:
          u.condition !== 'NEEDS_REPAIR' && !taken.some((r) => r.line.unitIds.includes(u.id)),
      }));
    let available: number;
    if (item.kind === 'UNIQUE') {
      available = units.filter((u) => u.available).length;
    } else {
      const moments = [start, ...taken.map((r) => Math.max(start, r.from))];
      const peak = Math.max(
        ...moments.map((m) =>
          taken.filter((r) => r.from <= m && r.to > m).reduce((n, r) => n + r.line.quantity, 0),
        ),
      );
      available = Math.max(0, item.totalQuantity - peak);
    }
    return {
      itemId,
      kind: item.kind,
      from,
      to,
      totalQuantity: item.totalQuantity,
      availableQuantity: available,
      units,
      periods: taken.map((r) => ({ from: iso(r.from), to: iso(r.to) })).slice(0, 10),
    };
  }

  calendar(itemId: string, from: string, to: string): AvailabilityCalendar {
    const item = this.item(itemId);
    const midnight = (date: string) => toInstant(date, '00:00', this.zone);
    const start = Date.parse(midnight(from));
    const end = Date.parse(midnight(addDays(to, 1)));
    return {
      itemId,
      kind: item.kind,
      from,
      to,
      timezone: this.zone,
      days: Array.from({ length: daysBetween(from, to) + 1 }, (_, i) => {
        const date = addDays(from, i);
        const dayEnd = iso(Date.parse(midnight(addDays(date, 1))) - item.bufferHours * HOUR);
        return {
          date,
          total: item.totalQuantity,
          available: this.availability(itemId, midnight(date), dayEnd).availableQuantity,
        };
      }),
      units: this.units
        .filter((u) => u.itemId === itemId && u.active)
        .sort((a, b) => a.tag.localeCompare(b.tag))
        .map((u) => ({ unitId: u.id, tag: u.tag, condition: u.condition })),
      blocks: this.reservations(itemId)
        .filter((r) => r.from < end && r.to > start)
        .sort((a, b) => a.from - b.from)
        .flatMap((r): AvailabilityCalendar['blocks'] => {
          const block = {
            bookingId: r.booking.id,
            reference: r.booking.reference,
            customerName: this.customer(r.booking.customerId).name,
            status: r.booking.status,
            from: iso(r.from),
            rentalEnd: r.booking.returnedAt ?? r.booking.endAt,
            to: iso(r.to),
            overdue: this.isOverdue(r.booking),
          };
          return r.line.unitIds.length > 0
            ? r.line.unitIds.map((unitId) => ({ ...block, unitId, quantity: 1 }))
            : [{ ...block, unitId: null, quantity: r.line.quantity }];
        }),
    };
  }

  checkPeriod(startAt: string, endAt: string) {
    const start = Date.parse(startAt);
    const end = Date.parse(endAt);
    if (!(end > start) || end - start > 90 * DAY || start > Date.now() + 365 * DAY) {
      throw new Problem(422, 'INVALID_PERIOD', 'The period is not valid');
    }
    if (start < Date.now() - 15 * 60_000) {
      throw new Problem(422, 'START_IN_PAST', 'The start is in the past');
    }
  }

  private checkStockSize(lines: NewLine[]) {
    if (new Set(lines.map((l) => l.itemId)).size !== lines.length) {
      throw new Problem(422, 'DUPLICATE_ITEM', 'The same item appears twice');
    }
    const conflicts: StockConflict[] = lines
      .map((line) => ({ line, item: this.item(line.itemId) }))
      .filter(({ line, item }) => line.quantity > item.totalQuantity)
      .map(({ line, item }) => ({
        itemId: item.id,
        itemName: item.name,
        requested: line.quantity,
        available: item.totalQuantity,
        periods: [],
      }));
    if (conflicts.length > 0) {
      throw new Problem(422, 'QUANTITY_EXCEEDS_STOCK', 'More than the shop owns', { conflicts });
    }
  }

  checkFree(startAt: string, endAt: string, lines: NewLine[], exceptBooking?: string) {
    const conflicts: StockConflict[] = [];
    for (const line of lines) {
      const free = this.availability(line.itemId, startAt, endAt, exceptBooking);
      const chosenTaken = (line.unitIds ?? []).filter(
        (id) => !free.units.some((u) => u.unitId === id && u.available),
      );
      if (free.availableQuantity < line.quantity || chosenTaken.length > 0) {
        conflicts.push({
          itemId: line.itemId,
          itemName: this.item(line.itemId).name,
          unitId: chosenTaken[0] ?? null,
          unitTag: this.units.find((u) => u.id === chosenTaken[0])?.tag ?? null,
          requested: line.quantity,
          available: free.availableQuantity,
          periods: free.periods,
        });
      }
    }
    if (conflicts.length > 0) {
      throw new Problem(409, 'RESERVATION_CONFLICT', 'Items are taken for these dates', {
        conflicts,
      });
    }
  }

  pickUnits(startAt: string, endAt: string, line: NewLine, exceptBooking?: string): string[] {
    if (this.item(line.itemId).kind === 'BULK') return [];
    if (line.unitIds?.length) return line.unitIds;
    return this.availability(line.itemId, startAt, endAt, exceptBooking)
      .units.filter((u) => u.available)
      .slice(0, line.quantity)
      .map((u) => u.unitId);
  }

  toLines(lines: NewLine[]): LineRecord[] {
    return lines.map((line) => {
      const item = this.item(line.itemId);
      return {
        id: this.id(),
        itemId: line.itemId,
        quantity: line.quantity,
        rate: item.dailyRate,
        deposit: item.deposit,
        bufferHours: item.bufferHours,
        unitIds: line.unitIds ?? [],
      };
    });
  }

  create(input: {
    status: 'QUOTE' | 'HOLD';
    source: BookingSource;
    customerId: string;
    startAt: string;
    endAt: string;
    lines: NewLine[];
    notes?: string | null;
    quote?: BookingRecord['quote'];
    actor?: string | null;
  }): BookingRecord {
    this.checkPeriod(input.startAt, input.endAt);
    this.checkStockSize(input.lines);
    if (input.status === 'HOLD') this.checkFree(input.startAt, input.endAt, input.lines);
    const booking = this.record(input);
    if (input.status === 'HOLD') this.reserve(booking);
    this.log(booking, input.status === 'HOLD' ? 'BOOKING_HELD' : 'BOOKING_QUOTED', input.actor);
    return booking;
  }

  /** Stores a booking without any checks. The seed uses it for dates in the past. */
  record(input: {
    status: BookingStatus;
    source: BookingSource;
    customerId: string;
    startAt: string;
    endAt: string;
    lines: NewLine[];
    notes?: string | null;
    quote?: BookingRecord['quote'];
    createdAt?: string;
  }): BookingRecord {
    const settings = this.shop.settings;
    const latest = Math.max(Date.parse(input.startAt), Date.now() + HOUR);
    const isQuote = input.status === 'QUOTE' || Boolean(input.quote);
    const booking: BookingRecord = {
      id: this.id(),
      reference: `RD-${String(1001 + this.bookings.length)}`,
      status: input.status,
      source: input.source,
      customerId: input.customerId,
      startAt: input.startAt,
      endAt: input.endAt,
      holdExpiresAt:
        input.status === 'HOLD'
          ? iso(Math.min(Date.now() + settings.holdHours * HOUR, latest))
          : null,
      validUntil: isQuote
        ? iso(Math.min(Date.now() + settings.quoteValidDays * DAY, latest))
        : null,
      lines: this.toLines(input.lines),
      lateFeeRule: settings.lateFee,
      advancePercent: settings.advancePercent,
      confirmedAt: null,
      handedOverAt: null,
      returnedAt: null,
      closedAt: null,
      cancelledAt: null,
      expiredAt: null,
      cancelReason: null,
      notes: input.notes ?? null,
      version: 0,
      quote: isQuote ? (input.quote ?? { sourceText: null, aiUsed: false }) : null,
      ledger: [],
      damageReports: [],
      depositApplied: ZERO,
      writtenOff: ZERO,
      history: [],
      createdAt: input.createdAt ?? iso(Date.now()),
    };
    this.bookings.push(booking);
    return booking;
  }

  reserve(booking: BookingRecord) {
    for (const line of booking.lines) {
      line.unitIds = this.pickUnits(booking.startAt, booking.endAt, line, booking.id);
    }
  }

  log(
    booking: BookingRecord,
    action: string,
    actor: string | null | undefined,
    detail: Record<string, unknown> = {},
    at = iso(Date.now()),
  ) {
    booking.history.unshift({
      id: booking.history.length + 1,
      action,
      actorType: actor === null ? 'PUBLIC' : actor === undefined ? 'SYSTEM' : 'USER',
      actorName: actor ?? null,
      detail,
      createdAt: at,
    });
  }

  post(
    booking: BookingRecord,
    type: BookingDetail['ledger'][number]['type'],
    amount: string,
    options: {
      method?: PaymentMethod | null;
      reference?: string | null;
      by: string;
      at?: string;
      damageReportId?: string;
    },
  ) {
    if (toMinor(amount) === 0n) return;
    booking.ledger.push({
      id: this.id(),
      type,
      direction:
        type === 'LATE_FEE' || type === 'DAMAGE_DEDUCTION'
          ? 'CHARGE'
          : type.endsWith('REFUND')
            ? 'OUT'
            : 'IN',
      amount: fromMinor(toMinor(amount)),
      method: options.method ?? null,
      reference: options.reference ?? null,
      damageReportId: options.damageReportId ?? null,
      recordedBy: options.by,
      createdAt: options.at ?? iso(Date.now()),
    });
  }

  private total(booking: BookingRecord, type: string): bigint {
    return booking.ledger
      .filter((e) => e.type === type)
      .reduce((sum, e) => sum + toMinor(e.amount), 0n);
  }

  prices(booking: BookingRecord) {
    const sum = (pick: (line: LineRecord) => string) =>
      booking.lines.reduce((n, line) => n + toMinor(pick(line)) * BigInt(line.quantity), 0n);
    const daily = sum((l) => l.rate);
    const days = rentalDays(booking.startAt, booking.endAt, this.zone);
    const rental = daily * BigInt(days);
    return {
      days,
      daily,
      rental,
      deposit: sum((l) => l.deposit),
      advance: percentOf(rental, String(booking.advancePercent)),
    };
  }

  settlement(booking: BookingRecord): BookingDetail['settlement'] {
    const { rental } = this.prices(booking);
    const lateFee = this.total(booking, 'LATE_FEE');
    const damage = this.total(booking, 'DAMAGE_DEDUCTION');
    const rentalPaid =
      this.total(booking, 'ADVANCE') +
      this.total(booking, 'BALANCE') -
      this.total(booking, 'RENTAL_REFUND');
    const received = this.total(booking, 'DEPOSIT_IN');
    const refunded = this.total(booking, 'DEPOSIT_REFUND');
    const applied = toMinor(booking.depositApplied);
    const ended = booking.status === 'CANCELLED' || booking.status === 'EXPIRED';
    const totalDue = ended ? rentalPaid : rental + lateFee + damage;
    const outstanding = max(0n, totalDue - rentalPaid - applied - toMinor(booking.writtenOff));
    const held = received - refunded - applied;
    const returned = booking.status === 'RETURNED';
    const toApply = returned ? min(held, outstanding) : 0n;
    return {
      rentalTotal: fromMinor(rental),
      lateFee: fromMinor(lateFee),
      damage: fromMinor(damage),
      totalDue: fromMinor(totalDue),
      rentalPaid: fromMinor(rentalPaid),
      outstanding: fromMinor(outstanding),
      depositReceived: fromMinor(received),
      depositRefunded: fromMinor(refunded),
      depositApplied: booking.depositApplied,
      depositHeld: fromMinor(held),
      depositToApply: fromMinor(toApply),
      depositToRefund: fromMinor(returned ? held - toApply : 0n),
      shortfall: fromMinor(returned ? outstanding - toApply : 0n),
      writtenOff: booking.writtenOff,
    };
  }

  lateFee(booking: BookingRecord, returnedAt: number) {
    const late = returnedAt - Date.parse(booking.endAt);
    const rule = booking.lateFeeRule;
    const lateDays = late <= rule.graceMinutes * 60_000 ? 0 : Math.ceil(late / DAY);
    const perDay =
      rule.type === 'NONE'
        ? 0n
        : rule.type === 'FLAT_PER_DAY'
          ? toMinor(rule.value)
          : percentOf(this.prices(booking).daily, rule.value);
    return { lateDays, fee: fromMinor(perDay * BigInt(lateDays)) };
  }

  private actions(booking: BookingRecord): BookingAction[] {
    const hasUnits = booking.lines.some((l) => this.item(l.itemId).kind === 'UNIQUE');
    const byStatus: Partial<Record<BookingStatus, BookingAction[]>> = {
      QUOTE: ['EDIT', 'ACCEPT', 'CANCEL'],
      HOLD: ['EDIT', 'CONFIRM', 'CANCEL', 'REASSIGN_UNITS'],
      CONFIRMED: ['EDIT', 'HANDOVER', 'CANCEL', 'ADD_PAYMENT', 'REASSIGN_UNITS'],
      HANDED_OVER: ['EDIT', 'RETURN', 'ADD_PAYMENT'],
      RETURNED: ['EDIT', 'CLOSE', 'ADD_PAYMENT', 'ADD_DAMAGE'],
    };
    return (byStatus[booking.status] ?? []).filter((a) => a !== 'REASSIGN_UNITS' || hasUnits);
  }

  summary(booking: BookingRecord): BookingSummary {
    this.expire(booking);
    const prices = this.prices(booking);
    const customer = this.customer(booking.customerId);
    return {
      id: booking.id,
      reference: booking.reference,
      status: booking.status,
      source: booking.source,
      customer: { id: customer.id, name: customer.name, phone: customer.phone },
      startAt: booking.startAt,
      endAt: booking.endAt,
      rentalDays: prices.days,
      rentalTotal: fromMinor(prices.rental),
      depositTotal: fromMinor(prices.deposit),
      overdue: this.isOverdue(booking),
      holdExpiresAt: booking.holdExpiresAt,
      validUntil: booking.validUntil,
      itemSummary: booking.lines
        .map((l) => `${l.quantity} × ${this.item(l.itemId).name}`)
        .join(', '),
      createdAt: booking.createdAt,
    };
  }

  detail(booking: BookingRecord): BookingDetail {
    const prices = this.prices(booking);
    return {
      ...this.summary(booking),
      lines: booking.lines.map((line) => {
        const item = this.item(line.itemId);
        return {
          id: line.id,
          itemId: line.itemId,
          itemName: item.name,
          kind: item.kind,
          quantity: line.quantity,
          rate: line.rate,
          depositPerUnit: line.deposit,
          lineTotal: fromMinor(toMinor(line.rate) * BigInt(line.quantity) * BigInt(prices.days)),
          units: line.unitIds.flatMap((id) => {
            const unit = this.units.find((u) => u.id === id);
            return unit ? [{ unitId: id, tag: unit.tag, condition: unit.condition }] : [];
          }),
          availableNow:
            booking.status === 'QUOTE'
              ? this.availability(line.itemId, booking.startAt, booking.endAt).availableQuantity >=
                line.quantity
              : null,
        };
      }),
      dailyTotal: fromMinor(prices.daily),
      advanceDue: fromMinor(prices.advance),
      lateFeeRule: booking.lateFeeRule,
      confirmedAt: booking.confirmedAt,
      handedOverAt: booking.handedOverAt,
      returnedAt: booking.returnedAt,
      closedAt: booking.closedAt,
      cancelledAt: booking.cancelledAt,
      expiredAt: booking.expiredAt,
      cancelReason: booking.cancelReason,
      notes: booking.notes,
      version: booking.version,
      quote: booking.quote
        ? {
            ...booking.quote,
            total: fromMinor(prices.rental),
            validUntil: booking.validUntil ?? booking.createdAt,
          }
        : null,
      ledger: booking.ledger,
      damageReports: booking.damageReports,
      settlement: this.settlement(booking),
      allowedActions: this.actions(booking),
    };
  }

  requireStatus(booking: BookingRecord, ...statuses: BookingStatus[]) {
    if (!statuses.includes(booking.status)) {
      throw new Problem(409, 'INVALID_TRANSITION', `The booking is ${booking.status}`, {
        currentStatus: booking.status,
      });
    }
  }

  today() {
    return today(this.zone);
  }

  dayOf(isoTime: string) {
    return localDate(isoTime, this.zone);
  }

  user(role: Role): User {
    const user = this.users.find((u) => u.role === role);
    if (!user) throw new Error(`No ${role} in the mock shop`);
    return user;
  }
}
