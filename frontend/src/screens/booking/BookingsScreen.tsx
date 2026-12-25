import { useQuery } from '@tanstack/react-query';
import { queries } from '../../api/queries';
import type { BookingSort, BookingStatus } from '../../api/types';
import { QueryView } from '../../components/feedback';
import { SearchField } from '../../components/SearchField';
import { Button, ButtonLink, EmptyState, Field, PageHead, Pager } from '../../components/ui';
import { STATUS_LABEL, STATUSES } from '../../lib/labels';
import { useUrlFilters } from '../../lib/useUrlFilters';
import { BookingTable } from './BookingTable';

const SORTS: Record<BookingSort, string> = {
  'createdAt,desc': 'Newest first',
  'startAt,asc': 'Earliest pickup',
  'startAt,desc': 'Latest pickup',
};

export function BookingsScreen() {
  const filters = useUrlFilters();
  const status = STATUSES.find((s) => s === filters.get('status'));
  const sort = (Object.keys(SORTS) as BookingSort[]).find((s) => s === filters.get('sort'));
  const [q, from, to] = [filters.get('q'), filters.get('from'), filters.get('to')];
  const query = useQuery(
    queries.bookings({
      page: filters.page,
      ...(status && { status: [status] }),
      ...(sort && { sort }),
      ...(q && { q }),
      ...(from && { from }),
      ...(to && { to }),
    }),
  );
  const filtered = Boolean(status ?? (q || from || to));

  const day = (label: string, name: 'from' | 'to') => (
    <Field label={label}>
      {(control) => (
        <input
          {...control}
          type="date"
          value={filters.get(name)}
          onChange={(event) => {
            filters.set({ [name]: event.target.value });
          }}
        />
      )}
    </Field>
  );

  return (
    <>
      <PageHead
        title="Bookings"
        actions={
          <>
            <ButtonLink to="/enquiries/new">Paste enquiry</ButtonLink>
            <ButtonLink to="/bookings/new" variant="primary">
              New booking
            </ButtonLink>
          </>
        }
      />
      <StatusFilter
        value={status}
        onChange={(next) => {
          filters.set({ status: next ?? '' });
        }}
      />
      <div className="filters">
        <SearchField
          label="Search"
          placeholder="Reference or customer"
          value={q}
          onSearch={(text) => {
            filters.set({ q: text });
          }}
        />
        {day('Out on or after', 'from')}
        {day('Out on or before', 'to')}
        <Field label="Order">
          {(control) => (
            <select
              {...control}
              value={sort ?? 'createdAt,desc'}
              onChange={(event) => {
                filters.set({ sort: event.target.value });
              }}
            >
              {Object.entries(SORTS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          )}
        </Field>
      </div>
      <QueryView query={query} rows={8}>
        {(page) =>
          page.items.length === 0 ? (
            filtered ? (
              <EmptyState
                title="No booking fits these filters"
                action={
                  <Button
                    onClick={() => {
                      filters.set({ status: '', q: '', from: '', to: '' });
                    }}
                  >
                    Clear the filters
                  </Button>
                }
              />
            ) : (
              <EmptyState
                title="No bookings yet"
                action={
                  <ButtonLink to="/bookings/new" variant="primary">
                    Make the first booking
                  </ButtonLink>
                }
              >
                Quotes, holds and rentals all show up in this list.
              </EmptyState>
            )
          ) : (
            <>
              <BookingTable bookings={page.items} />
              <Pager {...page} noun="bookings" onPage={filters.setPage} />
            </>
          )
        }
      </QueryView>
    </>
  );
}

function StatusFilter({
  value,
  onChange,
}: {
  value: BookingStatus | undefined;
  onChange: (status: BookingStatus | undefined) => void;
}) {
  return (
    <div className="chips" role="group" aria-label="Status">
      {[undefined, ...STATUSES].map((status) => (
        <button
          key={status ?? 'all'}
          type="button"
          aria-pressed={status === value}
          onClick={() => {
            onChange(status);
          }}
        >
          {status ? STATUS_LABEL[status] : 'All'}
        </button>
      ))}
    </div>
  );
}
