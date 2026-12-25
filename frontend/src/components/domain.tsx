import type { BookingStatus, Currency, PaymentMethod, UnitCondition } from '../api/types';
import { useSession } from '../auth/AuthProvider';
import { CONDITION_LABEL, METHOD_LABEL, STATUS_LABEL } from '../lib/labels';
import { formatMoney } from '../lib/money';
import { classes, Field } from './ui';

/** An amount in the currency of the signed in shop. */
export function Money({ amount }: { amount: string }) {
  const { shop } = useSession();
  return <MoneyIn amount={amount} currency={shop.currency} />;
}

export function MoneyIn({ amount, currency }: { amount: string; currency: Currency }) {
  return <span className="money">{formatMoney(amount, currency)}</span>;
}

export function StatusMark({ status, overdue }: { status: BookingStatus; overdue?: boolean }) {
  return (
    <span className={classes('status', `status-${status.toLowerCase()}`, overdue && 'is-overdue')}>
      {overdue ? 'Overdue' : STATUS_LABEL[status]}
    </span>
  );
}

/** The tag that hangs on every tracked unit. */
export function UnitTag({ tag, condition }: { tag: string; condition?: UnitCondition }) {
  const broken = condition === 'NEEDS_REPAIR';
  return (
    <span className={classes('unit-tag', broken && 'is-broken')}>
      {tag}
      {broken && <span className="visually-hidden">, {CONDITION_LABEL[condition]}</span>}
    </span>
  );
}

export function MethodField({
  value,
  onChange,
  label = 'Paid by',
}: {
  value: PaymentMethod;
  onChange: (method: PaymentMethod) => void;
  label?: string;
}) {
  return (
    <Field label={label}>
      {(control) => (
        <select
          {...control}
          value={value}
          onChange={(event) => {
            onChange(event.target.value as PaymentMethod);
          }}
        >
          {Object.entries(METHOD_LABEL).map(([method, name]) => (
            <option key={method} value={method}>
              {name}
            </option>
          ))}
        </select>
      )}
    </Field>
  );
}

export function MoneyField({
  label,
  value,
  onChange,
  hint,
  error,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  hint?: React.ReactNode;
  error?: string | null | undefined;
}) {
  const { shop } = useSession();
  return (
    <Field label={label} hint={hint} error={error}>
      {(control) => (
        <span className="money-input">
          <span aria-hidden="true">{shop.currency}</span>
          <input
            {...control}
            inputMode="decimal"
            autoComplete="off"
            value={value}
            onChange={(event) => {
              onChange(event.target.value);
            }}
          />
        </span>
      )}
    </Field>
  );
}
