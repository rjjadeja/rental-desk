import type { Currency } from '../api/types';

/**
 * Money travels as a decimal string and is never turned into a floating point number.
 * The few sums the browser makes (a working total before the server prices a quote) use
 * whole minor units in a bigint. Every supported currency has two decimals.
 */
const LOCALES: Record<Currency, string> = {
  INR: 'en-IN',
  USD: 'en-US',
  EUR: 'en-IE',
  GBP: 'en-GB',
  AUD: 'en-AU',
  CAD: 'en-CA',
  SGD: 'en-SG',
  AED: 'en-AE',
};

const formatters = new Map<string, Intl.NumberFormat>();

export function formatMoney(amount: string, currency: Currency): string {
  const whole = /^-?\d+(\.0{1,2})?$/.test(amount);
  const key = `${currency}:${whole}`;
  let formatter = formatters.get(key);
  if (!formatter) {
    formatter = new Intl.NumberFormat(LOCALES[currency], {
      style: 'currency',
      currency,
      minimumFractionDigits: whole ? 0 : 2,
      maximumFractionDigits: 2,
    });
    formatters.set(key, formatter);
  }
  return formatter.format(amount as Intl.StringNumericLiteral);
}

const INPUT = /^\d{1,10}(\.\d{1,2})?$/;

export function isMoneyInput(value: string): boolean {
  return INPUT.test(value.trim());
}

export function toMinor(amount: string): bigint {
  const match = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(amount.trim());
  if (!match) throw new Error(`Not a money amount: ${amount}`);
  const minor = BigInt(match[2] ?? '0') * 100n + BigInt((match[3] ?? '').padEnd(2, '0'));
  return match[1] ? -minor : minor;
}

export function fromMinor(minor: bigint): string {
  const negative = minor < 0n;
  const digits = (negative ? -minor : minor).toString().padStart(3, '0');
  return `${negative ? '-' : ''}${digits.slice(0, -2)}.${digits.slice(-2)}`;
}

export function isPositive(amount: string): boolean {
  return toMinor(amount) > 0n;
}

/** Difference of two amounts, never below zero. */
export function remaining(due: string, paid: string): string {
  const left = toMinor(due) - toMinor(paid);
  return fromMinor(left > 0n ? left : 0n);
}

export function sumProducts(lines: { amount: string; times: number }[]): string {
  return fromMinor(
    lines.reduce((sum, line) => sum + toMinor(line.amount) * BigInt(line.times), 0n),
  );
}
