import { describe, expect, it } from 'vitest';
import { formatMoney, fromMinor, isMoneyInput, remaining, sumProducts, toMinor } from './money';

describe('money', () => {
  it('formats in the currency of the shop', () => {
    expect(formatMoney('6600.00', 'INR')).toBe('₹6,600');
    expect(formatMoney('1250000.50', 'INR')).toBe('₹12,50,000.50');
    expect(formatMoney('1650.5', 'USD')).toBe('$1,650.50');
    expect(formatMoney('-40.00', 'GBP')).toBe('-£40');
  });

  it('keeps every digit of the largest amount', () => {
    expect(formatMoney('9999999999.99', 'USD')).toBe('$9,999,999,999.99');
  });

  it('adds without floating point errors', () => {
    expect(
      sumProducts([
        { amount: '0.10', times: 1 },
        { amount: '0.20', times: 1 },
      ]),
    ).toBe('0.30');
    expect(
      sumProducts([
        { amount: '800.00', times: 6 },
        { amount: '600.00', times: 3 },
      ]),
    ).toBe('6600.00');
  });

  it('converts to minor units and back', () => {
    for (const amount of ['0.00', '0.05', '12.50', '-3.07', '9999999999.99']) {
      expect(fromMinor(toMinor(amount))).toBe(amount);
    }
    expect(toMinor('12.5')).toBe(1250n);
  });

  it('never leaves less than nothing to pay', () => {
    expect(remaining('8000.00', '2500.50')).toBe('5499.50');
    expect(remaining('100.00', '250.00')).toBe('0.00');
  });

  it('accepts only amounts that the API accepts', () => {
    expect(['1650', '1650.5', '0.00'].every(isMoneyInput)).toBe(true);
    expect(['', '-1', '1.234', '1,650', '1e3', '12345678901'].some(isMoneyInput)).toBe(false);
  });
});
