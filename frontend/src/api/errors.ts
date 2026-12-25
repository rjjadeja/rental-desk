import type { ErrorCode, ProblemDetail } from './types';

/** An answer from the API that says no, in the format of RFC 7807. */
export class ApiError extends Error {
  readonly problem: ProblemDetail;
  readonly retryAfterSeconds: number | null;

  constructor(problem: ProblemDetail, retryAfterSeconds: number | null = null) {
    super(problem.detail || problem.title);
    this.name = 'ApiError';
    this.problem = problem;
    this.retryAfterSeconds = retryAfterSeconds;
  }

  get code(): ErrorCode {
    return this.problem.code;
  }

  /** Messages per field, for example `settings.returnTime`. */
  get fieldErrors(): Record<string, string> {
    return Object.fromEntries((this.problem.errors ?? []).map((e) => [e.field, e.message]));
  }
}

/** No usable answer: the connection failed or the host replied instead of the application. */
export class NetworkError extends Error {
  constructor() {
    super('The server could not be reached. Check the connection and try again.');
    this.name = 'NetworkError';
  }
}

export function hasCode(error: unknown, ...codes: ErrorCode[]): error is ApiError {
  return error instanceof ApiError && codes.includes(error.code);
}

/** Plain words for the codes a person can do something about. */
const MESSAGES: Partial<Record<ErrorCode, string>> = {
  INVALID_CREDENTIALS: 'The email or password is not right.',
  FORBIDDEN: 'Only an owner can do this.',
  DEMO_RESTRICTED: 'This is switched off in the demo shop.',
  NOT_FOUND: 'This does not exist, or it was removed.',
  SLUG_TAKEN: 'Another shop already uses this address. Pick a different one.',
  EMAIL_TAKEN: 'Someone in this shop already has this email.',
  LAST_OWNER: 'A shop needs at least one active owner.',
  ITEM_NAME_TAKEN: 'Another active item already has this name.',
  UNIT_TAG_TAKEN: 'This item already has a unit with this tag.',
  HAS_ACTIVE_RESERVATIONS: 'It is reserved now or later, so it cannot be taken out of use.',
  ITEM_INACTIVE: 'One of these items is no longer rented out.',
  RESERVATION_CONFLICT: 'Some items are taken for these dates.',
  INVALID_TRANSITION: 'Someone has already moved this booking on. Reload to see where it is.',
  ACTION_NOT_ALLOWED_IN_STATUS:
    'Someone has already moved this booking on. Reload to see where it is.',
  QUOTE_EXPIRED: 'This quote has run out. Make a new one for the customer.',
  HOLD_EXPIRED: 'The hold ran out before the advance was recorded. Book the items again.',
  STALE_VERSION: 'Someone else changed this while you were editing.',
  RENTAL_PERIOD_ENDED: 'The rental period is over, so the items cannot be handed over.',
  ITEMS_NOT_RETURNED: 'Some of these items are still out with another customer.',
  UNIT_NEEDS_REPAIR: 'A reserved unit is marked as needing repair. Pick another unit.',
  PHOTO_QUOTA_EXCEEDED: 'The shop has used up its photo storage.',
  PAYLOAD_TOO_LARGE: 'This file is too large. Photos can be up to 1 MB.',
  INVALID_PERIOD:
    'Check the dates. The end must come after the start, and a rental can last up to 90 days and start up to a year ahead.',
  START_IN_PAST: 'The start has already passed.',
  DUPLICATE_ITEM: 'The same item is listed twice. Put the quantity on one line.',
  QUANTITY_EXCEEDS_STOCK: 'That is more than the shop owns.',
  UNIT_SELECTION_INVALID: 'Pick as many units as the line asks for.',
  AMOUNT_TOO_LARGE: 'The total is too large to record.',
  PAYMENT_METHOD_REQUIRED: 'Choose how the money was paid.',
  INVALID_RETURN_TIME: 'The return must be after the handover and not in the future.',
  INVALID_LATE_FEE_OVERRIDE: 'The reduced fee cannot be higher than the calculated late fee.',
  INVALID_IMAGE: 'This file is not a JPEG, PNG or WebP picture.',
  PHOTO_NOT_USABLE: 'A photo has expired. Remove it and add it again.',
  IDEMPOTENCY_KEY_REUSED: 'This form was already sent. Check the bookings before trying again.',
  LOCK_TIMEOUT: 'Someone else is booking the same items right now. Try again.',
};

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code === 'RATE_LIMITED') {
      const wait = error.retryAfterSeconds;
      return wait
        ? `Too many tries. Wait ${wait > 90 ? `${Math.ceil(wait / 60)} minutes` : `${wait} seconds`} and try again.`
        : 'Too many tries. Wait a moment and try again.';
    }
    if (error.code === 'VALIDATION_FAILED' && error.problem.errors?.length) {
      return 'Some fields need another look.';
    }
    return MESSAGES[error.code] ?? error.message;
  }
  if (error instanceof Error) return error.message;
  return 'Something went wrong. Try again.';
}
