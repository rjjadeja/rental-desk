import { useMutation } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { client, unwrap } from '../../api/client';
import { errorMessage } from '../../api/errors';
import type { BookingDetail, DamageReportCreate } from '../../api/types';
import { MoneyField } from '../../components/domain';
import { ErrorNotice } from '../../components/feedback';
import { Button, Field } from '../../components/ui';
import { useIdempotencyKeys } from '../../lib/idempotency';
import { preparePhoto } from '../../lib/image';
import { isMoneyInput } from '../../lib/money';
import { useBookingMutation } from './useBookingMutation';

const MAX_PHOTOS = 4;

interface Upload {
  id: string;
  preview: string;
}

export function DamageForm({ booking, reload }: { booking: BookingDetail; reload: () => void }) {
  const things = booking.lines.flatMap((line) =>
    line.units.length > 0
      ? line.units.map((unit) => ({
          key: unit.unitId,
          lineId: line.id,
          unitId: unit.unitId as string | null,
          label: `${line.itemName} ${unit.tag}`,
        }))
      : [{ key: line.id, lineId: line.id, unitId: null, label: line.itemName }],
  );
  const [open, setOpen] = useState(false);
  const [thingKey, setThingKey] = useState(things[0]?.key ?? '');
  const [note, setNote] = useState('');
  const [charge, setCharge] = useState('0.00');
  const [repair, setRepair] = useState(false);
  const [photos, setPhotos] = useState<Upload[]>([]);
  const keys = useIdempotencyKeys();
  const thing = things.find((t) => t.key === thingKey);

  const clear = () => {
    setOpen(false);
    setNote('');
    setCharge('0.00');
    setRepair(false);
    setPhotos([]);
  };

  const upload = useMutation({
    mutationFn: async (files: File[]) => {
      for (const file of files) {
        const photo = await preparePhoto(file);
        const form = new FormData();
        form.append('file', photo, 'photo.jpg');
        const saved = await unwrap(
          client.POST('/api/v1/photos', {
            body: { file: '' },
            bodySerializer: () => form,
          }),
        );
        setPhotos((now) => [...now, { id: saved.id, preview: URL.createObjectURL(photo) }]);
      }
    },
  });

  useEffect(
    () => () => {
      photos.forEach((photo) => {
        URL.revokeObjectURL(photo.preview);
      });
    },
    // Previews are released when the form goes away, not after every added photo.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [open],
  );

  const save = useBookingMutation(
    booking.id,
    (body: DamageReportCreate) =>
      unwrap(
        client.POST('/api/v1/bookings/{bookingId}/damage-reports', {
          params: {
            path: { bookingId: booking.id },
            header: { 'Idempotency-Key': keys.keyFor(body) },
          },
          body,
        }),
      ),
    'Damage recorded',
    () => {
      keys.reset();
      clear();
    },
  );

  if (!open) {
    return (
      <div className="damage-start">
        {booking.damageReports.length === 0 && <p>Nothing recorded. Everything in order?</p>}
        <Button
          onClick={() => {
            setOpen(true);
          }}
        >
          {booking.damageReports.length === 0 ? 'Record damage' : 'Record more damage'}
        </Button>
      </div>
    );
  }

  const chargeValid = isMoneyInput(charge);
  const ready = thing && note.trim().length >= 3 && chargeValid && !upload.isPending;
  return (
    <form
      className="action-form damage-form"
      onSubmit={(event) => {
        event.preventDefault();
        if (!ready || save.isPending) return;
        save.mutate({
          lineId: thing.lineId,
          unitId: thing.unitId,
          note: note.trim(),
          charge: charge.trim(),
          photoIds: photos.map((photo) => photo.id),
          markUnitNeedsRepair: thing.unitId !== null && repair,
        });
      }}
    >
      <div className="field-row">
        <Field label="What is damaged">
          {(control) => (
            <select
              {...control}
              value={thingKey}
              onChange={(event) => {
                setThingKey(event.target.value);
              }}
            >
              {things.map((t) => (
                <option key={t.key} value={t.key}>
                  {t.label}
                </option>
              ))}
            </select>
          )}
        </Field>
        <MoneyField
          label="Charge"
          value={charge}
          onChange={setCharge}
          error={chargeValid ? null : 'Write an amount such as 1500 or 1500.50.'}
        />
      </div>
      <Field label="What happened">
        {(control) => (
          <textarea
            {...control}
            rows={2}
            maxLength={1000}
            value={note}
            onChange={(event) => {
              setNote(event.target.value);
            }}
          />
        )}
      </Field>
      <div className="photos">
        {photos.map((photo, i) => (
          <span key={photo.id} className="photo-added">
            <img className="photo" src={photo.preview} alt={`Added, number ${i + 1}`} />
            <Button
              small
              variant="quiet"
              aria-label={`Remove photo ${i + 1}`}
              onClick={() => {
                setPhotos(photos.filter((p) => p.id !== photo.id));
              }}
            >
              Remove
            </Button>
          </span>
        ))}
        {photos.length < MAX_PHOTOS && (
          <label className="photo-add">
            <input
              type="file"
              accept="image/jpeg,image/png,image/webp"
              multiple
              className="visually-hidden"
              disabled={upload.isPending}
              onChange={(event) => {
                const files = Array.from(event.target.files ?? []);
                event.target.value = '';
                upload.mutate(files.slice(0, MAX_PHOTOS - photos.length));
              }}
            />
            {upload.isPending ? 'Adding' : 'Add photos'}
          </label>
        )}
      </div>
      {upload.isError && (
        <p className="field-error" role="alert">
          {errorMessage(upload.error)}
        </p>
      )}
      {thing?.unitId && (
        <label className="check-row">
          <input
            type="checkbox"
            checked={repair}
            onChange={(event) => {
              setRepair(event.target.checked);
            }}
          />
          Needs repair, do not rent it out for now
        </label>
      )}
      <ErrorNotice error={save.error} onReload={reload} />
      <div className="actions">
        <Button type="submit" variant="primary" busy={save.isPending} disabled={!ready}>
          Save damage
        </Button>
        <Button variant="quiet" onClick={clear}>
          Discard
        </Button>
      </div>
    </form>
  );
}
