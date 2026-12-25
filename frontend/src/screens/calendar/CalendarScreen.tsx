import { useQuery } from '@tanstack/react-query';
import { queries } from '../../api/queries';
import type { ItemKind } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { QueryView } from '../../components/feedback';
import { SearchField } from '../../components/SearchField';
import { ButtonLink, EmptyState, Field, PageHead, Pager, Segmented } from '../../components/ui';
import { addDays, today } from '../../lib/dates';
import { useUrlFilters } from '../../lib/useUrlFilters';
import { Planner, PlannerLegend } from './Planner';
import { RangeControls } from './RangeControls';

const ITEMS_PER_PAGE = 6;

export function CalendarScreen() {
  const { shop } = useSession();
  const filters = useUrlFilters();
  const day = today(shop.timezone);
  const from = /^\d{4}-\d{2}-\d{2}$/.test(filters.get('from'))
    ? filters.get('from')
    : addDays(day, -4);
  const days = filters.get('days') === '28' ? 28 : 14;
  const kind = (['UNIQUE', 'BULK'] as ItemKind[]).find((k) => k === filters.get('kind'));
  const itemId = filters.get('item');
  const q = filters.get('q');

  const choices = useQuery(queries.items({ size: 100 }));
  const list = useQuery({
    ...queries.items({
      page: filters.page,
      size: ITEMS_PER_PAGE,
      ...(kind && { kind }),
      ...(q && { q }),
    }),
    enabled: !itemId,
  });
  const single = useQuery({ ...queries.item(itemId), enabled: Boolean(itemId) });

  return (
    <>
      <PageHead
        title="Calendar"
        lead="What is free, what is out and what comes next. Click a free day to book it."
        actions={
          <ButtonLink to="/bookings/new" variant="primary">
            New booking
          </ButtonLink>
        }
      />
      <div className="filters">
        <Field label="Item">
          {(control) => (
            <select
              {...control}
              value={itemId}
              onChange={(event) => {
                filters.set({ item: event.target.value, q: '' });
              }}
            >
              <option value="">All items</option>
              {(choices.data?.items ?? []).map((item) => (
                <option key={item.id} value={item.id}>
                  {item.name}
                </option>
              ))}
            </select>
          )}
        </Field>
        {!itemId && (
          <>
            <SearchField
              label="Search"
              placeholder="Item name"
              value={q}
              onSearch={(text) => {
                filters.set({ q: text });
              }}
            />
            <Segmented
              label="Kind of item"
              value={kind ?? 'ALL'}
              options={[
                { value: 'ALL', label: 'All' },
                { value: 'UNIQUE', label: 'Units' },
                { value: 'BULK', label: 'Counted' },
              ]}
              onChange={(value) => {
                filters.set({ kind: value === 'ALL' ? '' : value });
              }}
            />
          </>
        )}
        <RangeControls
          from={from}
          days={days}
          onChange={(range) => {
            filters.set({
              from: range.from,
              days: String(range.days),
              page: filters.get('page'),
            });
          }}
        />
      </div>
      <PlannerLegend />
      {itemId ? (
        <QueryView query={single}>
          {(item) => <Planner items={[item]} range={{ from, days }} />}
        </QueryView>
      ) : (
        <QueryView query={list} rows={10}>
          {(page) =>
            page.items.length === 0 ? (
              <EmptyState
                title={q || kind ? 'No item fits' : 'Nothing to plan yet'}
                action={!q && !kind && <ButtonLink to="/catalogue">Open the catalogue</ButtonLink>}
              >
                {q || kind
                  ? 'Try another word.'
                  : 'Items appear here once they are in the catalogue.'}
              </EmptyState>
            ) : (
              <>
                <Planner items={page.items} range={{ from, days }} />
                <Pager {...page} noun="items" onPage={filters.setPage} />
              </>
            )
          }
        </QueryView>
      )}
    </>
  );
}
