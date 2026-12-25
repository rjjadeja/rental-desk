import { useQuery } from '@tanstack/react-query';
import type { CSSProperties } from 'react';
import { Link, useNavigate } from 'react-router';
import { errorMessage } from '../../api/errors';
import { queries } from '../../api/queries';
import type { AvailabilityCalendar, Item } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { UnitTag } from '../../components/domain';
import { Button, classes } from '../../components/ui';
import {
  addDays,
  dayParts,
  formatDate,
  formatDateTime,
  formatRange,
  positionInRange,
  today,
} from '../../lib/dates';
import { STATUS_LABEL } from '../../lib/labels';
import { type Block, packLanes } from './lanes';

interface Range {
  from: string;
  days: number;
}

/**
 * The wall planner. One group per item: how much is free on each day, then one row per unit,
 * or as many rows as counted stock needs so that no two bookings cover each other.
 */
export function Planner({
  items,
  range,
  linkItems = true,
}: {
  items: Pick<Item, 'id' | 'name'>[];
  range: Range;
  linkItems?: boolean;
}) {
  const { shop } = useSession();
  const zone = shop.timezone;
  const now = new Date().toISOString();
  const day = today(zone);
  const dates = Array.from({ length: range.days }, (_, i) => addDays(range.from, i));
  const showsToday = dates.includes(day);
  const style = {
    '--days': range.days,
    '--now': positionInRange(now, range.from, range.days, zone),
  } as CSSProperties;

  return (
    <div className="planner-scroll" role="region" aria-label="Availability calendar" tabIndex={0}>
      <div className={classes('planner', showsToday && 'has-now')} style={style}>
        <div className="planner-row planner-dates" aria-hidden="true">
          <span className="planner-label" />
          <div className="planner-track">
            {dates.map((date, i) => {
              const parts = dayParts(date);
              return (
                <span
                  key={date}
                  className={classes(
                    'planner-date',
                    parts.weekend && 'is-weekend',
                    date === day && 'is-today',
                  )}
                >
                  <small>{i === 0 || parts.day === 1 ? parts.month : parts.weekday}</small>
                  {parts.day}
                </span>
              );
            })}
          </div>
        </div>
        {items.map((item) => (
          <PlannerItem key={item.id} item={item} range={range} linked={linkItems} />
        ))}
      </div>
    </div>
  );
}

function PlannerItem({
  item,
  range,
  linked,
}: {
  item: Pick<Item, 'id' | 'name'>;
  range: Range;
  linked: boolean;
}) {
  const query = useQuery(
    queries.calendar(item.id, range.from, addDays(range.from, range.days - 1)),
  );
  return (
    <section className="planner-item" aria-label={item.name}>
      {query.data ? (
        <PlannerRows item={item} calendar={query.data} range={range} linked={linked} />
      ) : (
        <div className="planner-row planner-free">
          <span className="planner-label">{item.name}</span>
          <div className="planner-track">
            {query.isError ? (
              <span className="planner-message" role="alert">
                {errorMessage(query.error)}{' '}
                <Button
                  small
                  onClick={() => {
                    void query.refetch();
                  }}
                >
                  Try again
                </Button>
              </span>
            ) : (
              <span className="skeleton" />
            )}
          </div>
        </div>
      )}
    </section>
  );
}

function PlannerRows({
  item,
  calendar,
  range,
  linked,
}: {
  item: Pick<Item, 'id' | 'name'>;
  calendar: AvailabilityCalendar;
  range: Range;
  linked: boolean;
}) {
  const { shop } = useSession();
  const zone = shop.timezone;
  const day = today(zone);
  const navigate = useNavigate();
  const rows =
    calendar.kind === 'UNIQUE'
      ? calendar.units.map((unit) => ({
          key: unit.unitId,
          label: <UnitTag tag={unit.tag} condition={unit.condition} />,
          tag: unit.tag,
          blocks: calendar.blocks.filter((block) => block.unitId === unit.unitId),
        }))
      : packLanes(calendar.blocks).map((blocks, i) => ({
          key: String(i),
          label: i === 0 ? <span className="muted">Bookings</span> : null,
          tag: null,
          blocks,
        }));
  return (
    <>
      <div className="planner-row planner-free">
        <span className="planner-label">
          {linked ? <Link to={`/catalogue/${item.id}`}>{item.name}</Link> : item.name}
        </span>
        <div className="planner-track">
          {calendar.days.map(({ date, available, total }) => {
            const past = date < day;
            const level = available === 0 ? 'none' : available < total ? 'some' : 'all';
            return (
              // The same step is reachable by keyboard through "New booking".
              <button
                key={date}
                type="button"
                tabIndex={-1}
                disabled={past || available === 0}
                className={classes('planner-cell', `free-${level}`, past && 'is-past')}
                title={`${formatDate(date, zone)}: ${available} of ${total} free all day. Click to book.`}
                onClick={() => {
                  void navigate(`/bookings/new?item=${item.id}&from=${date}`);
                }}
              >
                {available}
                <span className="visually-hidden">
                  {' '}
                  of {total} free on {formatDate(date, zone)}
                </span>
              </button>
            );
          })}
        </div>
      </div>
      {rows.map((row) => (
        <div key={row.key} className="planner-row planner-lane">
          <span className="planner-label">{row.label}</span>
          <div className="planner-track">
            {row.blocks.map((block) => (
              <Bar
                key={`${block.bookingId}-${block.from}`}
                block={block}
                unitTag={row.tag}
                itemName={item.name}
                range={range}
                zone={zone}
              />
            ))}
          </div>
        </div>
      ))}
    </>
  );
}

function Bar({
  block,
  unitTag,
  itemName,
  range,
  zone,
}: {
  block: Block;
  unitTag: string | null;
  itemName: string;
  range: Range;
  zone: string;
}) {
  const at = (iso: string) => positionInRange(iso, range.from, range.days, zone);
  const start = at(block.from);
  const end = at(block.to);
  const rentalEnd = at(block.rentalEnd);
  const width = end - start;
  if (width <= 0) return null;
  const what = unitTag ? `${itemName} ${unitTag}` : `${block.quantity} × ${itemName}`;
  const status = block.overdue ? 'Overdue' : STATUS_LABEL[block.status];
  return (
    <Link
      to={`/bookings/${block.bookingId}`}
      className={classes(
        'bar',
        `bar-${block.status.toLowerCase()}`,
        block.overdue && 'is-overdue',
        start === 0 && 'is-cut-start',
        end === 1 && 'is-cut-end',
      )}
      style={
        {
          left: `${start * 100}%`,
          width: `${width * 100}%`,
          '--rental': `${((rentalEnd - start) / width) * 100}%`,
        } as CSSProperties
      }
      aria-label={`${block.reference}, ${block.customerName}, ${what}, ${formatRange(block.from, block.rentalEnd, zone)}, ${status}`}
    >
      <span className="bar-text">
        {block.unitId === null && <b>{block.quantity}</b>} {block.customerName}
      </span>
      <span className="bar-tip" aria-hidden="true">
        <strong>
          {block.reference} {block.customerName}
        </strong>
        <span>{what}</span>
        <span>
          {formatDateTime(block.from, zone)} to {formatDateTime(block.rentalEnd, zone)}
        </span>
        <span>
          {status}. Blocked until {formatDateTime(block.to, zone)}
        </span>
      </span>
    </Link>
  );
}

export function PlannerLegend() {
  return (
    <ul className="planner-legend" aria-label="Colours">
      {(['HOLD', 'CONFIRMED', 'HANDED_OVER', 'RETURNED', 'CLOSED'] as const).map((status) => (
        <li key={status}>
          <span className={`key bar-${status.toLowerCase()}`} />
          {STATUS_LABEL[status]}
        </li>
      ))}
      <li>
        <span className="key is-overdue" />
        Overdue
      </li>
      <li>
        <span className="key key-buffer" />
        Cleaning time
      </li>
    </ul>
  );
}
