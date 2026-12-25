import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, NavLink, useParams } from 'react-router';
import { queries } from '../../api/queries';
import type { UpcomingEntry } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { Money } from '../../components/domain';
import { QueryView } from '../../components/feedback';
import {
  ButtonLink,
  EmptyState,
  Field,
  PageHead,
  Pager,
  Panel,
  Segmented,
} from '../../components/ui';
import { addDays, addMonths, formatDateTime, formatMonth, today } from '../../lib/dates';
import { lateText } from '../../lib/labels';
import { Direction } from '../DashboardScreen';
import { RevenueChart } from './RevenueChart';

const REPORTS = {
  upcoming: { name: 'Upcoming', ownerOnly: false, View: Upcoming },
  overdue: { name: 'Overdue', ownerOnly: false, View: Overdue },
  revenue: { name: 'Revenue', ownerOnly: true, View: Revenue },
  utilisation: { name: 'Utilisation', ownerOnly: true, View: Utilisation },
} as const;

type ReportName = keyof typeof REPORTS;

export function ReportsScreen() {
  const { isOwner } = useSession();
  const { report } = useParams();
  const name: ReportName = report && report in REPORTS ? (report as ReportName) : 'upcoming';
  const { View, ownerOnly } = REPORTS[name];
  return (
    <>
      <PageHead title="Reports" />
      <nav className="chips" aria-label="Reports">
        {(Object.keys(REPORTS) as ReportName[])
          .filter((key) => isOwner || !REPORTS[key].ownerOnly)
          .map((key) => (
            <NavLink key={key} to={`/reports/${key}`} aria-current={key === name ? 'page' : false}>
              {REPORTS[key].name}
            </NavLink>
          ))}
      </nav>
      {ownerOnly && !isOwner ? (
        <EmptyState title="Owners only">Ask an owner of the shop for these figures.</EmptyState>
      ) : (
        <View />
      )}
    </>
  );
}

function Upcoming() {
  const { shop } = useSession();
  const [days, setDays] = useState('7');
  const [type, setType] = useState<UpcomingEntry['type'] | 'ALL'>('ALL');
  const [page, setPage] = useState(0);
  const query = useQuery(
    queries.upcoming({ days: Number(days), page, ...(type !== 'ALL' && { type }) }),
  );
  return (
    <>
      <div className="filters">
        <Segmented
          label="Period"
          value={days}
          options={[
            { value: '1', label: 'Next day' },
            { value: '7', label: '7 days' },
            { value: '30', label: '30 days' },
          ]}
          onChange={(value) => {
            setDays(value);
            setPage(0);
          }}
        />
        <Segmented
          label="Direction"
          value={type}
          options={[
            { value: 'ALL', label: 'Both' },
            { value: 'HANDOVER', label: 'Going out' },
            { value: 'RETURN', label: 'Coming back' },
          ]}
          onChange={(value) => {
            setType(value);
            setPage(0);
          }}
        />
      </div>
      <QueryView query={query}>
        {(data) =>
          data.items.length === 0 ? (
            <EmptyState title="Nothing planned in this period" />
          ) : (
            <>
              <div className="table-wrap">
                <table className="table table-cards">
                  <thead>
                    <tr>
                      <th scope="col">Booking</th>
                      <th scope="col">When</th>
                      <th scope="col">What</th>
                      <th scope="col">Customer</th>
                      <th scope="col">Items</th>
                    </tr>
                  </thead>
                  <tbody>
                    {data.items.map((entry) => (
                      <tr key={`${entry.type}-${entry.booking.id}`}>
                        <th scope="row">
                          <Link to={`/bookings/${entry.booking.id}`}>
                            {entry.booking.reference}
                          </Link>
                        </th>
                        <td data-label="When" className="nowrap">
                          {formatDateTime(entry.dueAt, shop.timezone)}
                          {entry.late && <span className="free-short"> not picked up</span>}
                        </td>
                        <td data-label="What">
                          <Direction type={entry.type} />
                        </td>
                        <td data-label="Customer">{entry.booking.customer.name}</td>
                        <td data-label="Items" className="cell-items">
                          {entry.booking.itemSummary}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <Pager {...data} noun="entries" onPage={setPage} />
            </>
          )
        }
      </QueryView>
    </>
  );
}

function Overdue() {
  const { shop } = useSession();
  const [page, setPage] = useState(0);
  const query = useQuery(queries.overdue({ page }));
  return (
    <QueryView query={query}>
      {(data) =>
        data.items.length === 0 ? (
          <EmptyState title="Everything is back on time" />
        ) : (
          <>
            <div className="table-wrap">
              <table className="table table-cards">
                <thead>
                  <tr>
                    <th scope="col">Booking</th>
                    <th scope="col">Customer</th>
                    <th scope="col">Items</th>
                    <th scope="col">Was due</th>
                    <th scope="col">Needed next for</th>
                    <th scope="col" className="number">
                      Late fee now
                    </th>
                    <th scope="col">
                      <span className="visually-hidden">Take back</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {data.items.map(({ booking, lateDays, estimatedLateFee, affectedBookings }) => (
                    <tr key={booking.id}>
                      <th scope="row">
                        <Link to={`/bookings/${booking.id}`}>{booking.reference}</Link>
                      </th>
                      <td data-label="Customer">
                        {booking.customer.name}
                        <span className="muted block">{booking.customer.phone}</span>
                      </td>
                      <td data-label="Items" className="cell-items">
                        {booking.itemSummary}
                      </td>
                      <td data-label="Was due">
                        {formatDateTime(booking.endAt, shop.timezone)}
                        <span className="free-short block">{lateText(lateDays)}</span>
                      </td>
                      <td data-label="Needed next for">
                        {affectedBookings.length === 0 && <span className="muted">Nobody yet</span>}
                        {affectedBookings.map((next) => (
                          <span key={next.id} className="block">
                            <Link to={`/bookings/${next.id}`}>{next.reference}</Link>,{' '}
                            {formatDateTime(next.startAt, shop.timezone)}
                          </span>
                        ))}
                      </td>
                      <td data-label="Late fee now" className="number">
                        <Money amount={estimatedLateFee} />
                      </td>
                      <td className="number">
                        <ButtonLink small to={`/bookings/${booking.id}/return`}>
                          Take back
                        </ButtonLink>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pager {...data} noun="bookings" onPage={setPage} />
          </>
        )
      }
    </QueryView>
  );
}

function Revenue() {
  const { shop } = useSession();
  const [months, setMonths] = useState('6');
  const to = today(shop.timezone).slice(0, 7);
  const query = useQuery(queries.revenue(addMonths(to, 1 - Number(months)), to));
  return (
    <>
      <div className="filters">
        <Segmented
          label="Period"
          value={months}
          options={[
            { value: '6', label: '6 months' },
            { value: '12', label: '12 months' },
          ]}
          onChange={setMonths}
        />
      </div>
      <QueryView query={query} rows={6}>
        {(report) => (
          <Panel
            title="Money earned by month"
            aside={
              <span className="headline-figure">
                <Money amount={report.totals.total} />
              </span>
            }
          >
            <RevenueChart report={report} />
            <div className="table-wrap">
              <table className="table">
                <thead>
                  <tr>
                    <th scope="col">Month</th>
                    <th scope="col" className="number">
                      Rent received
                    </th>
                    <th scope="col" className="number">
                      Kept from deposits
                    </th>
                    <th scope="col" className="number">
                      Total
                    </th>
                    <th scope="col" className="number">
                      Late fees charged
                    </th>
                    <th scope="col" className="number">
                      Damage charged
                    </th>
                    <th scope="col" className="number">
                      Closed
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {report.months.map((month) => (
                    <FigureRow key={month.month} name={formatMonth(month.month)} figures={month} />
                  ))}
                </tbody>
                <tfoot>
                  <FigureRow name="All months" figures={report.totals} />
                </tfoot>
              </table>
            </div>
            <p className="hint">
              Late fees and damage are listed for information. They are part of the total once they
              are paid or taken from a deposit.
            </p>
          </Panel>
        )}
      </QueryView>
    </>
  );
}

function FigureRow({
  name,
  figures,
}: {
  name: string;
  figures: {
    rentalReceived: string;
    depositRetained: string;
    total: string;
    lateFeesCharged: string;
    damageCharged: string;
    bookingsClosed: number;
  };
}) {
  return (
    <tr>
      <th scope="row" className="nowrap">
        {name}
      </th>
      {[figures.rentalReceived, figures.depositRetained].map((amount, i) => (
        <td key={i} className="number">
          <Money amount={amount} />
        </td>
      ))}
      <td className="number">
        <strong>
          <Money amount={figures.total} />
        </strong>
      </td>
      {[figures.lateFeesCharged, figures.damageCharged].map((amount, i) => (
        <td key={i} className="number">
          <Money amount={amount} />
        </td>
      ))}
      <td className="number">{figures.bookingsClosed}</td>
    </tr>
  );
}

function Utilisation() {
  const { shop } = useSession();
  const day = today(shop.timezone);
  const [from, setFrom] = useState(addDays(day, -29));
  const [to, setTo] = useState(day);
  const [page, setPage] = useState(0);
  const valid = from !== '' && to !== '' && from <= to;
  const query = useQuery({ ...queries.utilisation(from, to, page), enabled: valid });
  const field = (label: string, value: string, set: (date: string) => void) => (
    <Field label={label}>
      {(control) => (
        <input
          {...control}
          type="date"
          value={value}
          onChange={(event) => {
            set(event.target.value);
            setPage(0);
          }}
        />
      )}
    </Field>
  );
  return (
    <>
      <div className="filters">
        {field('From', from, setFrom)}
        {field('To', to, setTo)}
      </div>
      {!valid ? (
        <EmptyState title="Choose a period that ends after it starts" />
      ) : (
        <QueryView query={query}>
          {(data) =>
            data.items.length === 0 ? (
              <EmptyState title="No items to measure" />
            ) : (
              <Panel title="Share of time each item was rented out">
                <div className="table-wrap">
                  <table className="table utilisation">
                    <thead>
                      <tr>
                        <th scope="col">Item</th>
                        <th scope="col">Rented out</th>
                        <th scope="col" className="number">
                          Bookings
                        </th>
                        <th scope="col" className="number">
                          Stock
                        </th>
                      </tr>
                    </thead>
                    <tbody>
                      {data.items.map((entry) => (
                        <tr key={entry.itemId}>
                          <th scope="row">
                            <Link to={`/catalogue/${entry.itemId}`}>{entry.itemName}</Link>
                          </th>
                          <td>
                            <span className="meter">
                              <span className="meter-track" aria-hidden="true">
                                <span style={{ width: `${entry.utilisationPercent}%` }} />
                              </span>
                              {entry.utilisationPercent.toFixed(1)}%
                            </span>
                          </td>
                          <td className="number">{entry.bookings}</td>
                          <td className="number">{entry.capacity}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
                <Pager {...data} noun="items" onPage={setPage} />
              </Panel>
            )
          }
        </QueryView>
      )}
    </>
  );
}
