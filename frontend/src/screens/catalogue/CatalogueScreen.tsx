import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { queries } from '../../api/queries';
import type { ItemKind } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { Money } from '../../components/domain';
import { QueryView } from '../../components/feedback';
import { ItemPicture } from '../../components/ItemPicture';
import { SearchField } from '../../components/SearchField';
import { Button, EmptyState, Field, PageHead, Pager, Segmented } from '../../components/ui';
import { plural } from '../../lib/labels';
import { useUrlFilters } from '../../lib/useUrlFilters';
import { ItemForm } from './ItemForm';

const SORTS = {
  'name,asc': 'Name',
  'dailyRate,asc': 'Lowest rate',
  'dailyRate,desc': 'Highest rate',
} as const;

export function CatalogueScreen() {
  const { shop, isOwner } = useSession();
  const navigate = useNavigate();
  const filters = useUrlFilters();
  const [adding, setAdding] = useState(false);
  const kind = (['UNIQUE', 'BULK'] as ItemKind[]).find((k) => k === filters.get('kind'));
  const sort = (Object.keys(SORTS) as (keyof typeof SORTS)[]).find(
    (s) => s === filters.get('sort'),
  );
  const retired = filters.get('retired') === 'yes';
  const q = filters.get('q');
  const query = useQuery(
    queries.items({
      page: filters.page,
      ...(kind && { kind }),
      ...(sort && { sort }),
      ...(q && { q }),
      ...(retired && { active: false }),
    }),
  );
  const add = isOwner && (
    <Button
      variant="primary"
      onClick={() => {
        setAdding(true);
      }}
    >
      Add an item
    </Button>
  );

  return (
    <>
      <PageHead
        title="Catalogue"
        lead={
          <>
            What you rent out, and what customers see on{' '}
            <Link to={`/s/${shop.slug}`}>your shop page</Link>.
          </>
        }
        actions={add}
      />
      <div className="filters">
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
            { value: 'UNIQUE', label: 'Tagged units' },
            { value: 'BULK', label: 'Counted stock' },
          ]}
          onChange={(value) => {
            filters.set({ kind: value === 'ALL' ? '' : value });
          }}
        />
        <Field label="Order by">
          {(control) => (
            <select
              {...control}
              value={sort ?? 'name,asc'}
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
        <label className="check-row">
          <input
            type="checkbox"
            checked={retired}
            onChange={(event) => {
              filters.set({ retired: event.target.checked ? 'yes' : '' });
            }}
          />
          Retired items
        </label>
      </div>
      <QueryView query={query} rows={8}>
        {(page) =>
          page.items.length === 0 ? (
            q || kind || retired ? (
              <EmptyState title={retired ? 'No retired items' : 'No item fits'}>
                Try another word or show all kinds.
              </EmptyState>
            ) : (
              <EmptyState title="The shelves are empty" action={add}>
                {isOwner
                  ? 'Add what you rent out, with its rate and deposit.'
                  : 'An owner adds the items of the shop.'}
              </EmptyState>
            )
          ) : (
            <>
              <div className="table-wrap">
                <table className="table table-cards catalogue">
                  <thead>
                    <tr>
                      <th scope="col">Item</th>
                      <th scope="col">Stock</th>
                      <th scope="col">Cleaning time</th>
                      <th scope="col" className="number">
                        Deposit each
                      </th>
                      <th scope="col" className="number">
                        Per day
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {page.items.map((item) => (
                      <tr key={item.id}>
                        <th scope="row">
                          <span className="item-cell">
                            <ItemPicture name={item.name} />
                            <span>
                              <Link to={`/catalogue/${item.id}`}>{item.name}</Link>
                              {item.description && (
                                <span className="muted">{item.description}</span>
                              )}
                            </span>
                          </span>
                        </th>
                        <td data-label="Stock">
                          {item.kind === 'UNIQUE' ? (
                            plural(item.totalQuantity, 'tagged unit')
                          ) : (
                            <>{item.totalQuantity} counted</>
                          )}
                        </td>
                        <td data-label="Cleaning time">{plural(item.bufferHours, 'hour')}</td>
                        <td data-label="Deposit each" className="number">
                          <Money amount={item.deposit} />
                        </td>
                        <td data-label="Per day" className="number">
                          <strong>
                            <Money amount={item.dailyRate} />
                          </strong>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <Pager {...page} noun="items" onPage={filters.setPage} />
            </>
          )
        }
      </QueryView>
      {adding && (
        <ItemForm
          onClose={() => {
            setAdding(false);
          }}
          onSaved={(item) => {
            if (item.kind === 'UNIQUE') void navigate(`/catalogue/${item.id}`);
          }}
        />
      )}
    </>
  );
}
