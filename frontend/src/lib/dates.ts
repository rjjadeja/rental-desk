import { DateTime, type WeekdayNumbers } from 'luxon';

/**
 * Every date on screen is in the timezone of the shop. A person who opens the desk from
 * another country must see the same pickup time as the person behind the counter.
 */
const LOCALE = 'en-GB';

function at(iso: string, zone: string): DateTime {
  return DateTime.fromISO(iso, { zone }).setLocale(LOCALE);
}

export function today(zone: string, now = Date.now()): string {
  return DateTime.fromMillis(now, { zone }).toISODate() ?? '';
}

export function localDate(iso: string, zone: string): string {
  return at(iso, zone).toISODate() ?? '';
}

export function formatTime(iso: string, zone: string): string {
  return at(iso, zone).toFormat('HH:mm');
}

/** "Thu 14 Jan, 10:00", with the year when it is not the current one. */
export function formatDateTime(iso: string, zone: string): string {
  return `${formatDate(localDate(iso, zone), zone)}, ${formatTime(iso, zone)}`;
}

/** A calendar day such as "Thu 14 Jan", with the year when it is not the current one. */
export function formatDate(date: string, zone: string, now = Date.now()): string {
  const day = DateTime.fromISO(date, { zone }).setLocale(LOCALE);
  const sameYear = day.year === DateTime.fromMillis(now, { zone }).year;
  return day.toFormat(sameYear ? 'ccc d LLL' : 'ccc d LLL yyyy');
}

export function formatLongDate(date: string): string {
  return DateTime.fromISO(date, { zone: 'utc' }).setLocale(LOCALE).toFormat('cccc d LLLL');
}

export function formatRange(startIso: string, endIso: string, zone: string): string {
  if (localDate(startIso, zone) === localDate(endIso, zone)) {
    return `${formatDateTime(startIso, zone)} to ${formatTime(endIso, zone)}`;
  }
  return `${formatDateTime(startIso, zone)} to ${formatDateTime(endIso, zone)}`;
}

export function formatMonth(month: string, style: 'short' | 'long' = 'short'): string {
  return DateTime.fromISO(`${month}-01`, { zone: 'utc' })
    .setLocale(LOCALE)
    .toFormat(style === 'short' ? 'LLL yyyy' : 'LLLL yyyy');
}

export function addDays(date: string, days: number): string {
  return DateTime.fromISO(date, { zone: 'utc' }).plus({ days }).toISODate() ?? date;
}

export function addMonths(month: string, months: number): string {
  return DateTime.fromISO(`${month}-01`, { zone: 'utc' }).plus({ months }).toFormat('yyyy-MM');
}

export function daysBetween(from: string, to: string): number {
  const utc = { zone: 'utc' };
  return Math.round(DateTime.fromISO(to, utc).diff(DateTime.fromISO(from, utc), 'days').days);
}

export function dayParts(date: string): {
  weekday: string;
  day: number;
  month: string;
  weekend: boolean;
} {
  const day = DateTime.fromISO(date, { zone: 'utc' }).setLocale(LOCALE);
  const weekend: WeekdayNumbers[] = [6, 7];
  return {
    weekday: day.toFormat('ccc'),
    day: day.day,
    month: day.toFormat('LLL'),
    weekend: weekend.includes(day.weekday as WeekdayNumbers),
  };
}

/** Turns a local day and time of the shop into a timestamp for the API. */
export function toInstant(date: string, time: string, zone: string): string {
  const local = DateTime.fromISO(`${date}T${time}`, { zone });
  if (!local.isValid) throw new Error(`Not a date and time: ${date} ${time}`);
  return local.toUTC().toISO({ suppressMilliseconds: true });
}

/**
 * Calendar days touched by the rental, first and last included. An end at exactly midnight
 * does not touch the new day.
 */
export function rentalDays(startIso: string, endIso: string, zone: string): number {
  const last = DateTime.fromISO(endIso, { zone }).minus({ milliseconds: 1 }).toISODate() ?? '';
  return daysBetween(localDate(startIso, zone), last) + 1;
}

/** Where an instant falls in a range of local days, from 0 (first midnight) to 1. */
export function positionInRange(iso: string, from: string, days: number, zone: string): number {
  const moment = DateTime.fromISO(iso, { zone });
  const dayStart = moment.startOf('day');
  const dayLength = dayStart.plus({ days: 1 }).toMillis() - dayStart.toMillis();
  const whole = daysBetween(from, moment.toISODate() ?? from);
  const position = (whole + (moment.toMillis() - dayStart.toMillis()) / dayLength) / days;
  return Math.min(1, Math.max(0, position));
}

/** "in 5 hours", "2 days ago". */
export function formatRelative(iso: string, now = Date.now()): string {
  return (
    DateTime.fromISO(iso)
      .setLocale(LOCALE)
      .toRelative({ base: DateTime.fromMillis(now) }) ?? ''
  );
}
