import { useQuery } from '@tanstack/react-query';
import { type ReactNode, useState } from 'react';
import { Link, useParams } from 'react-router';
import { client, unwrap } from '../../api/client';
import { queries } from '../../api/queries';
import type { BookingAction, BookingDetail, BookingLine } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { Money, StatusMark, UnitTag } from '../../components/domain';
import { ErrorNotice, QueryView } from '../../components/feedback';
import { Button, ButtonLink, PageHead, Pager, Panel } from '../../components/ui';
import { formatDateTime, formatRelative } from '../../lib/dates';
import { historyLabel, lateFeeRuleText, plural, SOURCE_LABEL } from '../../lib/labels';
import { isPositive } from '../../lib/money';
import {
  CancelDialog,
  ConfirmDialog,
  depositDue,
  EditQuoteDialog,
  HandoverDialog,
  NotesDialog,
  PaymentDialog,
  UnitsDialog,
} from './actions';
import { DamageList } from './DamageList';
import { Ledger, SettlementSheet } from './Ledger';
import { LifeLine } from './LifeLine';
import { useBookingMutation } from './useBookingMutation';

type Open =
  | { name: 'confirm' | 'handover' | 'cancel' | 'notes' | 'edit' | 'balance' | 'deposit' }
  | { name: 'units'; line: BookingLine };

export function BookingScreen() {
  const { bookingId = '' } = useParams();
  const query = useQuery(queries.booking(bookingId));
  return (
    <QueryView query={query} rows={8}>
      {(booking) => (
        <Booking
          booking={booking}
          reload={() => {
            void query.refetch();
          }}
        />
      )}
    </QueryView>
  );
}

function Booking({ booking, reload }: { booking: BookingDetail; reload: () => void }) {
  const { shop } = useSession();
  const zone = shop.timezone;
  const [open, setOpen] = useState<Open | null>(null);
  const close = () => {
    setOpen(null);
  };
  const dialog = {
    booking,
    onClose: close,
    onReload: () => {
      close();
      reload();
    },
  };
  const can = (action: BookingAction) => booking.allowedActions.includes(action);
  const isQuote = booking.status === 'QUOTE';

  return (
    <>
      <PageHead
        title={
          <>
            {booking.reference} <StatusMark status={booking.status} overdue={booking.overdue} />
          </>
        }
        lead={
          <>
            <Link to={`/customers/${booking.customer.id}`}>{booking.customer.name}</Link>
            {booking.customer.phone && <> · {booking.customer.phone}</>} ·{' '}
            {SOURCE_LABEL[booking.source]}
          </>
        }
        actions={
          <>
            {can('EDIT') && isQuote && (
              <Button
                onClick={() => {
                  setOpen({ name: 'edit' });
                }}
              >
                Edit quote
              </Button>
            )}
            {can('CANCEL') && (
              <Button
                variant="quiet"
                onClick={() => {
                  setOpen({ name: 'cancel' });
                }}
              >
                {isQuote ? 'Decline' : 'Cancel booking'}
              </Button>
            )}
          </>
        }
      />

      <LifeLine booking={booking} />
      <NextStep booking={booking} can={can} onOpen={setOpen} reload={reload} />

      <div className="booking-columns">
        <div>
          <Panel
            title="Items"
            aside={
              <span className="muted">
                {formatDateTime(booking.startAt, zone)} to {formatDateTime(booking.endAt, zone)},{' '}
                {plural(booking.rentalDays, 'day')}
              </span>
            }
          >
            <Lines
              booking={booking}
              onUnits={
                can('REASSIGN_UNITS')
                  ? (line) => {
                      setOpen({ name: 'units', line });
                    }
                  : null
              }
            />
          </Panel>

          <DamageList booking={booking} />

          {booking.quote?.sourceText && (
            <Panel title="What the customer wrote">
              <blockquote className="source-text">{booking.quote.sourceText}</blockquote>
            </Panel>
          )}

          <Panel
            title="Notes for the team"
            aside={
              can('EDIT') && (
                <Button
                  small
                  variant="quiet"
                  onClick={() => {
                    setOpen({ name: 'notes' });
                  }}
                >
                  {booking.notes ? 'Edit notes' : 'Add notes'}
                </Button>
              )
            }
          >
            <p className={booking.notes ? 'prose' : 'muted'}>{booking.notes ?? 'No notes.'}</p>
          </Panel>

          <History bookingId={booking.id} />
        </div>

        <div>
          <Ledger booking={booking} />
          <SettlementSheet booking={booking} />
          <p className="hint">Late fee: {lateFeeRuleText(booking.lateFeeRule, shop.currency)}.</p>
        </div>
      </div>

      {open?.name === 'confirm' && <ConfirmDialog {...dialog} />}
      {open?.name === 'handover' && <HandoverDialog {...dialog} />}
      {open?.name === 'cancel' && <CancelDialog {...dialog} />}
      {open?.name === 'notes' && <NotesDialog {...dialog} />}
      {open?.name === 'edit' && <EditQuoteDialog {...dialog} />}
      {open?.name === 'balance' && <PaymentDialog {...dialog} type="BALANCE" />}
      {open?.name === 'deposit' && <PaymentDialog {...dialog} type="DEPOSIT_IN" />}
      {open?.name === 'units' && <UnitsDialog {...dialog} line={open.line} />}
    </>
  );
}

/** Says what has to happen now, with the button that does it. */
function NextStep({
  booking,
  can,
  onOpen,
  reload,
}: {
  booking: BookingDetail;
  can: (action: BookingAction) => boolean;
  onOpen: (open: Open) => void;
  reload: () => void;
}) {
  const { shop } = useSession();
  const zone = shop.timezone;
  const accept = useBookingMutation(
    booking.id,
    () =>
      unwrap(
        client.POST('/api/v1/quotes/{quoteId}/accept', {
          params: { path: { quoteId: booking.id } },
        }),
      ),
    'Quote accepted, the items are on hold',
  );
  const deposit = depositDue(booking);
  const depositOpen = isPositive(deposit);
  const balanceOpen = isPositive(booking.settlement.outstanding);
  const openTo = (name: Exclude<Open['name'], 'units'>) => () => {
    onOpen({ name });
  };
  const balanceButton = can('ADD_PAYMENT') && balanceOpen && (
    <Button onClick={openTo('balance')}>Record balance</Button>
  );

  let text: ReactNode = null;
  let buttons: ReactNode = null;
  if (booking.status === 'QUOTE') {
    const short = booking.lines.filter((line) => line.availableNow === false);
    text = (
      <>
        <strong>Waiting for the customer.</strong> The quote is valid until{' '}
        {booking.validUntil && formatDateTime(booking.validUntil, zone)}. Nothing is reserved yet.
        {short.length > 0 && (
          <span className="free-short">
            {' '}
            Taken for these dates now: {short.map((line) => line.itemName).join(', ')}.
          </span>
        )}
      </>
    );
    buttons = can('ACCEPT') && (
      <Button
        variant="primary"
        busy={accept.isPending}
        onClick={() => {
          accept.mutate();
        }}
      >
        Customer accepts
      </Button>
    );
  } else if (booking.status === 'HOLD') {
    text = (
      <>
        <strong>
          Take the advance of <Money amount={booking.advanceDue} />
        </strong>{' '}
        to confirm. The hold runs out{' '}
        {booking.holdExpiresAt && formatRelative(booking.holdExpiresAt)}
        {booking.holdExpiresAt && ` (${formatDateTime(booking.holdExpiresAt, zone)})`}.
      </>
    );
    buttons = can('CONFIRM') && (
      <Button variant="primary" onClick={openTo('confirm')}>
        Record advance
      </Button>
    );
  } else if (booking.status === 'CONFIRMED') {
    text = depositOpen ? (
      <>
        <strong>
          Take the deposit of <Money amount={deposit} />
        </strong>{' '}
        before the handover on {formatDateTime(booking.startAt, zone)}.
      </>
    ) : (
      <>
        <strong>Ready to hand over</strong> on {formatDateTime(booking.startAt, zone)}. The deposit
        is in.
      </>
    );
    buttons = (
      <>
        {balanceButton}
        {depositOpen && can('ADD_PAYMENT') && (
          <Button variant="primary" onClick={openTo('deposit')}>
            Take deposit
          </Button>
        )}
        {can('HANDOVER') && !depositOpen && (
          <Button variant="primary" onClick={openTo('handover')}>
            Hand over
          </Button>
        )}
      </>
    );
  } else if (booking.status === 'HANDED_OVER') {
    text = booking.overdue ? (
      <>
        <strong>Should be back.</strong> It was due {formatDateTime(booking.endAt, zone)},{' '}
        {formatRelative(booking.endAt)}.
      </>
    ) : (
      <>
        <strong>With the customer.</strong> Due back {formatDateTime(booking.endAt, zone)}.
      </>
    );
    buttons = (
      <>
        {balanceButton}
        {can('RETURN') && (
          <ButtonLink variant="primary" to={`/bookings/${booking.id}/return`}>
            Take back
          </ButtonLink>
        )}
      </>
    );
  } else if (booking.status === 'RETURNED') {
    text = (
      <>
        <strong>Settle the deposit.</strong> Check for damage, then give back what is left.
      </>
    );
    buttons = (
      <>
        {balanceButton}
        {can('CLOSE') && (
          <ButtonLink variant="primary" to={`/bookings/${booking.id}/return`}>
            Check and settle
          </ButtonLink>
        )}
      </>
    );
  } else if (booking.status === 'CANCELLED') {
    text = <>Cancelled. {booking.cancelReason}</>;
  } else if (booking.status === 'EXPIRED') {
    text = <>Ran out before it was {booking.holdExpiresAt ? 'confirmed' : 'accepted'}.</>;
  }
  if (!text) return null;
  return (
    <section className="next-step" aria-label="Next step">
      <p>{text}</p>
      {buttons && <div className="actions">{buttons}</div>}
      <ErrorNotice error={accept.error} onReload={reload} />
    </section>
  );
}

function Lines({
  booking,
  onUnits,
}: {
  booking: BookingDetail;
  onUnits: ((line: BookingLine) => void) | null;
}) {
  return (
    <div className="table-wrap">
      <table className="table lines">
        <thead>
          <tr>
            <th scope="col">Item</th>
            <th scope="col" className="number">
              Per day
            </th>
            <th scope="col" className="number">
              Rent
            </th>
          </tr>
        </thead>
        <tbody>
          {booking.lines.map((line) => (
            <tr key={line.id}>
              <th scope="row">
                <span className="quantity">{line.quantity}</span> {line.itemName}
                {line.availableNow === false && <span className="free-short"> taken now</span>}
                {line.units.length > 0 && (
                  <span className="tags">
                    {line.units.map((unit) => (
                      <UnitTag key={unit.unitId} tag={unit.tag} condition={unit.condition} />
                    ))}
                    {onUnits && (
                      <Button
                        small
                        variant="quiet"
                        aria-label={`Change units of ${line.itemName}`}
                        onClick={() => {
                          onUnits(line);
                        }}
                      >
                        Change
                      </Button>
                    )}
                  </span>
                )}
              </th>
              <td className="number">
                <Money amount={line.rate} />
              </td>
              <td className="number">
                <Money amount={line.lineTotal} />
              </td>
            </tr>
          ))}
        </tbody>
        <tfoot>
          <tr>
            <th scope="row">Rent for {plural(booking.rentalDays, 'day')}</th>
            <td className="number">
              <Money amount={booking.dailyTotal} />
            </td>
            <td className="number">
              <Money amount={booking.rentalTotal} />
            </td>
          </tr>
        </tfoot>
      </table>
    </div>
  );
}

function History({ bookingId }: { bookingId: string }) {
  const { shop } = useSession();
  const [page, setPage] = useState(0);
  const query = useQuery(queries.history(bookingId, page));
  return (
    <Panel title="History">
      <QueryView query={query}>
        {(data) => (
          <>
            <ol className="history">
              {data.items.map((entry) => (
                <li key={entry.id}>
                  <time dateTime={entry.createdAt}>
                    {formatDateTime(entry.createdAt, shop.timezone)}
                  </time>
                  <span>{historyLabel(entry.action)}</span>
                  <span className="muted">
                    {entry.actorType === 'PUBLIC'
                      ? 'on the shop page'
                      : entry.actorType === 'SYSTEM'
                        ? 'automatically'
                        : entry.actorName}
                  </span>
                </li>
              ))}
            </ol>
            <Pager {...data} noun="entries" onPage={setPage} />
          </>
        )}
      </QueryView>
    </Panel>
  );
}
