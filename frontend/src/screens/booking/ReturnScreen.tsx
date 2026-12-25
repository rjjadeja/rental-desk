import { useQuery } from '@tanstack/react-query';
import { type ReactNode, useState } from 'react';
import { Link, useParams } from 'react-router';
import { client, unwrap } from '../../api/client';
import { queries } from '../../api/queries';
import type { BookingDetail, PaymentMethod } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { MethodField, Money, MoneyField, StatusMark } from '../../components/domain';
import { ErrorNotice, QueryView } from '../../components/feedback';
import { Button, ButtonLink, classes, EmptyState, Field, PageHead } from '../../components/ui';
import { formatDateTime, formatTime, localDate, toInstant, today } from '../../lib/dates';
import { lateFeeRuleText, plural } from '../../lib/labels';
import { isMoneyInput, isPositive } from '../../lib/money';
import { PaymentDialog } from './actions';
import { DamageForm } from './DamageForm';
import { DamageList } from './DamageList';
import { SettlementSheet } from './Ledger';
import { useBookingMutation } from './useBookingMutation';

/** Taking items back: when they came, what is broken, and what goes back to the customer. */
export function ReturnScreen() {
  const { bookingId = '' } = useParams();
  const query = useQuery(queries.booking(bookingId));
  const reload = () => {
    void query.refetch();
  };
  return (
    <QueryView query={query} rows={8}>
      {(booking) =>
        ['HANDED_OVER', 'RETURNED', 'CLOSED'].includes(booking.status) ? (
          <Return booking={booking} reload={reload} />
        ) : (
          <EmptyState
            title={`${booking.reference} is not out`}
            action={<ButtonLink to={`/bookings/${booking.id}`}>Open the booking</ButtonLink>}
          >
            Only items that were handed over can be taken back.
          </EmptyState>
        )
      }
    </QueryView>
  );
}

function Return({ booking, reload }: { booking: BookingDetail; reload: () => void }) {
  const { shop } = useSession();
  const zone = shop.timezone;
  const isOut = booking.status === 'HANDED_OVER';
  const isBack = booking.status === 'RETURNED';
  return (
    <>
      <PageHead
        title={
          <>
            Return of {booking.reference}{' '}
            <StatusMark status={booking.status} overdue={booking.overdue} />
          </>
        }
        lead={
          <>
            <Link to={`/customers/${booking.customer.id}`}>{booking.customer.name}</Link> ·{' '}
            {booking.itemSummary}
          </>
        }
        actions={<ButtonLink to={`/bookings/${booking.id}`}>Open the booking</ButtonLink>}
      />
      <div className="booking-columns">
        <ol className="steps">
          <Step title="Take the items back" done={!isOut}>
            {isOut ? (
              <TakeBack booking={booking} reload={reload} />
            ) : (
              <p>
                Back {booking.returnedAt && formatDateTime(booking.returnedAt, zone)}, due{' '}
                {formatDateTime(booking.endAt, zone)}.{' '}
                {isPositive(booking.settlement.lateFee) ? (
                  <>
                    Late fee <Money amount={booking.settlement.lateFee} />.
                  </>
                ) : (
                  'No late fee.'
                )}
              </p>
            )}
          </Step>
          <Step
            title="Check for damage"
            done={booking.status === 'CLOSED'}
            waiting={isOut ? 'Opens once the items are back.' : null}
          >
            <DamageList booking={booking} />
            {booking.damageReports.length === 0 && !isBack && <p>No damage recorded.</p>}
            {booking.allowedActions.includes('ADD_DAMAGE') && (
              <DamageForm booking={booking} reload={reload} />
            )}
          </Step>
          <Step
            title="Settle the deposit"
            done={booking.status === 'CLOSED'}
            waiting={isOut ? 'Opens once the items are back.' : null}
          >
            {isBack ? (
              <Settle booking={booking} reload={reload} />
            ) : (
              <p>
                Closed {booking.closedAt && formatDateTime(booking.closedAt, zone)}.{' '}
                <Money amount={booking.settlement.depositRefunded} /> went back to the customer.
              </p>
            )}
          </Step>
        </ol>
        <div>
          <SettlementSheet booking={booking} />
        </div>
      </div>
    </>
  );
}

function Step({
  title,
  done,
  waiting,
  children,
}: {
  title: string;
  done: boolean;
  waiting?: string | null;
  children: ReactNode;
}) {
  return (
    <li className={classes('step', done && 'is-done', waiting && 'is-waiting')}>
      <h2>{title}</h2>
      {waiting ? <p className="muted">{waiting}</p> : children}
    </li>
  );
}

function TakeBack({ booking, reload }: { booking: BookingDetail; reload: () => void }) {
  const { shop, isOwner } = useSession();
  const zone = shop.timezone;
  const [when, setWhen] = useState<'now' | 'earlier'>('now');
  const [date, setDate] = useState(() => today(zone));
  const [time, setTime] = useState(() => formatTime(new Date().toISOString(), zone));
  const [note, setNote] = useState('');
  const [reduce, setReduce] = useState(false);
  const [amount, setAmount] = useState('0.00');
  const [reason, setReason] = useState('');
  // The report holds the only late fee that the server calculates before the return.
  const overdue = useQuery({ ...queries.overdue({ size: 100 }), enabled: booking.overdue });
  const estimate = overdue.data?.items.find((entry) => entry.booking.id === booking.id);

  const takeBack = useBookingMutation(
    booking.id,
    () =>
      unwrap(
        client.POST('/api/v1/bookings/{bookingId}/return', {
          params: { path: { bookingId: booking.id } },
          body: {
            ...(when === 'earlier' && { returnedAt: toInstant(date, time, zone) }),
            note: note.trim() || null,
            ...(reduce && { lateFeeOverride: { amount: amount.trim(), reason: reason.trim() } }),
          },
        }),
      ),
    'Items are back',
  );
  const incomplete =
    (when === 'earlier' && (!date || !time)) ||
    (reduce && (!isMoneyInput(amount) || reason.trim().length < 3));

  return (
    <form
      className="action-form"
      onSubmit={(event) => {
        event.preventDefault();
        if (!incomplete && !takeBack.isPending) takeBack.mutate();
      }}
    >
      <p>
        Due {formatDateTime(booking.endAt, zone)}.{' '}
        {lateFeeRuleText(booking.lateFeeRule, shop.currency)}.
      </p>
      {estimate && estimate.lateDays > 0 && (
        <p className="notice notice-warn">
          <strong>
            {plural(estimate.lateDays, 'day')} late. The fee is{' '}
            <Money amount={estimate.estimatedLateFee} /> if it comes back now.
          </strong>
        </p>
      )}
      <fieldset className="radio-row">
        <legend>When did the items come back?</legend>
        <label>
          <input
            type="radio"
            name="when"
            checked={when === 'now'}
            onChange={() => {
              setWhen('now');
            }}
          />
          Just now
        </label>
        <label>
          <input
            type="radio"
            name="when"
            checked={when === 'earlier'}
            onChange={() => {
              setWhen('earlier');
            }}
          />
          Earlier
        </label>
      </fieldset>
      {when === 'earlier' && (
        <div className="field-row">
          <Field label="Day">
            {(control) => (
              <input
                {...control}
                type="date"
                max={today(zone)}
                min={booking.handedOverAt ? localDate(booking.handedOverAt, zone) : undefined}
                value={date}
                onChange={(event) => {
                  setDate(event.target.value);
                }}
              />
            )}
          </Field>
          <Field label="Time">
            {(control) => (
              <input
                {...control}
                type="time"
                value={time}
                onChange={(event) => {
                  setTime(event.target.value);
                }}
              />
            )}
          </Field>
        </div>
      )}
      {booking.overdue && isOwner && (
        <label className="check-row">
          <input
            type="checkbox"
            checked={reduce}
            onChange={(event) => {
              setReduce(event.target.checked);
            }}
          />
          Charge a lower late fee
        </label>
      )}
      {booking.overdue && !isOwner && (
        <p className="muted">Only an owner can lower the late fee.</p>
      )}
      {reduce && (
        <div className="field-row">
          <MoneyField label="Late fee to charge" value={amount} onChange={setAmount} />
          <Field label="Reason">
            {(control) => (
              <input
                {...control}
                maxLength={300}
                value={reason}
                onChange={(event) => {
                  setReason(event.target.value);
                }}
              />
            )}
          </Field>
        </div>
      )}
      <Field label="Note" optional>
        {(control) => (
          <input
            {...control}
            maxLength={500}
            value={note}
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <ErrorNotice error={takeBack.error} onReload={reload} />
      <div>
        <Button type="submit" variant="primary" busy={takeBack.isPending} disabled={incomplete}>
          Take back all items
        </Button>
      </div>
    </form>
  );
}

function Settle({ booking, reload }: { booking: BookingDetail; reload: () => void }) {
  const { isOwner } = useSession();
  const { depositToRefund, depositToApply, shortfall } = booking.settlement;
  const [method, setMethod] = useState<PaymentMethod>('CASH');
  const [writeOff, setWriteOff] = useState(false);
  const [reason, setReason] = useState('');
  const [paying, setPaying] = useState(false);
  const short = isPositive(shortfall);
  const refund = isPositive(depositToRefund);
  const close = useBookingMutation(
    booking.id,
    () =>
      unwrap(
        client.POST('/api/v1/bookings/{bookingId}/close', {
          params: { path: { bookingId: booking.id } },
          body: {
            ...(refund && { refundMethod: method }),
            ...(short && writeOff && { writeOff: { reason: reason.trim() } }),
          },
        }),
      ),
    `${booking.reference} is settled and closed`,
  );
  const blocked = short && (!writeOff || reason.trim().length < 3);
  return (
    <>
      <form
        className="action-form"
        onSubmit={(event) => {
          event.preventDefault();
          if (!blocked && !close.isPending) close.mutate();
        }}
      >
        <p className="settle-line">
          {short ? (
            <>
              The deposit does not cover everything. <Money amount={shortfall} /> is still owed.
            </>
          ) : (
            <>
              Keep <Money amount={depositToApply} />, give back{' '}
              <strong>
                <Money amount={depositToRefund} />
              </strong>
              .
            </>
          )}
        </p>
        {refund && <MethodField label="Given back by" value={method} onChange={setMethod} />}
        {short && (
          <>
            <div>
              <Button
                onClick={() => {
                  setPaying(true);
                }}
              >
                Record a payment
              </Button>
            </div>
            {isOwner ? (
              <label className="check-row">
                <input
                  type="checkbox"
                  checked={writeOff}
                  onChange={(event) => {
                    setWriteOff(event.target.checked);
                  }}
                />
                Write off <Money amount={shortfall} />
              </label>
            ) : (
              <p className="muted">Or ask an owner to write it off.</p>
            )}
            {writeOff && (
              <Field label="Reason for the write off">
                {(control) => (
                  <input
                    {...control}
                    maxLength={300}
                    value={reason}
                    onChange={(event) => {
                      setReason(event.target.value);
                    }}
                  />
                )}
              </Field>
            )}
          </>
        )}
        <ErrorNotice error={close.error} onReload={reload} />
        <div>
          <Button type="submit" variant="primary" busy={close.isPending} disabled={blocked}>
            Settle and close
          </Button>
        </div>
      </form>
      {paying && (
        <PaymentDialog
          booking={booking}
          type="BALANCE"
          onClose={() => {
            setPaying(false);
          }}
          onReload={() => {
            setPaying(false);
            reload();
          }}
        />
      )}
    </>
  );
}
