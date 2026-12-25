import { describe, expect, it } from 'vitest';
import {
  addDays,
  daysBetween,
  formatDate,
  formatDateTime,
  formatRange,
  positionInRange,
  rentalDays,
  toInstant,
  today,
} from './dates';

const KOLKATA = 'Asia/Kolkata';
const local = (text: string, zone = KOLKATA) => {
  const [date = '', time = ''] = text.split(' ');
  return toInstant(date, time, zone);
};

describe('shop time', () => {
  it('turns a local time of the shop into an instant, whatever the browser timezone', () => {
    expect(local('2027-01-14 10:00')).toBe('2027-01-14T04:30:00Z');
    expect(local('2027-01-14 10:00', 'America/New_York')).toBe('2027-01-14T15:00:00Z');
  });

  it('follows daylight saving time', () => {
    expect(local('2027-03-27 10:00', 'Europe/London')).toBe('2027-03-27T10:00:00Z');
    expect(local('2027-03-28 10:00', 'Europe/London')).toBe('2027-03-28T09:00:00Z');
  });

  it('knows that the shop may already be in tomorrow', () => {
    const lateEvening = Date.parse('2027-01-14T20:00:00Z');
    expect(today(KOLKATA, lateEvening)).toBe('2027-01-15');
    expect(today('UTC', lateEvening)).toBe('2027-01-14');
  });

  it('writes dates in the timezone of the shop', () => {
    const thisYear = new Date().getUTCFullYear();
    expect(formatDateTime(`${thisYear}-06-14T20:00:00Z`, KOLKATA)).toMatch(/15 Jun, 01:30$/);
    expect(formatDate('2027-01-14', KOLKATA, Date.parse('2026-12-01T00:00:00Z'))).toBe(
      'Thu 14 Jan 2027',
    );
  });

  it('does not repeat the day for a rental within one day', () => {
    const range = formatRange(local('2020-01-14 10:00'), local('2020-01-14 18:00'), KOLKATA);
    expect(range).toBe('Tue 14 Jan 2020, 10:00 to 18:00');
  });
});

describe('rental days', () => {
  it.each([
    ['2027-01-14 10:00', '2027-01-16 18:00', 3],
    ['2027-01-14 10:00', '2027-01-14 18:00', 1],
    ['2027-01-14 22:00', '2027-01-15 02:00', 2],
    ['2027-01-14 10:00', '2027-01-16 00:00', 2],
  ])('counts %s to %s as %i', (start, end, days) => {
    expect(rentalDays(local(start), local(end), KOLKATA)).toBe(days);
  });

  it('is not confused by a day of 23 hours', () => {
    const zone = 'Europe/London';
    const start = local('2027-03-27 10:00', zone);
    expect(rentalDays(start, local('2027-03-29 09:00', zone), zone)).toBe(3);
  });
});

describe('calendar arithmetic', () => {
  it('adds and counts days across months', () => {
    expect(addDays('2027-02-27', 3)).toBe('2027-03-02');
    expect(daysBetween('2027-02-27', '2027-03-02')).toBe(3);
  });

  it('places an instant on a row of days and keeps it inside', () => {
    expect(positionInRange(local('2027-01-14 12:00'), '2027-01-14', 2, KOLKATA)).toBe(0.25);
    expect(positionInRange(local('2027-01-01 12:00'), '2027-01-14', 2, KOLKATA)).toBe(0);
    expect(positionInRange(local('2027-02-01 12:00'), '2027-01-14', 2, KOLKATA)).toBe(1);
  });
});
