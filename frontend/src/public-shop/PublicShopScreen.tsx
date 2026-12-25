import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router';
import { hasCode } from '../api/errors';
import { queries } from '../api/queries';
import type { PublicBookingReceipt, PublicItem, PublicShop } from '../api/types';
import { MoneyIn } from '../components/domain';
import { ErrorNotice, QueryView } from '../components/feedback';
import { ItemPicture } from '../components/ItemPicture';
import { SearchField } from '../components/SearchField';
import { Button, classes, EmptyState, Field, Pager } from '../components/ui';
import { formatDate, formatDateTime } from '../lib/dates';
import { plural } from '../lib/labels';
import { sumProducts } from '../lib/money';
import { useUrlFilters } from '../lib/useUrlFilters';
import { RequestForm } from './RequestForm';

export interface Basket {
  item: PublicItem;
  quantity: number;
}

const MAX_LINES = 20;

export default function PublicShopScreen() {
  const { shopSlug = '' } = useParams();
  const query = useQuery(queries.publicShop(shopSlug));
  useEffect(() => {
    const before = document.title;
    if (query.data) document.title = `${query.data.name}, things to rent`;
    return () => {
      document.title = before;
    };
  }, [query.data]);
  if (hasCode(query.error, 'NOT_FOUND')) {
    return (
      <div className="storefront">
        <EmptyState title="There is no shop at this address">
          Check the link you were given, or ask the shop for it.
        </EmptyState>
      </div>
    );
  }
  return (
    <div className="storefront">
      <QueryView query={query} rows={8}>
        {(shop) => <Storefront shop={shop} />}
      </QueryView>
    </div>
  );
}

function Storefront({ shop }: { shop: PublicShop }) {
  const filters = useUrlFilters();
  const [from, to, q] = [filters.get('from'), filters.get('to'), filters.get('q')];
  const [basket, setBasket] = useState<Basket[]>([]);
  const [receipt, setReceipt] = useState<PublicBookingReceipt | null>(null);
  const hasDates = from !== '' && to !== '' && from <= to;

  const items = useQuery(
    queries.publicItems(shop.slug, { page: filters.page, size: MAX_LINES, ...(q && { q }) }),
  );
  const shown = (items.data?.items ?? []).map((item) => item.id);
  const elsewhere = basket.map((line) => line.item.id).filter((id) => !shown.includes(id));
  const shownFree = useQuery({
    ...queries.publicAvailability(shop.slug, shown, from, to),
    enabled: hasDates && shown.length > 0,
  });
  const elsewhereFree = useQuery({
    ...queries.publicAvailability(shop.slug, elsewhere, from, to),
    enabled: hasDates && elsewhere.length > 0,
  });
  const availability = new Map(
    [...(shownFree.data?.items ?? []), ...(elsewhereFree.data?.items ?? [])].map((entry) => [
      entry.itemId,
      entry,
    ]),
  );
  const days = shownFree.data?.rentalDays ?? elsewhereFree.data?.rentalDays ?? null;
  const setQuantity = (item: PublicItem, quantity: number) => {
    setBasket((now) => {
      if (quantity <= 0) return now.filter((line) => line.item.id !== item.id);
      if (now.some((line) => line.item.id === item.id)) {
        return now.map((line) => (line.item.id === item.id ? { item, quantity } : line));
      }
      return now.length < MAX_LINES ? [...now, { item, quantity }] : now;
    });
  };

  return (
    <>
      <header className="storefront-sign">
        {shop.isDemo && (
          <p className="storefront-demo">
            Demo shop with made up data. Requests are not real. <Link to="/login">Staff side</Link>
          </p>
        )}
        <h1>{shop.name}</h1>
        {shop.description && <p className="storefront-lead">{shop.description}</p>}
        <p className="storefront-facts">
          Pick up from {shop.pickupTime}, bring back by {shop.returnTime}
          {shop.contactPhone && (
            <>
              {' '}
              · <a href={`tel:${shop.contactPhone}`}>{shop.contactPhone}</a>
            </>
          )}
          {shop.contactEmail && (
            <>
              {' '}
              · <a href={`mailto:${shop.contactEmail}`}>{shop.contactEmail}</a>
            </>
          )}
        </p>
      </header>

      {receipt ? (
        <Receipt
          receipt={receipt}
          shop={shop}
          onAgain={() => {
            setReceipt(null);
          }}
        />
      ) : (
        <main className="storefront-body">
          <div>
            <DateBar
              shop={shop}
              from={from}
              to={to}
              days={days}
              onChange={(range) => {
                filters.set({ ...range, page: filters.get('page') });
              }}
            />
            <ErrorNotice error={shownFree.error} place={shop} />
            <div className="storefront-search">
              <SearchField
                label="Look for something"
                value={q}
                onSearch={(text) => {
                  filters.set({ q: text });
                }}
              />
            </div>
            <QueryView query={items} rows={6}>
              {(page) =>
                page.items.length === 0 ? (
                  <EmptyState title={q ? `Nothing here for "${q}"` : 'The shelves are empty today'}>
                    {q ? 'Try a shorter word.' : 'Please look in again later.'}
                  </EmptyState>
                ) : (
                  <>
                    <ul className="shelf-items">
                      {page.items.map((item) => (
                        <ShelfItem
                          key={item.id}
                          item={item}
                          shop={shop}
                          free={availability.get(item.id)?.availableQuantity}
                          hasDates={hasDates}
                          quantity={basket.find((l) => l.item.id === item.id)?.quantity ?? 0}
                          onQuantity={(quantity) => {
                            setQuantity(item, quantity);
                          }}
                        />
                      ))}
                    </ul>
                    <Pager {...page} noun="items" onPage={filters.setPage} />
                  </>
                )
              }
            </QueryView>
          </div>

          {basket.length > 0 && (
            <a className="basket-bar" href="#your-list">
              See your list, {plural(basket.length, 'item')}
            </a>
          )}

          <aside className="basket" id="your-list" aria-label="Your list">
            <h2>Your list</h2>
            {basket.length === 0 ? (
              <p>
                {hasDates
                  ? 'Add what you need. You pay nothing here; the shop answers with a quote.'
                  : 'Start with your dates, then add what you need. You pay nothing here.'}
              </p>
            ) : (
              <>
                <ul className="basket-lines">
                  {basket.map((line) => {
                    const free = availability.get(line.item.id)?.availableQuantity;
                    return (
                      <li key={line.item.id}>
                        <span>
                          {line.quantity} × {line.item.name}
                          {free !== undefined && free < line.quantity && (
                            <span className="free-short block">
                              {free === 0 ? 'Taken for these dates' : `Only ${free} free`}
                            </span>
                          )}
                        </span>
                        <span>
                          <MoneyIn
                            amount={sumProducts([
                              { amount: line.item.dailyRate, times: line.quantity * (days ?? 1) },
                            ])}
                            currency={shop.currency}
                          />
                          {days === null && <span className="muted"> a day</span>}
                        </span>
                      </li>
                    );
                  })}
                </ul>
                <dl className="totals">
                  <div className="is-total">
                    <dt>{days === null ? 'Rent per day' : `Rent for ${plural(days, 'day')}`}</dt>
                    <dd>
                      <MoneyIn
                        amount={sumProducts(
                          basket.map((line) => ({
                            amount: line.item.dailyRate,
                            times: line.quantity * (days ?? 1),
                          })),
                        )}
                        currency={shop.currency}
                      />
                    </dd>
                  </div>
                  <div>
                    <dt>Deposit, you get it back</dt>
                    <dd>
                      <MoneyIn
                        amount={sumProducts(
                          basket.map((line) => ({
                            amount: line.item.deposit,
                            times: line.quantity,
                          })),
                        )}
                        currency={shop.currency}
                      />
                    </dd>
                  </div>
                </dl>
                {hasDates ? (
                  <RequestForm
                    shop={shop}
                    basket={basket}
                    from={from}
                    to={to}
                    onSent={(sent) => {
                      setReceipt(sent);
                      setBasket([]);
                      window.scrollTo(0, 0);
                    }}
                  />
                ) : (
                  <p className="basket-hint">Choose your dates to send a request.</p>
                )}
              </>
            )}
          </aside>
        </main>
      )}
      <footer className="storefront-foot">
        {shop.name} rents with <Link to="/login">Rental Desk</Link>
      </footer>
    </>
  );
}

function DateBar({
  shop,
  from,
  to,
  days,
  onChange,
}: {
  shop: PublicShop;
  from: string;
  to: string;
  days: number | null;
  onChange: (range: { from: string; to: string }) => void;
}) {
  return (
    <section className="date-bar" aria-label="Your dates">
      <h2>When do you need it?</h2>
      <Field label="From">
        {(control) => (
          <input
            {...control}
            type="date"
            min={shop.earliestStartDate}
            value={from}
            onChange={(event) => {
              const next = event.target.value;
              onChange({ from: next, to: to && to < next ? next : to });
            }}
          />
        )}
      </Field>
      <Field label="Until, that day included">
        {(control) => (
          <input
            {...control}
            type="date"
            min={from || shop.earliestStartDate}
            value={to}
            onChange={(event) => {
              onChange({ from, to: event.target.value });
            }}
          />
        )}
      </Field>
      <p aria-live="polite">
        {days !== null && from && to
          ? `${plural(days, 'day')}, ${formatDate(from, shop.timezone)}${from === to ? '' : ` to ${formatDate(to, shop.timezone)}`}`
          : 'Then you see what is free.'}
      </p>
    </section>
  );
}

function ShelfItem({
  item,
  shop,
  free,
  hasDates,
  quantity,
  onQuantity,
}: {
  item: PublicItem;
  shop: PublicShop;
  free: number | undefined;
  hasDates: boolean;
  quantity: number;
  onQuantity: (quantity: number) => void;
}) {
  const gone = hasDates && free === 0;
  return (
    <li className={classes('shelf-item', gone && 'is-gone', quantity > 0 && 'is-chosen')}>
      <ItemPicture name={item.name} />
      <div className="price-tag">
        <MoneyIn amount={item.dailyRate} currency={shop.currency} />
        <small>a day</small>
      </div>
      <h3>{item.name}</h3>
      {item.description && <p>{item.description}</p>}
      <p className="muted">
        Deposit <MoneyIn amount={item.deposit} currency={shop.currency} />
      </p>
      <div className="shelf-foot">
        <span
          className={classes(hasDates && free !== undefined && (gone ? 'free-short' : 'free-ok'))}
        >
          {!hasDates
            ? 'Choose dates to check'
            : free === undefined
              ? 'Checking'
              : gone
                ? 'Taken for these dates'
                : `${free} free`}
        </span>
        {quantity === 0 ? (
          <Button
            small
            disabled={gone}
            aria-label={`Add ${item.name}`}
            onClick={() => {
              onQuantity(1);
            }}
          >
            Add
          </Button>
        ) : (
          <span className="stepper">
            <Button
              small
              aria-label={`One ${item.name} less`}
              onClick={() => {
                onQuantity(quantity - 1);
              }}
            >
              −
            </Button>
            <input
              inputMode="numeric"
              aria-label={`Quantity of ${item.name}`}
              value={quantity}
              onChange={(event) => {
                const typed = event.target.value.replace(/\D/g, '').slice(0, 5);
                if (typed) onQuantity(Number(typed));
              }}
            />
            <Button
              small
              aria-label={`One ${item.name} more`}
              disabled={free !== undefined && quantity >= free}
              onClick={() => {
                onQuantity(quantity + 1);
              }}
            >
              +
            </Button>
          </span>
        )}
      </div>
    </li>
  );
}

function Receipt({
  receipt,
  shop,
  onAgain,
}: {
  receipt: PublicBookingReceipt;
  shop: PublicShop;
  onAgain: () => void;
}) {
  return (
    <main className="receipt">
      <div className="receipt-ticket" role="status">
        <p>Your request is at the counter</p>
        <p className="receipt-reference">{receipt.reference}</p>
        <dl className="totals">
          <div>
            <dt>Dates</dt>
            <dd>
              {formatDate(receipt.startDate, shop.timezone)} to{' '}
              {formatDate(receipt.endDate, shop.timezone)}
            </dd>
          </div>
          <div>
            <dt>Rent for {plural(receipt.rentalDays, 'day')}</dt>
            <dd>
              <MoneyIn amount={receipt.estimatedTotal} currency={receipt.currency} />
            </dd>
          </div>
          <div>
            <dt>Deposit, you get it back</dt>
            <dd>
              <MoneyIn amount={receipt.depositTotal} currency={receipt.currency} />
            </dd>
          </div>
        </dl>
        <p>
          {shop.name} looks at it and contacts you. Nothing is reserved until then. The prices hold
          until {formatDateTime(receipt.validUntil, shop.timezone)}.
        </p>
      </div>
      <Button onClick={onAgain}>Back to the shelves</Button>
    </main>
  );
}
