import type {
  BookingSource,
  BookingStatus,
  LateFeeRule,
  Currency,
  LedgerEntryType,
  PaymentMethod,
  UnitCondition,
} from '../api/types';
import { formatMoney } from './money';

export const STATUS_LABEL: Record<BookingStatus, string> = {
  QUOTE: 'Quote',
  HOLD: 'On hold',
  CONFIRMED: 'Confirmed',
  HANDED_OVER: 'Out',
  RETURNED: 'Back',
  CLOSED: 'Closed',
  CANCELLED: 'Cancelled',
  EXPIRED: 'Expired',
};

export const STATUSES = Object.keys(STATUS_LABEL) as BookingStatus[];

export const SOURCE_LABEL: Record<BookingSource, string> = {
  STAFF: 'Booked at the counter',
  ENQUIRY: 'From a pasted enquiry',
  PUBLIC: 'From the shop page',
};

export const METHOD_LABEL: Record<PaymentMethod, string> = {
  CASH: 'Cash',
  UPI: 'UPI',
  CARD: 'Card',
  BANK_TRANSFER: 'Bank transfer',
  OTHER: 'Other',
};

export const CONDITION_LABEL: Record<UnitCondition, string> = {
  GOOD: 'Good',
  WORN: 'Worn',
  NEEDS_REPAIR: 'Needs repair',
};

export const LEDGER_LABEL: Record<LedgerEntryType, string> = {
  ADVANCE: 'Advance',
  BALANCE: 'Balance',
  DEPOSIT_IN: 'Deposit taken',
  DEPOSIT_REFUND: 'Deposit given back',
  RENTAL_REFUND: 'Rent given back',
  LATE_FEE: 'Late fee',
  DAMAGE_DEDUCTION: 'Damage',
};

const HISTORY_LABEL: Record<string, string> = {
  BOOKING_QUOTED: 'Quote created',
  BOOKING_HELD: 'Items put on hold',
  QUOTE_ACCEPTED: 'Quote accepted, items on hold',
  BOOKING_EDITED: 'Booking edited',
  BOOKING_CONFIRMED: 'Booking confirmed',
  BOOKING_HANDED_OVER: 'Items handed over',
  BOOKING_RETURNED: 'Items returned',
  LATE_FEE_OVERRIDDEN: 'Late fee reduced',
  BOOKING_CLOSED: 'Deposit settled and booking closed',
  BOOKING_CANCELLED: 'Booking cancelled',
  BOOKING_EXPIRED: 'Booking expired',
  BOOKING_OVERDUE: 'Return became overdue',
  PAYMENT_RECORDED: 'Payment recorded',
  DAMAGE_RECORDED: 'Damage recorded',
  UNITS_REASSIGNED: 'Units changed',
};

export function historyLabel(action: string): string {
  const words = action.toLowerCase().replaceAll('_', ' ');
  return HISTORY_LABEL[action] ?? words.charAt(0).toUpperCase() + words.slice(1);
}

export function plural(count: number, one: string, many = `${one}s`): string {
  return `${count} ${count === 1 ? one : many}`;
}

/** How late a return is in the days that count for the fee. */
export function lateText(lateDays: number): string {
  return lateDays === 0 ? 'in the grace period' : `${plural(lateDays, 'day')} late`;
}

export function lateFeeRuleText(rule: LateFeeRule, currency: Currency): string {
  if (rule.type === 'NONE') return 'No late fee';
  const fee =
    rule.type === 'FLAT_PER_DAY'
      ? `${formatMoney(rule.value, currency)} per late day`
      : `${rule.value.replace(/\.0+$/, '')}% of the daily total per late day`;
  return rule.graceMinutes > 0 ? `${fee}, after ${rule.graceMinutes} minutes of grace` : fee;
}
