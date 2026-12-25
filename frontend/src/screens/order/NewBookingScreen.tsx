import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router';
import { client, unwrap } from '../../api/client';
import { hasCode } from '../../api/errors';
import { queries, STOCK_KEYS } from '../../api/queries';
import type { BookingCreate } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { ErrorNotice, useToast } from '../../components/feedback';
import { Button, PageHead } from '../../components/ui';
import { useIdempotencyKeys } from '../../lib/idempotency';
import {
  emptyDraft,
  newLine,
  openPoints,
  type OrderDraft,
  quantityOf,
  toDraftItem,
  toRequest,
} from './draft';
import { NotesField } from './EnquiryScreen';
import { CustomerFields, OpenPoints, OrderLines, OrderTotals, PeriodFields } from './OrderFields';

/** Books items straight away. Links can fill in an item, a day or a customer. */
export function NewBookingScreen() {
  const { shop } = useSession();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const keys = useIdempotencyKeys();
  const [params] = useSearchParams();
  const startDate = params.get('from') ?? '';
  const [draft, setDraft] = useState<OrderDraft>(() => {
    const draft = emptyDraft(shop.settings);
    return { ...draft, period: { ...draft.period, startDate, endDate: startDate } };
  });

  const presetId = params.get('item');
  const preset = useQuery({ ...queries.item(presetId ?? ''), enabled: presetId !== null });
  const presetUsed = useRef(false);
  useEffect(() => {
    if (!preset.data || presetUsed.current) return;
    presetUsed.current = true;
    const line = newLine(toDraftItem(preset.data));
    setDraft((now) => ({ ...now, lines: [line, ...now.lines] }));
  }, [preset.data]);

  const customerId = params.get('customer');
  const known = useQuery({ ...queries.customer(customerId ?? ''), enabled: customerId !== null });
  const knownUsed = useRef(false);
  useEffect(() => {
    if (!known.data || knownUsed.current) return;
    knownUsed.current = true;
    const existing = known.data;
    setDraft((now) => ({ ...now, customer: { ...now.customer, existing } }));
  }, [known.data]);

  const unitsIncomplete = draft.lines.some(
    (line) => line.unitIds.length > 0 && line.unitIds.length !== quantityOf(line),
  );
  const points = [
    ...openPoints(draft, shop.timezone),
    ...(unitsIncomplete ? ['Choose as many units as the quantity, or none.'] : []),
  ];

  const create = useMutation({
    mutationFn: (order: OrderDraft) => {
      const request = toRequest(order, shop.timezone);
      const chosen = new Map(order.lines.map((l) => [l.item?.itemId, l.unitIds]));
      const body: BookingCreate = {
        ...request,
        lines: request.lines.map((line) => {
          const unitIds = chosen.get(line.itemId) ?? [];
          return unitIds.length > 0 ? { ...line, unitIds } : line;
        }),
      };
      return unwrap(
        client.POST('/api/v1/bookings', {
          params: { header: { 'Idempotency-Key': keys.keyFor(body) } },
          body,
        }),
      );
    },
    onSuccess: (booking) => {
      keys.reset();
      for (const key of [...STOCK_KEYS, 'customers']) {
        void queryClient.invalidateQueries({ queryKey: [key] });
      }
      queryClient.setQueryData(queries.booking(booking.id).queryKey, booking);
      toast(`${booking.reference} is on hold`);
      void navigate(`/bookings/${booking.id}`);
    },
    onError: (error) => {
      if (hasCode(error, 'RESERVATION_CONFLICT')) {
        void queryClient.invalidateQueries({ queryKey: ['availability'] });
      }
    },
  });

  return (
    <>
      <PageHead
        title="New booking"
        lead={`The items are put on hold at once. The hold lasts ${shop.settings.holdHours} hours unless you record the advance.`}
      />
      <form
        className="sheet sheet-single"
        aria-label="New booking"
        onSubmit={(event) => {
          event.preventDefault();
          if (points.length === 0 && !create.isPending) create.mutate(draft);
        }}
      >
        <section>
          <h2>When</h2>
          <PeriodFields
            value={draft.period}
            onChange={(period) => {
              setDraft({
                ...draft,
                period,
                // A unit that was free for the old dates may be taken for the new ones.
                lines: draft.lines.map((line) => ({ ...line, unitIds: [] })),
              });
            }}
          />
        </section>
        <section>
          <h2>What</h2>
          <OrderLines
            draft={draft}
            chooseUnits
            onChange={(lines) => {
              setDraft({ ...draft, lines });
            }}
          />
        </section>
        <section>
          <h2>Who</h2>
          <CustomerFields
            value={draft.customer}
            onChange={(customer) => {
              setDraft({ ...draft, customer });
            }}
          />
        </section>
        <NotesField draft={draft} onChange={setDraft} />
        <footer className="sheet-foot">
          <OrderTotals draft={draft} />
          <div className="sheet-submit">
            <OpenPoints points={points} />
            <ErrorNotice error={create.error} />
            <Button
              type="submit"
              variant="primary"
              busy={create.isPending}
              disabled={points.length > 0}
            >
              Put on hold
            </Button>
          </div>
        </footer>
      </form>
    </>
  );
}
