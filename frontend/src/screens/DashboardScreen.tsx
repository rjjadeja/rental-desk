import { useQuery } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { queries } from '../api/queries';
import type { BookingSummary, OverdueEntry, UpcomingEntry } from '../api/types';
import { useSession } from '../auth/AuthProvider';
import { Money } from '../components/domain';
import { QueryView } from '../components/feedback';
import { ButtonLink, classes, EmptyState, PageHead, Panel } from '../components/ui';
import {
  formatDate,
  formatLongDate,
  formatRelative,
  formatTime,
  localDate,
  today,
} from '../lib/dates';
import { lateText, plural, SOURCE_LABEL } from '../lib/labels';

/** The day sheet of the counter: who comes in today, for what, and who should have come. */
export function DashboardScreen() {
  const { shop } = useSession();
  const zone = shop.timezone;
  const day = today(zone);
  const upcoming = useQuery(queries.upcoming({ days: 7, size: 100 }));
  const overdue = useQuery(queries.overdue({ size: 10 }));
  const items = useQuery(queries.items({ size: 1 }));
  const isNewShop = items.data?.totalItems === 0;

  return (
    <>
      <PageHead
        title={formatLongDate(day)}
        lead={
          <QueryLead
            upcoming={upcoming.data?.items}
            overdue={overdue.data?.totalItems}
            day={day}
            zone={zone}
          />
        }
        actions={
          <>
            <ButtonLink to="/enquiries/new">Paste enquiry</ButtonLink>
            <ButtonLink to="/bookings/new" variant="primary">
              New booking
            </ButtonLink>
          </>
        }
      />
      {isNewShop && (
        <EmptyState
          title="Your counter is ready"
          action={
            <ButtonLink to="/catalogue" variant="primary">
              Add the first item
            </ButtonLink>
          }
        >
          Start with what you rent out. Bookings, the calendar and your shop page build on it.
        </EmptyState>
      )}
      <div className="day-sheet">
        <div>
          <QueryView query={overdue}>
            {(page) =>
              page.items.length > 0 ? (
                <section className="late-board" aria-label="Overdue">
                  <h2>Should be back already</h2>
                  <ul>
                    {page.items.map((entry) => (
                      <LateRow key={entry.booking.id} entry={entry} />
                    ))}
                  </ul>
                </section>
              ) : null
            }
          </QueryView>
          <QueryView query={upcoming} rows={6}>
            {(page) => {
              const isToday = (entry: UpcomingEntry) => localDate(entry.dueAt, zone) <= day;
              const current = page.items.filter(isToday);
              const later = page.items.filter((entry) => !isToday(entry));
              return (
                <>
                  <div className="counter-columns">
                    <CounterColumn
                      title="Going out today"
                      empty="Nobody picks up today."
                      entries={current.filter((entry) => entry.type === 'HANDOVER')}
                    />
                    <CounterColumn
                      title="Coming back today"
                      empty="Nothing is due back today."
                      entries={current.filter((entry) => entry.type === 'RETURN')}
                    />
                  </div>
                  <Panel title="Next 7 days">
                    {later.length === 0 ? (
                      <p className="muted">Nothing planned after today.</p>
                    ) : (
                      <NextDays entries={later} />
                    )}
                  </Panel>
                </>
              );
            }}
          </QueryView>
        </div>
        <div>
          <Waiting
            title="Quotes to answer"
            status="QUOTE"
            empty="No open quotes. New requests from the shop page land here."
            note={(booking) => SOURCE_LABEL[booking.source]}
          />
          <Waiting
            title="Holds waiting for an advance"
            status="HOLD"
            empty="No open holds."
            note={(booking) =>
              booking.holdExpiresAt ? `Runs out ${formatRelative(booking.holdExpiresAt)}` : ''
            }
          />
        </div>
      </div>
    </>
  );
}

function QueryLead({
  upcoming,
  overdue,
  day,
  zone,
}: {
  upcoming: UpcomingEntry[] | undefined;
  overdue: number | undefined;
  day: string;
  zone: string;
}) {
  if (!upcoming || overdue === undefined) return <>Reading the day sheet</>;
  const current = upcoming.filter((entry) => localDate(entry.dueAt, zone) <= day);
  const out = current.filter((entry) => entry.type === 'HANDOVER').length;
  return (
    <>
      {out} going out, {current.length - out} coming back, {overdue} overdue
    </>
  );
}

function LateRow({ entry }: { entry: OverdueEntry }) {
  const { booking, affectedBookings } = entry;
  return (
    <li>
      <div>
        <Link to={`/bookings/${booking.id}`}>{booking.customer.name}</Link>{' '}
        <span className="muted">{booking.reference}</span>
        <p>{booking.itemSummary}</p>
        {affectedBookings.length > 0 && (
          <p className="late-next">
            Needed next for{' '}
            {affectedBookings.map((next, i) => (
              <span key={next.id}>
                {i > 0 && ', '}
                <Link to={`/bookings/${next.id}`}>{next.reference}</Link> ({next.itemName})
              </span>
            ))}
          </p>
        )}
      </div>
      <div className="late-figures">
        <strong>{lateText(entry.lateDays)}</strong>
        <span>
          Fee now <Money amount={entry.estimatedLateFee} />
        </span>
      </div>
      <ButtonLink small to={`/bookings/${booking.id}/return`}>
        Take back
      </ButtonLink>
    </li>
  );
}

function CounterColumn({
  title,
  entries,
  empty,
}: {
  title: string;
  entries: UpcomingEntry[];
  empty: string;
}) {
  const { shop } = useSession();
  return (
    <Panel title={title} aside={<span className="count">{entries.length}</span>}>
      {entries.length === 0 ? (
        <p className="muted">{empty}</p>
      ) : (
        <ul className="slips">
          {entries.map(({ booking, dueAt, late, type }) => (
            <li key={booking.id} className={classes('slip', late && 'is-late')}>
              <Link to={`/bookings/${booking.id}`}>
                <time dateTime={dueAt}>{formatTime(dueAt, shop.timezone)}</time>
                <span className="slip-body">
                  <strong>{booking.customer.name}</strong>
                  <span>{booking.itemSummary}</span>
                  {late && type === 'HANDOVER' && (
                    <span className="slip-late">
                      Not picked up yet, was due {formatRelative(dueAt)}
                    </span>
                  )}
                </span>
                <span className="muted">{booking.reference}</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </Panel>
  );
}

function NextDays({ entries }: { entries: UpcomingEntry[] }) {
  const { shop } = useSession();
  const zone = shop.timezone;
  return (
    <div className="table-wrap">
      <table className="table table-cards">
        <thead className="visually-hidden">
          <tr>
            <th scope="col">When</th>
            <th scope="col">What</th>
            <th scope="col">Customer</th>
            <th scope="col">Items</th>
          </tr>
        </thead>
        <tbody>
          {entries.map((entry) => (
            <tr key={`${entry.type}-${entry.booking.id}`}>
              <td className="nowrap" data-label="When">
                <span>
                  {formatDate(localDate(entry.dueAt, zone), zone)}{' '}
                  <span className="muted">{formatTime(entry.dueAt, zone)}</span>
                </span>
              </td>
              <td className="nowrap" data-label="What">
                <Direction type={entry.type} />
              </td>
              <td className="nowrap" data-label="Customer">
                <Link to={`/bookings/${entry.booking.id}`}>{entry.booking.customer.name}</Link>
              </td>
              <td className="cell-items" data-label="Items">
                {entry.booking.itemSummary}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function Direction({ type }: { type: UpcomingEntry['type'] }) {
  return type === 'HANDOVER' ? (
    <span className="direction direction-out">Out</span>
  ) : (
    <span className="direction direction-in">Back</span>
  );
}

function Waiting({
  title,
  status,
  empty,
  note,
}: {
  title: string;
  status: 'QUOTE' | 'HOLD';
  empty: string;
  note: (booking: BookingSummary) => ReactNode;
}) {
  const { shop } = useSession();
  const zone = shop.timezone;
  const query = useQuery(queries.bookings({ status: [status], size: 5 }));
  return (
    <Panel
      title={title}
      aside={
        query.data &&
        query.data.totalItems > query.data.items.length && (
          <Link to={`/bookings?status=${status}`}>{plural(query.data.totalItems, 'booking')}</Link>
        )
      }
    >
      <QueryView query={query} rows={2}>
        {(page) =>
          page.items.length === 0 ? (
            <p className="muted">{empty}</p>
          ) : (
            <ul className="waiting">
              {page.items.map((booking) => (
                <li key={booking.id}>
                  <Link to={`/bookings/${booking.id}`}>
                    <span className="waiting-head">
                      <strong>{booking.customer.name}</strong>
                      <Money amount={booking.rentalTotal} />
                    </span>
                    <span>{booking.itemSummary}</span>
                    <span className="muted">
                      {formatDate(localDate(booking.startAt, zone), zone)} to{' '}
                      {formatDate(localDate(booking.endAt, zone), zone)} · {note(booking)}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
          )
        }
      </QueryView>
    </Panel>
  );
}
