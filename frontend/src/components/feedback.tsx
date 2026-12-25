import type { UseQueryResult } from '@tanstack/react-query';
import { createContext, type ReactNode, useContext, useMemo, useState } from 'react';
import { Link } from 'react-router';
import { ApiError, errorMessage, hasCode } from '../api/errors';
import type { Currency, StockConflict } from '../api/types';
import { formatRange } from '../lib/dates';
import { formatMoney } from '../lib/money';
import { useOptionalShop } from '../auth/useOptionalShop';
import { Button, Loading } from './ui';

export interface Place {
  timezone: string;
  currency: Currency;
}

/** Which item does not fit, how much is free, and when it is taken. */
export function ConflictList({ conflicts, place }: { conflicts: StockConflict[]; place: Place }) {
  return (
    <ul className="conflicts">
      {conflicts.map((conflict) => (
        <li key={`${conflict.itemId}-${conflict.unitId ?? ''}`}>
          <strong>
            {conflict.itemName}
            {conflict.unitTag && ` ${conflict.unitTag}`}
          </strong>
          <span className="conflict-count">
            {conflict.requested} asked for, {conflict.available} free
          </span>
          {conflict.periods.length > 0 && (
            <ul>
              {conflict.periods.map((period) => (
                <li key={`${period.from}-${period.to}`}>
                  Taken {formatRange(period.from, period.to, place.timezone)}
                </li>
              ))}
            </ul>
          )}
        </li>
      ))}
    </ul>
  );
}

function amountNote(error: ApiError, currency: Currency): string | null {
  const { amountDue, minimum, maximum, reservedPeak } = error.problem;
  if (error.code === 'DEPOSIT_NOT_COLLECTED' && amountDue) {
    return `Take the deposit first. ${formatMoney(amountDue, currency)} is still due.`;
  }
  if (error.code === 'BALANCE_OUTSTANDING' && amountDue) {
    return `The deposit does not cover everything. ${formatMoney(amountDue, currency)} is still owed.`;
  }
  if (error.code === 'PAYMENT_EXCEEDS_DUE' && amountDue) {
    return `Only ${formatMoney(amountDue, currency)} is still due.`;
  }
  if (error.code === 'ADVANCE_OUT_OF_RANGE' && minimum && maximum) {
    return `The advance must be between ${formatMoney(minimum, currency)} and ${formatMoney(maximum, currency)}.`;
  }
  if (error.code === 'REFUND_EXCEEDS_PAID' && maximum) {
    return `At most ${formatMoney(maximum, currency)} of rent can be given back.`;
  }
  if (error.code === 'QUANTITY_BELOW_RESERVED' && reservedPeak !== undefined) {
    return `${reservedPeak} are reserved at the busiest moment, so the stock cannot go lower.`;
  }
  return null;
}

/** Explains a refused action next to the button that caused it. */
export function ErrorNotice({
  error,
  onReload,
  place,
}: {
  error: unknown;
  onReload?: () => void;
  place?: Place;
}) {
  const shop = useOptionalShop();
  const where = place ?? shop ?? { timezone: 'UTC', currency: 'INR' as const };
  if (!error) return null;
  const problem = error instanceof ApiError ? error.problem : null;
  const movedOn = hasCode(
    error,
    'STALE_VERSION',
    'INVALID_TRANSITION',
    'ACTION_NOT_ALLOWED_IN_STATUS',
    'HOLD_EXPIRED',
    'QUOTE_EXPIRED',
  );
  return (
    <div className="notice notice-error" role="alert">
      <p>
        <strong>
          {(error instanceof ApiError && amountNote(error, where.currency)) || errorMessage(error)}
        </strong>
      </p>
      {problem?.conflicts && <ConflictList conflicts={problem.conflicts} place={where} />}
      {problem?.bookings && (
        <p>
          See{' '}
          {problem.bookings.map((booking, i) => (
            <span key={booking.id}>
              {i > 0 && ', '}
              <Link to={`/bookings/${booking.id}`}>{booking.reference}</Link>
            </span>
          ))}
          .
        </p>
      )}
      {problem?.errors && (
        <ul>
          {problem.errors.map((entry) => (
            <li key={`${entry.field}-${entry.message}`}>
              {entry.field}: {entry.message}
            </li>
          ))}
        </ul>
      )}
      {error instanceof ApiError && error.code === 'INTERNAL_ERROR' && (
        <p>Reference for support: {error.problem.traceId}</p>
      )}
      {movedOn && onReload && (
        <Button small onClick={onReload}>
          Reload
        </Button>
      )}
    </div>
  );
}

/** Loading, refused and failed states of one query, so each screen only draws its data. */
export function QueryView<T>({
  query,
  rows,
  children,
}: {
  query: UseQueryResult<T>;
  rows?: number;
  children: (data: T) => ReactNode;
}) {
  if (query.data !== undefined) return children(query.data);
  if (query.isPending) return <Loading rows={rows ?? 4} />;
  const permanent = hasCode(query.error, 'NOT_FOUND', 'FORBIDDEN');
  return (
    <div className="empty" role="alert">
      <p className="empty-title">
        {hasCode(query.error, 'FORBIDDEN') ? 'Owners only' : errorMessage(query.error)}
      </p>
      {hasCode(query.error, 'FORBIDDEN') && <p>Ask an owner of the shop for these figures.</p>}
      {!permanent && (
        <Button
          onClick={() => {
            void query.refetch();
          }}
        >
          Try again
        </Button>
      )}
    </div>
  );
}

const ToastContext = createContext<(message: string) => void>(() => undefined);

export function ToastProvider({ children }: { children: ReactNode }) {
  const [message, setMessage] = useState<{ text: string; id: number } | null>(null);
  const show = useMemo(() => {
    let timer: ReturnType<typeof setTimeout> | undefined;
    let id = 0;
    return (text: string) => {
      clearTimeout(timer);
      id += 1;
      setMessage({ text, id });
      timer = setTimeout(() => {
        setMessage(null);
      }, 6_000);
    };
  }, []);
  return (
    <ToastContext value={show}>
      {children}
      <div className="toast-area" role="status">
        {message && (
          <p key={message.id} className="toast">
            {message.text}
          </p>
        )}
      </div>
    </ToastContext>
  );
}

/** Says briefly what has just been saved. */
export function useToast() {
  return useContext(ToastContext);
}
