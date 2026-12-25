import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, Navigate } from 'react-router';
import { client, unwrap } from '../../api/client';
import { ApiError } from '../../api/errors';
import { startSession } from '../../api/session';
import type { Currency } from '../../api/types';
import { useAuth } from '../../auth/AuthProvider';
import { ErrorNotice } from '../../components/feedback';
import { Button, Field } from '../../components/ui';
import { AuthFrame } from './AuthFrame';

const CURRENCIES: Record<Currency, string> = {
  INR: 'Indian rupee',
  USD: 'US dollar',
  EUR: 'Euro',
  GBP: 'Pound sterling',
  AUD: 'Australian dollar',
  CAD: 'Canadian dollar',
  SGD: 'Singapore dollar',
  AED: 'UAE dirham',
};

export function SignupScreen() {
  const { state } = useAuth();
  const [values, setValues] = useState({
    shopName: '',
    slug: '',
    ownerName: '',
    email: '',
    password: '',
  });
  const [timezone, setTimezone] = useState(Intl.DateTimeFormat().resolvedOptions().timeZone);
  const [currency, setCurrency] = useState<Currency>('INR');
  const signup = useMutation({
    mutationFn: () => {
      const { slug, ...rest } = values;
      return unwrap(
        client.POST('/api/v1/auth/signup', {
          body: { ...rest, timezone, currency, ...(slug && { slug }) },
        }),
      );
    },
    onSuccess: startSession,
  });
  if (state.status === 'signed-in') return <Navigate to="/" replace />;

  const errors = signup.error instanceof ApiError ? signup.error.fieldErrors : {};
  const zones = Intl.supportedValuesOf('timeZone');
  const input = (
    label: string,
    key: keyof typeof values,
    extra: React.InputHTMLAttributes<HTMLInputElement>,
    hint?: string,
  ) => (
    <Field label={label} hint={hint} optional={!extra.required} error={errors[key]}>
      {(control) => (
        <input
          {...control}
          {...extra}
          value={values[key]}
          onChange={(event) => {
            setValues({ ...values, [key]: event.target.value });
          }}
        />
      )}
    </Field>
  );
  return (
    <AuthFrame title="Set up your shop">
      <form
        className="action-form"
        onSubmit={(event) => {
          event.preventDefault();
          if (!signup.isPending) signup.mutate();
        }}
      >
        {input('Shop name', 'shopName', { required: true, minLength: 2, maxLength: 120 })}
        {input(
          'Address of your shop page',
          'slug',
          { pattern: '[a-z0-9][a-z0-9\\-]{1,48}[a-z0-9]', maxLength: 50, autoComplete: 'off' },
          'Small letters, digits and hyphens. Left empty, it follows the shop name.',
        )}
        <div className="field-row">
          <Field label="Timezone" hint="Cannot change later." error={errors.timezone}>
            {(control) => (
              <select
                {...control}
                value={timezone}
                onChange={(event) => {
                  setTimezone(event.target.value);
                }}
              >
                {(zones.includes(timezone) ? zones : [timezone, ...zones]).map((zone) => (
                  <option key={zone}>{zone}</option>
                ))}
              </select>
            )}
          </Field>
          <Field label="Currency" hint="Cannot change later.">
            {(control) => (
              <select
                {...control}
                value={currency}
                onChange={(event) => {
                  setCurrency(event.target.value as Currency);
                }}
              >
                {Object.entries(CURRENCIES).map(([code, name]) => (
                  <option key={code} value={code}>
                    {name}
                  </option>
                ))}
              </select>
            )}
          </Field>
        </div>
        {input('Your name', 'ownerName', { required: true, maxLength: 120, autoComplete: 'name' })}
        {input('Email', 'email', { required: true, type: 'email', autoComplete: 'username' })}
        {input(
          'Password',
          'password',
          {
            required: true,
            type: 'password',
            minLength: 8,
            maxLength: 72,
            autoComplete: 'new-password',
          },
          'At least 8 characters.',
        )}
        <ErrorNotice error={signup.error} />
        <div>
          <Button type="submit" variant="primary" busy={signup.isPending}>
            Open the shop
          </Button>
        </div>
      </form>
      <p>
        Already have a shop? <Link to="/login">Sign in</Link>
      </p>
    </AuthFrame>
  );
}
