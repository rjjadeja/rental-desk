import { useMutation, useQueryClient } from '@tanstack/react-query';
import { type ReactNode, useState } from 'react';
import { useNavigate } from 'react-router';
import { client, unwrap } from '../../api/client';
import { queries } from '../../api/queries';
import type { EnquiryParseResult } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { ErrorNotice, useToast } from '../../components/feedback';
import { Button, classes, Field, PageHead } from '../../components/ui';
import { useIdempotencyKeys } from '../../lib/idempotency';
import { draftFromEnquiry, emptyDraft, openPoints, type OrderDraft, toRequest } from './draft';
import { CustomerFields, OpenPoints, OrderLines, OrderTotals, PeriodFields } from './OrderFields';

const EXAMPLE = 'Hi, need 2 speakers and a mixer from 14th to 16th for a function, 98000 00001';
const MAX_LENGTH = 2000;

export function EnquiryScreen() {
  const { shop } = useSession();
  const queryClient = useQueryClient();
  const [text, setText] = useState('');
  const [reading, setReading] = useState<{ text: string; result: EnquiryParseResult } | null>(null);
  const [draft, setDraft] = useState<OrderDraft | null>(null);

  const parse = useMutation({
    mutationFn: async (message: string) => {
      const result = await unwrap(
        client.POST('/api/v1/enquiries/parse', { body: { text: message } }),
      );
      const knownId = result.customer.existingCustomerId;
      const known = knownId
        ? await queryClient.fetchQuery(queries.customer(knownId)).catch(() => null)
        : null;
      return { result, known };
    },
    onSuccess: ({ result, known }, message) => {
      setReading({ text: message, result });
      setDraft(draftFromEnquiry(result, shop.settings, known));
    },
  });

  const tooShort = text.trim().length < 3;

  return (
    <>
      <PageHead
        title="Enquiry to quote"
        lead={
          draft
            ? 'Check every line against the message, then create the quote.'
            : 'Paste what the customer wrote. You get a priced draft to check.'
        }
        actions={
          draft && (
            <Button
              onClick={() => {
                setDraft(null);
                setReading(null);
                parse.reset();
              }}
            >
              Start over
            </Button>
          )
        }
      />
      <div className="enquiry">
        <section className="note" aria-label="Customer message">
          {reading ? (
            <ReadMessage text={reading.text} result={reading.result} />
          ) : (
            <form
              onSubmit={(event) => {
                event.preventDefault();
                if (!tooShort) parse.mutate(text.trim());
              }}
            >
              <Field label="Message from the customer">
                {(control) => (
                  <textarea
                    {...control}
                    rows={12}
                    maxLength={MAX_LENGTH}
                    placeholder={EXAMPLE}
                    value={text}
                    onChange={(event) => {
                      setText(event.target.value);
                    }}
                  />
                )}
              </Field>
              <div className="note-actions">
                <Button type="submit" variant="primary" busy={parse.isPending} disabled={tooShort}>
                  {parse.isPending ? 'Reading the message' : 'Read the message'}
                </Button>
                <Button
                  variant="quiet"
                  onClick={() => {
                    setText(EXAMPLE);
                  }}
                >
                  Use an example
                </Button>
              </div>
              <ErrorNotice error={parse.error} />
            </form>
          )}
        </section>

        {draft && reading ? (
          <QuoteForm draft={draft} result={reading.result} onChange={setDraft} />
        ) : (
          <section className="sheet sheet-blank" aria-label="Quote">
            <h2>The quote appears here</h2>
            <ol>
              <li>Items, quantities and dates are read from the message.</li>
              <li>Each line is matched to your catalogue and checked against the calendar.</li>
              <li>
                You settle what is unclear and press the button. Nothing is sent or booked before
                that.
              </li>
            </ol>
            <Button
              onClick={() => {
                setDraft(emptyDraft(shop.settings));
                setReading({ text: '', result: BLANK_RESULT });
              }}
            >
              Fill in a quote by hand
            </Button>
          </section>
        )}
      </div>
    </>
  );
}

/** Stands in for a reading when a person starts with an empty form. */
const BLANK_RESULT: EnquiryParseResult = {
  enquiryId: '',
  mode: 'AI',
  fallbackReason: null,
  customer: { name: null, phone: null, email: null, existingCustomerId: null },
  startDate: null,
  endDate: null,
  startAt: null,
  endAt: null,
  rentalDays: null,
  lines: [],
  ambiguities: [],
  rentalTotal: null,
  depositTotal: null,
  quotable: false,
};

function ReadMessage({ text, result }: { text: string; result: EnquiryParseResult }) {
  if (!text) {
    return <p className="muted">No message. You are filling in this quote by hand.</p>;
  }
  return (
    <>
      <h2>What the customer wrote</h2>
      <blockquote>{highlight(text, result)}</blockquote>
      <p className="legend">
        <mark className="mark-ok">matched</mark> <mark className="mark-check">to check</mark>
      </p>
      {result.mode === 'FALLBACK' && (
        <div className="notice notice-warn" role="status">
          <p>
            <strong>Automatic reading is unavailable</strong>
          </p>
          <p>
            Simple rules filled in the form as far as possible. Check it with more care than usual.
          </p>
        </div>
      )}
      {result.ambiguities.length > 0 && (
        <div className="to-check">
          <h3>Unclear in the message</h3>
          <ul>
            {result.ambiguities.map((entry, i) => (
              <li key={i}>{entry.message}</li>
            ))}
          </ul>
        </div>
      )}
    </>
  );
}

/** Marks the words that became a line, in the order in which they appear. */
export function highlight(text: string, result: EnquiryParseResult): ReactNode[] {
  const parts: ReactNode[] = [];
  let rest = text;
  let offset = 0;
  const found = result.lines
    .map((line) => ({ line, at: text.toLowerCase().indexOf(line.phrase.toLowerCase()) }))
    .filter(({ at }) => at >= 0)
    .sort((a, b) => a.at - b.at);
  for (const { line, at } of found) {
    if (at < offset) continue;
    const start = at - offset;
    const end = start + line.phrase.length;
    parts.push(
      rest.slice(0, start),
      <mark key={at} className={line.matchStatus === 'MATCHED' ? 'mark-ok' : 'mark-check'}>
        {rest.slice(start, end)}
      </mark>,
    );
    rest = rest.slice(end);
    offset = at + line.phrase.length;
  }
  parts.push(rest);
  return parts;
}

function QuoteForm({
  draft,
  result,
  onChange,
}: {
  draft: OrderDraft;
  result: EnquiryParseResult;
  onChange: (draft: OrderDraft) => void;
}) {
  const { shop } = useSession();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const keys = useIdempotencyKeys();
  const points = openPoints(draft, shop.timezone);
  const datesUnclear =
    result.ambiguities.some((a) => a.field === 'DATES') &&
    draft.period.startDate === (result.startDate ?? '') &&
    draft.period.endDate === (result.endDate ?? '');

  const create = useMutation({
    mutationFn: (order: OrderDraft) => {
      const body = {
        ...toRequest(order, shop.timezone),
        ...(result.enquiryId && { enquiryId: result.enquiryId }),
      };
      return unwrap(
        client.POST('/api/v1/quotes', {
          params: { header: { 'Idempotency-Key': keys.keyFor(body) } },
          body,
        }),
      );
    },
    onSuccess: (booking) => {
      keys.reset();
      queryClient.setQueryData(queries.booking(booking.id).queryKey, booking);
      void queryClient.invalidateQueries({ queryKey: ['bookings', 'list'] });
      void queryClient.invalidateQueries({ queryKey: ['customers'] });
      toast(`Quote ${booking.reference} created`);
      void navigate(`/bookings/${booking.id}`);
    },
  });

  return (
    <form
      className="sheet"
      aria-label="Quote"
      onSubmit={(event) => {
        event.preventDefault();
        if (points.length === 0 && !create.isPending) create.mutate(draft);
      }}
    >
      <section>
        <h2>When</h2>
        <PeriodFields
          value={draft.period}
          flagged={datesUnclear}
          onChange={(period) => {
            onChange({ ...draft, period });
          }}
        />
        {datesUnclear && <p className="check-hint">The message was not clear about the dates.</p>}
      </section>
      <section>
        <h2>What</h2>
        <OrderLines
          draft={draft}
          onChange={(lines) => {
            onChange({ ...draft, lines });
          }}
        />
      </section>
      <section>
        <h2>Who</h2>
        <CustomerFields
          value={draft.customer}
          onChange={(customer) => {
            onChange({ ...draft, customer });
          }}
        />
      </section>
      <NotesField draft={draft} onChange={onChange} />
      <footer className={classes('sheet-foot', points.length === 0 && 'is-ready')}>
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
            Create quote
          </Button>
          <p className="hint">A quote reserves nothing until the customer accepts it.</p>
        </div>
      </footer>
    </form>
  );
}

export function NotesField({
  draft,
  onChange,
}: {
  draft: OrderDraft;
  onChange: (draft: OrderDraft) => void;
}) {
  return (
    <Field label="Notes for the team" optional>
      {(control) => (
        <textarea
          {...control}
          rows={2}
          maxLength={2000}
          value={draft.notes}
          onChange={(event) => {
            onChange({ ...draft, notes: event.target.value });
          }}
        />
      )}
    </Field>
  );
}
