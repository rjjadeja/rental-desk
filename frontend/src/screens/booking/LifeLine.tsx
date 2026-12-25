import type { BookingDetail, BookingStatus } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { classes } from '../../components/ui';
import { formatDateTime } from '../../lib/dates';
import { STATUS_LABEL } from '../../lib/labels';

const PATH: BookingStatus[] = ['QUOTE', 'HOLD', 'CONFIRMED', 'HANDED_OVER', 'RETURNED', 'CLOSED'];

/** The way of a booking across the counter, and how far this one has come. */
export function LifeLine({ booking }: { booking: BookingDetail }) {
  const { shop } = useSession();
  const reached: Partial<Record<BookingStatus, string | null>> = {
    CONFIRMED: booking.confirmedAt,
    HANDED_OVER: booking.handedOverAt,
    RETURNED: booking.returnedAt,
    CLOSED: booking.closedAt,
    [booking.quote ? 'QUOTE' : 'HOLD']: booking.createdAt,
  };
  const stopped = booking.status === 'CANCELLED' || booking.status === 'EXPIRED';
  const steps = PATH.filter((step) => step !== 'QUOTE' || booking.quote);
  const at = steps.indexOf(booking.status);
  return (
    <ol className={classes('life-line', stopped && 'is-stopped')} aria-label="Progress">
      {steps.map((step, i) => {
        const time = reached[step];
        const done = stopped ? Boolean(time) : i <= at;
        const current = step === booking.status;
        return (
          <li
            key={step}
            className={classes(done && 'is-done', current && 'is-current')}
            aria-current={current ? 'step' : undefined}
          >
            <span className="life-name">{STATUS_LABEL[step]}</span>
            <span className="life-time">{time ? formatDateTime(time, shop.timezone) : ''}</span>
          </li>
        );
      })}
    </ol>
  );
}
