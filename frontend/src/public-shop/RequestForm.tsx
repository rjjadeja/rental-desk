import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { client, unwrap } from '../api/client';
import { ApiError, hasCode } from '../api/errors';
import type { PublicBookingReceipt, PublicShop } from '../api/types';
import { ErrorNotice } from '../components/feedback';
import { Button, Field } from '../components/ui';
import { useIdempotencyKeys } from '../lib/idempotency';
import type { Basket } from './PublicShopScreen';

export function RequestForm({
  shop,
  basket,
  from,
  to,
  onSent,
}: {
  shop: PublicShop;
  basket: Basket[];
  from: string;
  to: string;
  onSent: (receipt: PublicBookingReceipt) => void;
}) {
  const queryClient = useQueryClient();
  const keys = useIdempotencyKeys();
  const [values, setValues] = useState({
    name: '',
    phone: '',
    email: '',
    message: '',
    website: '',
  });
  const send = useMutation({
    mutationFn: () => {
      const body = {
        name: values.name.trim(),
        phone: values.phone.trim(),
        email: values.email.trim() || null,
        message: values.message.trim() || null,
        ...(values.website && { website: values.website }),
        startDate: from,
        endDate: to,
        lines: basket.map((line) => ({ itemId: line.item.id, quantity: line.quantity })),
      };
      return unwrap(
        client.POST('/api/v1/public/shops/{slug}/booking-requests', {
          params: {
            path: { slug: shop.slug },
            header: { 'Idempotency-Key': keys.keyFor(body) },
          },
          body,
        }),
      );
    },
    onSuccess: (receipt) => {
      keys.reset();
      onSent(receipt);
    },
    onError: (error) => {
      if (hasCode(error, 'RESERVATION_CONFLICT')) {
        void queryClient.invalidateQueries({ queryKey: ['public', 'availability'] });
      }
    },
  });
  const errors = send.error instanceof ApiError ? send.error.fieldErrors : {};
  const input = (
    label: string,
    key: 'name' | 'phone' | 'email',
    extra: React.InputHTMLAttributes<HTMLInputElement>,
  ) => (
    <Field label={label} optional={!extra.required} error={errors[key]}>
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
    <form
      className="action-form"
      aria-label="Booking request"
      onSubmit={(event) => {
        event.preventDefault();
        if (!send.isPending) send.mutate();
      }}
    >
      {input('Your name', 'name', { required: true, maxLength: 120, autoComplete: 'name' })}
      {input('Phone', 'phone', {
        required: true,
        type: 'tel',
        pattern: '[0-9+\\(\\) \\-]{7,30}',
        title: 'At least seven digits',
        autoComplete: 'tel',
      })}
      {input('Email', 'email', { type: 'email', autoComplete: 'email' })}
      <Field label="Anything the shop should know?" optional>
        {(control) => (
          <textarea
            {...control}
            rows={2}
            maxLength={1000}
            value={values.message}
            onChange={(event) => {
              setValues({ ...values, message: event.target.value });
            }}
          />
        )}
      </Field>
      {/* People never see this field. Programs that fill in every field give themselves away. */}
      <div className="website" aria-hidden="true">
        <label>
          Website
          <input
            tabIndex={-1}
            autoComplete="off"
            value={values.website}
            onChange={(event) => {
              setValues({ ...values, website: event.target.value });
            }}
          />
        </label>
      </div>
      <ErrorNotice error={send.error} place={shop} />
      <Button type="submit" variant="primary" busy={send.isPending}>
        Send the request
      </Button>
      <p className="hint">Free and without obligation. The shop confirms by phone or email.</p>
    </form>
  );
}
