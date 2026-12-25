import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { type ReactNode, useState } from 'react';
import { Link } from 'react-router';
import { client, unwrap } from '../../api/client';
import { ApiError } from '../../api/errors';
import { queries } from '../../api/queries';
import type { LateFeeRule, Shop, ShopSettings } from '../../api/types';
import { useAuth, useSession } from '../../auth/AuthProvider';
import { ErrorNotice, QueryView, useToast } from '../../components/feedback';
import { Button, Field, type FieldControl, PageHead, Panel } from '../../components/ui';
import { isMoneyInput } from '../../lib/money';
import { Users } from './Users';

export function SettingsScreen() {
  const { isOwner, shop } = useSession();
  const query = useQuery(queries.shop());
  return (
    <>
      <PageHead
        title="Settings"
        lead={
          <>
            Customers book at <Link to={`/s/${shop.slug}`}>/s/{shop.slug}</Link>. Times are{' '}
            {shop.timezone}, prices are in {shop.currency}. These three cannot change.
          </>
        }
      />
      {!isOwner && (
        <p className="notice" role="note">
          You can look at the settings. Only an owner can change them.
        </p>
      )}
      <QueryView query={query} rows={8}>
        {(loaded) => <ShopForm shop={loaded} />}
      </QueryView>
      {isOwner && <Users />}
    </>
  );
}

type Values = Record<
  | 'name'
  | 'description'
  | 'contactPhone'
  | 'contactEmail'
  | 'pickupTime'
  | 'returnTime'
  | 'holdHours'
  | 'quoteValidDays'
  | 'advancePercent'
  | 'feeValue'
  | 'graceMinutes',
  string
> & { feeType: LateFeeRule['type'] };

function toValues(settings: ShopSettings): Values {
  return {
    name: settings.name,
    description: settings.description ?? '',
    contactPhone: settings.contactPhone ?? '',
    contactEmail: settings.contactEmail ?? '',
    pickupTime: settings.pickupTime,
    returnTime: settings.returnTime,
    holdHours: String(settings.holdHours),
    quoteValidDays: String(settings.quoteValidDays),
    advancePercent: String(settings.advancePercent),
    feeType: settings.lateFee.type,
    feeValue: settings.lateFee.value,
    graceMinutes: String(settings.lateFee.graceMinutes),
  };
}

const whole = (value: string) => /^\d{1,4}$/.test(value.trim());

function ShopForm({ shop }: { shop: Shop }) {
  const { isOwner } = useSession();
  const { updateShop } = useAuth();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [values, setValues] = useState(() => toValues(shop.settings));
  const save = useMutation({
    mutationFn: () =>
      unwrap(
        client.PUT('/api/v1/shop', {
          body: {
            name: values.name.trim(),
            description: values.description.trim() || null,
            contactPhone: values.contactPhone.trim() || null,
            contactEmail: values.contactEmail.trim() || null,
            pickupTime: values.pickupTime,
            returnTime: values.returnTime,
            holdHours: Number(values.holdHours),
            quoteValidDays: Number(values.quoteValidDays),
            advancePercent: Number(values.advancePercent),
            lateFee: {
              type: values.feeType,
              value: values.feeType === 'NONE' ? '0.00' : values.feeValue.trim(),
              graceMinutes: Number(values.graceMinutes),
            },
          },
        }),
      ),
    onSuccess: (saved) => {
      queryClient.setQueryData(queries.shop().queryKey, saved);
      updateShop(saved);
      toast('Settings saved');
    },
  });
  const errors = save.error instanceof ApiError ? save.error.fieldErrors : {};
  const timesWrong = values.returnTime <= values.pickupTime;
  const ready =
    values.name.trim().length >= 2 &&
    !timesWrong &&
    whole(values.holdHours) &&
    whole(values.quoteValidDays) &&
    whole(values.graceMinutes) &&
    /^\d{1,3}(\.\d{1,2})?$/.test(values.advancePercent.trim()) &&
    (values.feeType === 'NONE' || isMoneyInput(values.feeValue));

  const input = (
    label: string,
    key: Exclude<keyof Values, 'feeType'>,
    options: { type?: string; hint?: ReactNode; optional?: boolean; error?: string } = {},
  ) => (
    <Field
      label={label}
      hint={options.hint}
      optional={options.optional ?? false}
      error={options.error ?? errors[key]}
    >
      {(control: FieldControl) => (
        <input
          {...control}
          type={options.type ?? 'text'}
          inputMode={options.type ? undefined : key === 'name' ? 'text' : 'decimal'}
          value={values[key]}
          onChange={(event) => {
            setValues({ ...values, [key]: event.target.value });
          }}
        />
      )}
    </Field>
  );

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        if (ready && !save.isPending) save.mutate();
      }}
    >
      <fieldset className="settings" disabled={!isOwner}>
        <legend className="visually-hidden">Shop settings</legend>
        <Panel title="On the shop page">
          {input('Shop name', 'name')}
          <Field label="Description" optional>
            {(control) => (
              <textarea
                {...control}
                rows={2}
                maxLength={500}
                value={values.description}
                onChange={(event) => {
                  setValues({ ...values, description: event.target.value });
                }}
              />
            )}
          </Field>
          <div className="field-row">
            {input('Phone', 'contactPhone', { type: 'tel', optional: true })}
            {input('Email', 'contactEmail', { type: 'email', optional: true })}
          </div>
        </Panel>
        <Panel title="Times">
          <div className="field-row">
            {input('Usual pickup time', 'pickupTime', { type: 'time' })}
            {input('Usual return time', 'returnTime', {
              type: 'time',
              ...(timesWrong && { error: 'Must be later than the pickup time.' }),
            })}
          </div>
          <div className="field-row">
            {input('Hours a hold lasts', 'holdHours', { hint: '1 to 168' })}
            {input('Days a quote is valid', 'quoteValidDays', { hint: '1 to 60' })}
          </div>
        </Panel>
        <Panel title="Money">
          {input('Advance in percent of the rent', 'advancePercent', {
            hint: 'Taken to confirm a booking.',
          })}
          <Field label="Late fee">
            {(control) => (
              <select
                {...control}
                value={values.feeType}
                onChange={(event) => {
                  setValues({ ...values, feeType: event.target.value as Values['feeType'] });
                }}
              >
                <option value="NONE">None</option>
                <option value="PERCENT_OF_DAILY_RATE">Percent of the daily total</option>
                <option value="FLAT_PER_DAY">Fixed amount per day</option>
              </select>
            )}
          </Field>
          {values.feeType !== 'NONE' && (
            <div className="field-row">
              {input(
                values.feeType === 'FLAT_PER_DAY'
                  ? `Amount per late day in ${shop.currency}`
                  : 'Percent per late day',
                'feeValue',
                { ...(errors['lateFee.value'] && { error: errors['lateFee.value'] }) },
              )}
              {input('Minutes of grace', 'graceMinutes')}
            </div>
          )}
          <p className="hint">Bookings that already exist keep their advance and late fee.</p>
        </Panel>
      </fieldset>
      <ErrorNotice error={save.error} />
      {isOwner && (
        <div className="form-foot">
          <Button type="submit" variant="primary" busy={save.isPending} disabled={!ready}>
            Save settings
          </Button>
        </div>
      )}
    </form>
  );
}
