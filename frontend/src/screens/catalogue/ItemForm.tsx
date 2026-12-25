import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { client, unwrap } from '../../api/client';
import { ApiError } from '../../api/errors';
import type { Item, ItemKind } from '../../api/types';
import { MoneyField } from '../../components/domain';
import { ErrorNotice, useToast } from '../../components/feedback';
import { Button, Dialog, Field, Segmented } from '../../components/ui';
import { isMoneyInput } from '../../lib/money';

/** Adds an item, or changes the one given. */
export function ItemForm({
  item,
  onClose,
  onSaved,
}: {
  item?: Item;
  onClose: () => void;
  onSaved?: (item: Item) => void;
}) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const [kind, setKind] = useState<ItemKind>(item?.kind ?? 'UNIQUE');
  const [name, setName] = useState(item?.name ?? '');
  const [description, setDescription] = useState(item?.description ?? '');
  const [dailyRate, setDailyRate] = useState(item?.dailyRate ?? '');
  const [deposit, setDeposit] = useState(item?.deposit ?? '');
  const [buffer, setBuffer] = useState(String(item?.bufferHours ?? 2));
  const [stock, setStock] = useState(String(item?.totalQuantity ?? ''));

  const save = useMutation({
    mutationFn: () => {
      const body = {
        name: name.trim(),
        description: description.trim() || null,
        dailyRate: dailyRate.trim(),
        deposit: deposit.trim(),
        bufferHours: Number(buffer),
        ...(kind === 'BULK' && { totalQuantity: Number(stock) }),
      };
      return item
        ? unwrap(
            client.PUT('/api/v1/items/{itemId}', {
              params: { path: { itemId: item.id } },
              body: { ...body, active: item.active, version: item.version },
            }),
          )
        : unwrap(client.POST('/api/v1/items', { body: { ...body, kind } }));
    },
    onSuccess: (saved) => {
      void queryClient.invalidateQueries({ queryKey: ['items'] });
      void queryClient.invalidateQueries({ queryKey: ['calendar'] });
      void queryClient.invalidateQueries({ queryKey: ['availability'] });
      toast(item ? 'Item saved' : `${saved.name} is in the catalogue`);
      onClose();
      onSaved?.(saved);
    },
  });

  const whole = (value: string) => /^\d{1,6}$/.test(value.trim());
  const complete =
    name.trim() !== '' &&
    isMoneyInput(dailyRate) &&
    isMoneyInput(deposit) &&
    whole(buffer) &&
    (kind === 'UNIQUE' || whole(stock));
  const fieldErrors = save.error instanceof ApiError ? save.error.fieldErrors : {};

  return (
    <Dialog title={item ? `Edit ${item.name}` : 'Add an item'} onClose={onClose}>
      <form
        className="action-form"
        onSubmit={(event) => {
          event.preventDefault();
          if (complete && !save.isPending) save.mutate();
        }}
      >
        {!item && (
          <>
            <Segmented
              label="Kind of item"
              value={kind}
              options={[
                { value: 'UNIQUE', label: 'Tagged units' },
                { value: 'BULK', label: 'Counted stock' },
              ]}
              onChange={setKind}
            />
            <p className="hint">
              {kind === 'UNIQUE'
                ? 'For things you track one by one, such as cameras. You add the units next.'
                : 'For things you only count, such as chairs.'}{' '}
              This cannot change later.
            </p>
          </>
        )}
        <Field label="Name" error={fieldErrors.name}>
          {(control) => (
            <input
              {...control}
              maxLength={120}
              value={name}
              onChange={(event) => {
                setName(event.target.value);
              }}
            />
          )}
        </Field>
        <Field label="Description" optional hint="Customers see this on the shop page.">
          {(control) => (
            <textarea
              {...control}
              rows={2}
              maxLength={1000}
              value={description}
              onChange={(event) => {
                setDescription(event.target.value);
              }}
            />
          )}
        </Field>
        <div className="field-row">
          <MoneyField
            label="Rate per day"
            value={dailyRate}
            onChange={setDailyRate}
            error={fieldErrors.dailyRate}
          />
          <MoneyField
            label="Deposit each"
            value={deposit}
            onChange={setDeposit}
            error={fieldErrors.deposit}
          />
        </div>
        <div className="field-row">
          <Field
            label="Cleaning time in hours"
            hint="Kept free after every rental."
            error={fieldErrors.bufferHours}
          >
            {(control) => (
              <input
                {...control}
                inputMode="numeric"
                value={buffer}
                onChange={(event) => {
                  setBuffer(event.target.value);
                }}
              />
            )}
          </Field>
          {kind === 'BULK' && (
            <Field label="How many you own" error={fieldErrors.totalQuantity}>
              {(control) => (
                <input
                  {...control}
                  inputMode="numeric"
                  value={stock}
                  onChange={(event) => {
                    setStock(event.target.value);
                  }}
                />
              )}
            </Field>
          )}
        </div>
        <ErrorNotice
          error={save.error}
          onReload={() => {
            void queryClient.invalidateQueries({ queryKey: ['items'] });
            onClose();
          }}
        />
        <div className="dialog-foot">
          <Button type="submit" variant="primary" busy={save.isPending} disabled={!complete}>
            {item ? 'Save item' : 'Add item'}
          </Button>
        </div>
      </form>
    </Dialog>
  );
}
