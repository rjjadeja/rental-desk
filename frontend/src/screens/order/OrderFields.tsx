import { useQuery } from '@tanstack/react-query';
import { queries } from '../../api/queries';
import type { Customer, Item } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { Combobox, type Option } from '../../components/Combobox';
import { Money, UnitTag } from '../../components/domain';
import { Button, classes, Field, Segmented } from '../../components/ui';
import { formatDate, today } from '../../lib/dates';
import { plural } from '../../lib/labels';
import { sumProducts } from '../../lib/money';
import {
  type CustomerDraft,
  type DraftLine,
  newLine,
  type OrderDraft,
  type PeriodDraft,
  periodInstants,
  quantityOf,
  toDraftItem,
  workingTotals,
} from './draft';

export function PeriodFields({
  value,
  onChange,
  flagged,
}: {
  value: PeriodDraft;
  onChange: (period: PeriodDraft) => void;
  /** Marks the dates as something to check. */
  flagged?: boolean;
}) {
  const { shop } = useSession();
  const field = (label: string, key: keyof PeriodDraft, type: 'date' | 'time', min?: string) => (
    <Field label={label}>
      {(control) => (
        <input
          {...control}
          type={type}
          min={min}
          value={value[key]}
          onChange={(event) => {
            const next = { ...value, [key]: event.target.value };
            // Most rentals are short, so a new start brings an earlier end along.
            if (key === 'startDate' && next.endDate < next.startDate) next.endDate = next.startDate;
            onChange(next);
          }}
        />
      )}
    </Field>
  );
  const firstDay = today(shop.timezone);
  return (
    <fieldset className={classes('period', flagged && 'is-flagged')}>
      <legend className="visually-hidden">Rental dates</legend>
      {field('Pickup day', 'startDate', 'date', firstDay)}
      {field('Pickup time', 'startTime', 'time')}
      {field('Return day', 'endDate', 'date', value.startDate || firstDay)}
      {field('Return time', 'endTime', 'time')}
    </fieldset>
  );
}

function useCustomerOptions(text: string, open: boolean) {
  const { data, isPending } = useQuery({
    ...queries.customers({ q: text || undefined, size: 8 }),
    enabled: open,
  });
  const options: Option<Customer>[] = (data?.items ?? []).map((customer) => ({
    key: customer.id,
    label: customer.name,
    detail: customer.phone ?? customer.email,
    value: customer,
  }));
  return { options, pending: isPending };
}

export function CustomerFields({
  value,
  onChange,
  onlyKnown,
}: {
  value: CustomerDraft;
  onChange: (customer: CustomerDraft) => void;
  /** An existing quote can move to another known customer, not to a new one. */
  onlyKnown?: boolean;
}) {
  const text = (
    label: string,
    key: 'name' | 'phone' | 'email',
    type: string,
    optional: boolean,
  ) => (
    <Field label={label} optional={optional}>
      {(control) => (
        <input
          {...control}
          type={type}
          autoComplete="off"
          value={value[key]}
          onChange={(event) => {
            onChange({ ...value, [key]: event.target.value });
          }}
        />
      )}
    </Field>
  );
  return (
    <div className="customer-fields">
      {!onlyKnown && (
        <Segmented
          label="Customer"
          value={value.kind}
          options={[
            { value: 'existing', label: 'Known customer' },
            { value: 'new', label: 'New customer' },
          ]}
          onChange={(kind) => {
            onChange({ ...value, kind });
          }}
        />
      )}
      {value.kind === 'new' ? (
        <div className="field-row">
          {text('Name', 'name', 'text', false)}
          {text('Phone', 'phone', 'tel', true)}
          {text('Email', 'email', 'email', true)}
        </div>
      ) : value.existing ? (
        <p className="chosen-customer">
          <strong>{value.existing.name}</strong>
          {value.existing.phone && <span className="muted">{value.existing.phone}</span>}
          <Button
            small
            variant="quiet"
            onClick={() => {
              onChange({ ...value, existing: null });
            }}
          >
            Change
          </Button>
        </p>
      ) : (
        <Combobox
          label="Find a customer"
          placeholder="Name, phone or email"
          useOptions={useCustomerOptions}
          onSelect={(customer) => {
            onChange({ ...value, existing: customer });
          }}
        />
      )}
    </div>
  );
}

function useItemOptions(text: string, open: boolean) {
  const { data, isPending } = useQuery({
    ...queries.items({ q: text || undefined, size: 12 }),
    enabled: open,
  });
  const options: Option<Item>[] = (data?.items ?? []).map((item) => ({
    key: item.id,
    label: item.name,
    detail: (
      <>
        <Money amount={item.dailyRate} /> a day
      </>
    ),
    value: item,
  }));
  return { options, pending: isPending };
}

export function ItemSearch({ label, onSelect }: { label: string; onSelect: (item: Item) => void }) {
  return (
    <Combobox
      label={label}
      placeholder="Search the catalogue"
      useOptions={useItemOptions}
      onSelect={onSelect}
    />
  );
}

export function OrderLines({
  draft,
  onChange,
  chooseUnits,
}: {
  draft: OrderDraft;
  onChange: (lines: DraftLine[]) => void;
  /** Lets a person pick the exact units. Only a direct booking can carry them. */
  chooseUnits?: boolean;
}) {
  const { lines } = draft;
  return (
    <div className="order-lines">
      {lines.length > 0 && (
        <ul>
          {lines.map((line) => (
            <OrderLine
              key={line.key}
              line={line}
              draft={draft}
              chooseUnits={chooseUnits ?? false}
              onChange={(next) => {
                onChange(lines.map((l) => (l.key === line.key ? next : l)));
              }}
              onRemove={() => {
                onChange(lines.filter((l) => l.key !== line.key));
              }}
            />
          ))}
        </ul>
      )}
      <ItemSearch
        label={lines.length === 0 ? 'Add an item' : 'Add another item'}
        onSelect={(item) => {
          onChange([...lines, newLine(toDraftItem(item))]);
        }}
      />
    </div>
  );
}

function OrderLine({
  line,
  draft,
  chooseUnits,
  onChange,
  onRemove,
}: {
  line: DraftLine;
  draft: OrderDraft;
  chooseUnits: boolean;
  onChange: (line: DraftLine) => void;
  onRemove: () => void;
}) {
  const { shop } = useSession();
  const instants = periodInstants(draft.period, shop.timezone);
  const { days } = workingTotals(draft, shop.timezone);
  const quantity = quantityOf(line);
  const { item } = line;
  const availability = useQuery({
    ...queries.availability(item?.itemId ?? '', instants?.startAt ?? '', instants?.endAt ?? ''),
    enabled: Boolean(item && instants),
  });
  const free = availability.data?.availableQuantity;
  const short = free !== undefined && quantity !== null && quantity > free;
  const open = !item || line.needsReview;
  const name = item?.name ?? line.phrase ?? 'New line';

  return (
    <li className={classes('order-line', open && 'is-open', short && 'is-short')}>
      <div className="order-item">
        {line.phrase && <span className="said">“{line.phrase}”</span>}
        {item ? (
          <strong>{item.name}</strong>
        ) : (
          <strong className="unmatched">Not in the catalogue</strong>
        )}
        {item && (
          <span className="muted">
            <Money amount={item.dailyRate} /> a day, deposit <Money amount={item.deposit} /> each
          </span>
        )}
      </div>

      <Field label="Quantity" className="order-quantity">
        {(control) => (
          <input
            {...control}
            aria-label={`Quantity of ${name}`}
            inputMode="numeric"
            value={line.quantity}
            onChange={(event) => {
              onChange({ ...line, quantity: event.target.value.trim(), unitIds: [] });
            }}
          />
        )}
      </Field>

      <div className="order-free" aria-live="polite">
        {!item || !instants ? (
          <span className="muted">{item ? 'Pick dates' : ''}</span>
        ) : availability.isError ? (
          <span className="muted">Could not check</span>
        ) : free === undefined ? (
          <span className="muted">Checking</span>
        ) : (
          <span className={short ? 'free-short' : 'free-ok'}>
            {free === 0 ? 'None free' : `${short ? 'Only ' : ''}${free} free`}
          </span>
        )}
      </div>

      <div className="order-total">
        {item && quantity && days ? (
          <Money amount={sumProducts([{ amount: item.dailyRate, times: quantity * days }])} />
        ) : (
          <span className="muted">–</span>
        )}
      </div>

      <Button small variant="quiet" aria-label={`Remove ${name}`} onClick={onRemove}>
        Remove
      </Button>

      {open && (
        <div className="order-review">
          {item && (
            <Button
              small
              variant="primary"
              onClick={() => {
                onChange({ ...line, needsReview: false });
              }}
            >
              Yes, {item.name}
            </Button>
          )}
          {line.candidates
            .filter((candidate) => candidate.itemId !== item?.itemId)
            .map((candidate) => (
              <CandidateButton
                key={candidate.itemId}
                itemId={candidate.itemId}
                name={candidate.name}
                onPick={(picked) => {
                  onChange({ ...line, item: toDraftItem(picked), needsReview: false });
                }}
              />
            ))}
          <ItemSearch
            label={item ? 'Or another item' : `What is "${line.phrase ?? 'this'}"?`}
            onSelect={(picked) => {
              onChange({ ...line, item: toDraftItem(picked), needsReview: false });
            }}
          />
        </div>
      )}

      {chooseUnits && item?.kind === 'UNIQUE' && availability.data && quantity !== null && (
        <fieldset className="unit-choice">
          <legend>
            Units{' '}
            <span className="muted">
              {line.unitIds.length === 0
                ? 'picked for you unless you choose'
                : `${line.unitIds.length} of ${quantity} chosen`}
            </span>
          </legend>
          {availability.data.units.map((unit) => {
            const checked = line.unitIds.includes(unit.unitId);
            return (
              <label key={unit.unitId} className={classes('unit-option', checked && 'is-on')}>
                <input
                  type="checkbox"
                  checked={checked}
                  disabled={!unit.available || (!checked && line.unitIds.length >= quantity)}
                  onChange={() => {
                    onChange({
                      ...line,
                      unitIds: checked
                        ? line.unitIds.filter((id) => id !== unit.unitId)
                        : [...line.unitIds, unit.unitId],
                    });
                  }}
                />
                <UnitTag tag={unit.tag} condition={unit.condition} />
                {!unit.available && <span className="muted">taken</span>}
              </label>
            );
          })}
        </fieldset>
      )}
    </li>
  );
}

function CandidateButton({
  itemId,
  name,
  onPick,
}: {
  itemId: string;
  name: string;
  onPick: (item: Item) => void;
}) {
  const item = useQuery(queries.item(itemId));
  return (
    <Button
      small
      busy={item.isPending}
      disabled={item.isError}
      onClick={() => {
        if (item.data) onPick(item.data);
      }}
    >
      {name}
    </Button>
  );
}

export function OrderTotals({ draft }: { draft: OrderDraft }) {
  const { shop } = useSession();
  const totals = workingTotals(draft, shop.timezone);
  const { period } = draft;
  return (
    <dl className="totals">
      <div>
        <dt>
          Rent
          {totals.days !== null && (
            <span className="muted">
              {' '}
              for {plural(totals.days, 'day')}, {formatDate(period.startDate, shop.timezone)}
              {period.endDate !== period.startDate &&
                ` to ${formatDate(period.endDate, shop.timezone)}`}
            </span>
          )}
        </dt>
        <dd>{totals.rental ? <Money amount={totals.rental} /> : 'Needs dates'}</dd>
      </div>
      <div>
        <dt>Refundable deposit</dt>
        <dd>
          <Money amount={totals.deposit} />
        </dd>
      </div>
      <p className="hint">Working total. The price is fixed when you save.</p>
    </dl>
  );
}

export function OpenPoints({ points }: { points: string[] }) {
  if (points.length === 0) return null;
  return (
    <div className="open-points">
      <p>{plural(points.length, 'thing')} left to settle</p>
      <ul>
        {points.map((point) => (
          <li key={point}>{point}</li>
        ))}
      </ul>
    </div>
  );
}
