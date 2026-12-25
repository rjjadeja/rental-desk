import { useQuery } from '@tanstack/react-query';
import { type ReactNode, useState } from 'react';
import { client, unwrap } from '../../api/client';
import { queries } from '../../api/queries';
import type { BookingDetail, BookingLine, PaymentMethod } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { MethodField, Money, MoneyField, UnitTag } from '../../components/domain';
import { ErrorNotice } from '../../components/feedback';
import { Button, classes, Dialog, Field } from '../../components/ui';
import { formatDateTime } from '../../lib/dates';
import { useIdempotencyKeys } from '../../lib/idempotency';
import { isMoneyInput, isPositive, remaining } from '../../lib/money';
import {
  newLine,
  openPoints,
  type OrderDraft,
  periodFrom,
  periodInstants,
  toRequest,
} from '../order/draft';
import {
  CustomerFields,
  OpenPoints,
  OrderLines,
  OrderTotals,
  PeriodFields,
} from '../order/OrderFields';
import { useBookingMutation } from './useBookingMutation';

interface DialogProps {
  booking: BookingDetail;
  onClose: () => void;
  onReload: () => void;
}

const AMOUNT_ERROR = 'Write an amount such as 1650 or 1650.50.';

function ActionForm({
  children,
  error,
  onReload,
  onSubmit,
  submit,
  busy,
  disabled,
  danger,
}: {
  children: ReactNode;
  error: unknown;
  onReload: () => void;
  onSubmit: () => void;
  submit: ReactNode;
  busy: boolean;
  disabled?: boolean;
  danger?: boolean;
}) {
  return (
    <form
      className="action-form"
      onSubmit={(event) => {
        event.preventDefault();
        if (!busy && !disabled) onSubmit();
      }}
    >
      {children}
      <ErrorNotice error={error} onReload={onReload} />
      <div className="dialog-foot">
        <Button
          type="submit"
          variant={danger ? 'danger' : 'primary'}
          busy={busy}
          disabled={disabled}
        >
          {submit}
        </Button>
      </div>
    </form>
  );
}

function ReferenceField({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  return (
    <Field label="Payment reference" optional>
      {(control) => (
        <input
          {...control}
          maxLength={100}
          value={value}
          onChange={(event) => {
            onChange(event.target.value);
          }}
        />
      )}
    </Field>
  );
}

export function ConfirmDialog({ booking, onClose, onReload }: DialogProps) {
  const [amount, setAmount] = useState(booking.advanceDue);
  const [method, setMethod] = useState<PaymentMethod>('CASH');
  const [reference, setReference] = useState('');
  const keys = useIdempotencyKeys();
  const valid = isMoneyInput(amount);
  const confirm = useBookingMutation(
    booking.id,
    () => {
      const paid = isPositive(amount);
      const body = {
        advance: {
          amount: amount.trim(),
          ...(paid && { method, reference: reference.trim() || null }),
        },
      };
      return unwrap(
        client.POST('/api/v1/bookings/{bookingId}/confirm', {
          params: {
            path: { bookingId: booking.id },
            header: { 'Idempotency-Key': keys.keyFor(body) },
          },
          body,
        }),
      );
    },
    `${booking.reference} is confirmed`,
    onClose,
  );
  return (
    <Dialog title="Record the advance" onClose={onClose}>
      <ActionForm
        error={confirm.error}
        onReload={onReload}
        busy={confirm.isPending}
        disabled={!valid}
        submit="Record and confirm"
        onSubmit={() => {
          confirm.mutate();
        }}
      >
        <MoneyField
          label="Advance received"
          value={amount}
          onChange={setAmount}
          error={valid ? null : AMOUNT_ERROR}
          hint={
            <>
              At least <Money amount={booking.advanceDue} />, at most{' '}
              <Money amount={booking.rentalTotal} />
            </>
          }
        />
        <MethodField value={method} onChange={setMethod} />
        <ReferenceField value={reference} onChange={setReference} />
      </ActionForm>
    </Dialog>
  );
}

export function depositDue(booking: BookingDetail): string {
  return remaining(booking.depositTotal, booking.settlement.depositReceived);
}

export function PaymentDialog({
  booking,
  type: initial,
  onClose,
  onReload,
}: DialogProps & { type: 'BALANCE' | 'DEPOSIT_IN' }) {
  const due = { BALANCE: booking.settlement.outstanding, DEPOSIT_IN: depositDue(booking) };
  const [amount, setAmount] = useState(due[initial]);
  const [method, setMethod] = useState<PaymentMethod>('CASH');
  const [reference, setReference] = useState('');
  const keys = useIdempotencyKeys();
  const valid = isMoneyInput(amount) && isPositive(amount);
  const pay = useBookingMutation(
    booking.id,
    () => {
      const body = {
        type: initial,
        amount: amount.trim(),
        method,
        reference: reference.trim() || null,
      };
      return unwrap(
        client.POST('/api/v1/bookings/{bookingId}/payments', {
          params: {
            path: { bookingId: booking.id },
            header: { 'Idempotency-Key': keys.keyFor(body) },
          },
          body,
        }),
      );
    },
    initial === 'BALANCE' ? 'Balance recorded' : 'Deposit recorded',
    onClose,
  );
  return (
    <Dialog
      title={initial === 'BALANCE' ? 'Record the balance' : 'Take the deposit'}
      onClose={onClose}
    >
      <ActionForm
        error={pay.error}
        onReload={onReload}
        busy={pay.isPending}
        disabled={!valid}
        submit="Record payment"
        onSubmit={() => {
          pay.mutate();
        }}
      >
        <MoneyField
          label="Amount received"
          value={amount}
          onChange={setAmount}
          error={valid ? null : AMOUNT_ERROR}
          hint={
            <>
              <Money amount={due[initial]} /> is due
              {initial === 'DEPOSIT_IN' && '. It goes back to the customer after the return.'}
            </>
          }
        />
        <MethodField value={method} onChange={setMethod} />
        <ReferenceField value={reference} onChange={setReference} />
      </ActionForm>
    </Dialog>
  );
}

export function HandoverDialog({ booking, onClose, onReload }: DialogProps) {
  const { shop } = useSession();
  const [note, setNote] = useState('');
  const [checked, setChecked] = useState<string[]>([]);
  const things = booking.lines.flatMap((line): { key: string; label: string; tag: ReactNode }[] =>
    line.units.length > 0
      ? line.units.map((unit) => ({
          key: unit.unitId,
          label: line.itemName,
          tag: <UnitTag tag={unit.tag} condition={unit.condition} />,
        }))
      : [{ key: line.id, label: `${line.quantity} × ${line.itemName}`, tag: null }],
  );
  const handOver = useBookingMutation(
    booking.id,
    () =>
      unwrap(
        client.POST('/api/v1/bookings/{bookingId}/handover', {
          params: { path: { bookingId: booking.id } },
          body: { note: note.trim() || null },
        }),
      ),
    'Items handed over',
    onClose,
  );
  return (
    <Dialog title={`Hand over to ${booking.customer.name}`} onClose={onClose}>
      <ActionForm
        error={handOver.error}
        onReload={onReload}
        busy={handOver.isPending}
        disabled={checked.length < things.length}
        submit="Hand over"
        onSubmit={() => {
          handOver.mutate();
        }}
      >
        <fieldset className="checklist">
          <legend>Tick what is on the counter</legend>
          {things.map((thing) => (
            <label key={thing.key}>
              <input
                type="checkbox"
                checked={checked.includes(thing.key)}
                onChange={(event) => {
                  setChecked(
                    event.target.checked
                      ? [...checked, thing.key]
                      : checked.filter((key) => key !== thing.key),
                  );
                }}
              />
              <span>{thing.label}</span>
              {thing.tag}
            </label>
          ))}
        </fieldset>
        <p className="muted">Due back {formatDateTime(booking.endAt, shop.timezone)}.</p>
        {isPositive(booking.settlement.outstanding) && (
          <p className="notice notice-warn">
            <Money amount={booking.settlement.outstanding} /> of the rent is still unpaid. You can
            hand over now and take it later.
          </p>
        )}
        <Field label="Note" optional>
          {(control) => (
            <textarea
              {...control}
              rows={2}
              maxLength={500}
              value={note}
              onChange={(event) => {
                setNote(event.target.value);
              }}
            />
          )}
        </Field>
      </ActionForm>
    </Dialog>
  );
}

export function CancelDialog({ booking, onClose, onReload }: DialogProps) {
  const { rentalPaid, depositHeld } = booking.settlement;
  const [reason, setReason] = useState('');
  const [refund, setRefund] = useState('0.00');
  const [method, setMethod] = useState<PaymentMethod>('CASH');
  const isQuote = booking.status === 'QUOTE';
  const paid = isPositive(rentalPaid);
  const refundValid = isMoneyInput(refund);
  const moneyBack = isPositive(depositHeld) || (refundValid && isPositive(refund));
  const cancel = useBookingMutation(
    booking.id,
    () =>
      unwrap(
        client.POST('/api/v1/bookings/{bookingId}/cancel', {
          params: { path: { bookingId: booking.id } },
          body: {
            reason: reason.trim(),
            ...(paid && { rentalRefund: refund.trim() }),
            ...(moneyBack && { refundMethod: method }),
          },
        }),
      ),
    isQuote ? 'Quote declined' : 'Booking cancelled',
    onClose,
  );
  return (
    <Dialog
      title={isQuote ? 'Decline this quote' : `Cancel ${booking.reference}`}
      onClose={onClose}
    >
      <ActionForm
        danger
        error={cancel.error}
        onReload={onReload}
        busy={cancel.isPending}
        disabled={!reason.trim() || !refundValid}
        submit={isQuote ? 'Decline quote' : 'Cancel booking'}
        onSubmit={() => {
          cancel.mutate();
        }}
      >
        <Field label="Reason">
          {(control) => (
            <textarea
              {...control}
              rows={2}
              maxLength={500}
              value={reason}
              onChange={(event) => {
                setReason(event.target.value);
              }}
            />
          )}
        </Field>
        {paid && (
          <MoneyField
            label="Rent to give back"
            value={refund}
            onChange={setRefund}
            error={refundValid ? null : AMOUNT_ERROR}
            hint={
              <>
                <Money amount={rentalPaid} /> was paid. The shop keeps the rest.
              </>
            }
          />
        )}
        {isPositive(depositHeld) && (
          <p>
            The whole deposit of <Money amount={depositHeld} /> goes back.
          </p>
        )}
        {moneyBack && <MethodField label="Given back by" value={method} onChange={setMethod} />}
        {!isQuote && <p className="muted">The items are free for others at once.</p>}
      </ActionForm>
    </Dialog>
  );
}

export function NotesDialog({ booking, onClose, onReload }: DialogProps) {
  const [notes, setNotes] = useState(booking.notes ?? '');
  const save = useBookingMutation(
    booking.id,
    () =>
      unwrap(
        client.PATCH('/api/v1/bookings/{bookingId}', {
          params: { path: { bookingId: booking.id } },
          body: { version: booking.version, notes: notes.trim() || null },
        }),
      ),
    'Notes saved',
    onClose,
  );
  return (
    <Dialog title="Notes for the team" onClose={onClose}>
      <ActionForm
        error={save.error}
        onReload={onReload}
        busy={save.isPending}
        submit="Save notes"
        onSubmit={() => {
          save.mutate();
        }}
      >
        <Field label="Notes">
          {(control) => (
            <textarea
              {...control}
              rows={6}
              maxLength={2000}
              value={notes}
              onChange={(event) => {
                setNotes(event.target.value);
              }}
            />
          )}
        </Field>
      </ActionForm>
    </Dialog>
  );
}

export function EditQuoteDialog({ booking, onClose, onReload }: DialogProps) {
  const { shop } = useSession();
  const zone = shop.timezone;
  const [draft, setDraft] = useState<OrderDraft>(() => ({
    period: periodFrom(booking.startAt, booking.endAt, zone),
    customer: { kind: 'existing', existing: booking.customer, name: '', phone: '', email: '' },
    lines: booking.lines.map((line) =>
      newLine(
        {
          itemId: line.itemId,
          name: line.itemName,
          kind: line.kind,
          dailyRate: line.rate,
          deposit: line.depositPerUnit,
        },
        line.quantity,
      ),
    ),
    notes: booking.notes ?? '',
  }));
  const points = openPoints(draft, zone);
  const save = useBookingMutation(
    booking.id,
    () => {
      const request = toRequest(draft, zone);
      const original = periodFrom(booking.startAt, booking.endAt, zone);
      const sameDates = JSON.stringify(original) === JSON.stringify(draft.period);
      return unwrap(
        client.PATCH('/api/v1/bookings/{bookingId}', {
          params: { path: { bookingId: booking.id } },
          body: {
            version: booking.version,
            lines: request.lines,
            ...(request.customerId && { customerId: request.customerId }),
            ...(!sameDates && periodInstants(draft.period, zone)),
          },
        }),
      );
    },
    'Quote updated',
    onClose,
  );
  return (
    <Dialog title={`Edit quote ${booking.reference}`} onClose={onClose} wide>
      <ActionForm
        error={save.error}
        onReload={onReload}
        busy={save.isPending}
        disabled={points.length > 0}
        submit="Save quote"
        onSubmit={() => {
          save.mutate();
        }}
      >
        <PeriodFields
          value={draft.period}
          onChange={(period) => {
            setDraft({ ...draft, period });
          }}
        />
        <OrderLines
          draft={draft}
          onChange={(lines) => {
            setDraft({ ...draft, lines });
          }}
        />
        <CustomerFields
          onlyKnown
          value={draft.customer}
          onChange={(customer) => {
            setDraft({ ...draft, customer });
          }}
        />
        <OrderTotals draft={draft} />
        <p className="muted">Saving prices the quote again at the current catalogue rates.</p>
        <OpenPoints points={points} />
      </ActionForm>
    </Dialog>
  );
}

export function UnitsDialog({
  booking,
  line,
  onClose,
  onReload,
}: DialogProps & { line: BookingLine }) {
  const [chosen, setChosen] = useState(line.units.map((unit) => unit.unitId));
  const current = new Set(line.units.map((unit) => unit.unitId));
  const availability = useQuery(queries.availability(line.itemId, booking.startAt, booking.endAt));
  const save = useBookingMutation(
    booking.id,
    () =>
      unwrap(
        client.PUT('/api/v1/bookings/{bookingId}/lines/{lineId}/units', {
          params: { path: { bookingId: booking.id, lineId: line.id } },
          body: { unitIds: chosen },
        }),
      ),
    'Units changed',
    onClose,
  );
  return (
    <Dialog title={`Units of ${line.itemName}`} onClose={onClose}>
      <ActionForm
        error={save.error ?? availability.error}
        onReload={onReload}
        busy={save.isPending}
        disabled={chosen.length !== line.quantity}
        submit="Change units"
        onSubmit={() => {
          save.mutate();
        }}
      >
        <fieldset className="checklist">
          <legend>
            Choose {line.quantity}, {chosen.length} chosen
          </legend>
          {(availability.data?.units ?? []).map((unit) => {
            const mine = current.has(unit.unitId);
            const usable = unit.condition !== 'NEEDS_REPAIR' && (unit.available || mine);
            const on = chosen.includes(unit.unitId);
            return (
              <label key={unit.unitId} className={classes(!usable && 'is-off')}>
                <input
                  type={line.quantity === 1 ? 'radio' : 'checkbox'}
                  name="unit"
                  checked={on}
                  disabled={!usable}
                  onChange={() => {
                    if (line.quantity === 1) setChosen([unit.unitId]);
                    else {
                      setChosen(
                        on ? chosen.filter((id) => id !== unit.unitId) : [...chosen, unit.unitId],
                      );
                    }
                  }}
                />
                <UnitTag tag={unit.tag} condition={unit.condition} />
                <span className="muted">
                  {unit.condition === 'NEEDS_REPAIR'
                    ? 'needs repair'
                    : mine
                      ? 'on this booking now'
                      : unit.available
                        ? 'free'
                        : 'taken for these dates'}
                </span>
              </label>
            );
          })}
        </fieldset>
      </ActionForm>
    </Dialog>
  );
}
