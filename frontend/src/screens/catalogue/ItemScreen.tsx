import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useParams } from 'react-router';
import { client, unwrap } from '../../api/client';
import { queries } from '../../api/queries';
import type { Item, ItemUnit, UnitCondition } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { Money, UnitTag } from '../../components/domain';
import { ErrorNotice, QueryView, useToast } from '../../components/feedback';
import { ItemPicture } from '../../components/ItemPicture';
import {
  Button,
  ButtonLink,
  Dialog,
  EmptyState,
  Field,
  PageHead,
  Pager,
  Panel,
} from '../../components/ui';
import { addDays, today } from '../../lib/dates';
import { CONDITION_LABEL, plural } from '../../lib/labels';
import { Planner, PlannerLegend } from '../calendar/Planner';
import { RangeControls } from '../calendar/RangeControls';
import { ItemForm } from './ItemForm';

export function ItemScreen() {
  const { itemId = '' } = useParams();
  const query = useQuery(queries.item(itemId));
  return (
    <QueryView query={query} rows={8}>
      {(item) => <ItemDetails item={item} />}
    </QueryView>
  );
}

function ItemDetails({ item }: { item: Item }) {
  const { shop, isOwner } = useSession();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [retiring, setRetiring] = useState(false);
  const [range, setRange] = useState(() => ({ from: addDays(today(shop.timezone), -4), days: 14 }));

  const setActive = useMutation({
    mutationFn: async (active: boolean) => {
      const params = { path: { itemId: item.id } };
      if (!active) {
        await unwrap(client.DELETE('/api/v1/items/{itemId}', { params }));
        return;
      }
      await unwrap(
        client.PUT('/api/v1/items/{itemId}', {
          params,
          body: {
            name: item.name,
            description: item.description ?? null,
            dailyRate: item.dailyRate,
            deposit: item.deposit,
            bufferHours: item.bufferHours,
            ...(item.kind === 'BULK' && { totalQuantity: item.totalQuantity }),
            active: true,
            version: item.version,
          },
        }),
      );
    },
    onSuccess: (_, active) => {
      void queryClient.invalidateQueries({ queryKey: ['items'] });
      setRetiring(false);
      toast(active ? 'Back in the catalogue' : 'Item retired');
    },
  });

  return (
    <>
      <PageHead
        title={
          <>
            {item.name} {!item.active && <span className="status status-closed">Retired</span>}
          </>
        }
        lead={item.description}
        actions={
          <>
            {isOwner && item.active && (
              <Button
                variant="quiet"
                onClick={() => {
                  setActive.reset();
                  setRetiring(true);
                }}
              >
                Retire
              </Button>
            )}
            {isOwner && !item.active && (
              <Button
                busy={setActive.isPending}
                onClick={() => {
                  setActive.mutate(true);
                }}
              >
                Rent it out again
              </Button>
            )}
            {isOwner && (
              <Button
                onClick={() => {
                  setEditing(true);
                }}
              >
                Edit item
              </Button>
            )}
            {item.active && (
              <ButtonLink variant="primary" to={`/bookings/new?item=${item.id}`}>
                Book this item
              </ButtonLink>
            )}
          </>
        }
      />
      {!retiring && <ErrorNotice error={setActive.error} />}
      <div className="item-facts">
        <ItemPicture name={item.name} />
        <dl>
          <div>
            <dt>Per day</dt>
            <dd>
              <Money amount={item.dailyRate} />
            </dd>
          </div>
          <div>
            <dt>Deposit each</dt>
            <dd>
              <Money amount={item.deposit} />
            </dd>
          </div>
          <div>
            <dt>Cleaning time</dt>
            <dd>{plural(item.bufferHours, 'hour')}</dd>
          </div>
          <div>
            <dt>{item.kind === 'UNIQUE' ? 'Units fit to rent' : 'Stock'}</dt>
            <dd>{item.totalQuantity}</dd>
          </div>
        </dl>
      </div>

      <Panel
        title="Calendar"
        aside={<RangeControls from={range.from} days={range.days} onChange={setRange} />}
      >
        <PlannerLegend />
        <Planner items={[item]} range={range} linkItems={false} />
      </Panel>

      {item.kind === 'UNIQUE' && <Units item={item} />}

      {editing && (
        <ItemForm
          item={item}
          onClose={() => {
            setEditing(false);
          }}
        />
      )}
      {retiring && (
        <Dialog
          title={`Retire ${item.name}`}
          onClose={() => {
            setRetiring(false);
          }}
        >
          <p>It leaves the catalogue and the shop page. Past bookings keep it.</p>
          <ErrorNotice error={setActive.error} />
          <div className="dialog-foot">
            <Button
              variant="danger"
              busy={setActive.isPending}
              onClick={() => {
                setActive.mutate(false);
              }}
            >
              Retire item
            </Button>
          </div>
        </Dialog>
      )}
    </>
  );
}

function Units({ item }: { item: Item }) {
  const { isOwner } = useSession();
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<ItemUnit | 'new' | null>(null);
  const query = useQuery(queries.units(item.id, { page }));
  const add = isOwner && (
    <Button
      small
      onClick={() => {
        setEditing('new');
      }}
    >
      Add a unit
    </Button>
  );
  return (
    <Panel title="Units" aside={add}>
      <QueryView query={query}>
        {(data) =>
          data.items.length === 0 ? (
            <EmptyState title="No units yet">
              {isOwner
                ? 'Give every piece its own tag, so you know exactly which one went out.'
                : 'An owner adds the units.'}
            </EmptyState>
          ) : (
            <>
              <div className="table-wrap">
                <table className="table">
                  <thead>
                    <tr>
                      <th scope="col">Tag</th>
                      <th scope="col">Condition</th>
                      <th scope="col">Notes</th>
                      {isOwner && (
                        <th scope="col">
                          <span className="visually-hidden">Change</span>
                        </th>
                      )}
                    </tr>
                  </thead>
                  <tbody>
                    {data.items.map((unit) => (
                      <tr key={unit.id} className={unit.active ? undefined : 'is-retired'}>
                        <th scope="row">
                          <UnitTag tag={unit.tag} condition={unit.condition} />
                        </th>
                        <td>
                          {CONDITION_LABEL[unit.condition]}
                          {!unit.active && <span className="muted"> (retired)</span>}
                        </td>
                        <td>{unit.notes ?? <span className="muted">None</span>}</td>
                        {isOwner && (
                          <td className="number">
                            <Button
                              small
                              variant="quiet"
                              aria-label={`Edit ${unit.tag}`}
                              onClick={() => {
                                setEditing(unit);
                              }}
                            >
                              Edit
                            </Button>
                          </td>
                        )}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <Pager {...data} noun="units" onPage={setPage} />
            </>
          )
        }
      </QueryView>
      {editing && (
        <UnitForm
          item={item}
          unit={editing === 'new' ? null : editing}
          onClose={() => {
            setEditing(null);
          }}
        />
      )}
    </Panel>
  );
}

function UnitForm({
  item,
  unit,
  onClose,
}: {
  item: Item;
  unit: ItemUnit | null;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const [tag, setTag] = useState(unit?.tag ?? '');
  const [condition, setCondition] = useState<UnitCondition>(unit?.condition ?? 'GOOD');
  const [notes, setNotes] = useState(unit?.notes ?? '');
  const [active, setActive] = useState(unit?.active ?? true);
  const save = useMutation({
    mutationFn: () => {
      const body = { tag: tag.trim(), condition, notes: notes.trim() || null };
      return unit
        ? unwrap(
            client.PUT('/api/v1/items/{itemId}/units/{unitId}', {
              params: { path: { itemId: item.id, unitId: unit.id } },
              body: { ...body, active },
            }),
          )
        : unwrap(
            client.POST('/api/v1/items/{itemId}/units', {
              params: { path: { itemId: item.id } },
              body,
            }),
          );
    },
    onSuccess: () => {
      for (const key of ['items', 'calendar', 'availability']) {
        void queryClient.invalidateQueries({ queryKey: [key] });
      }
      toast('Unit saved');
      onClose();
    },
  });
  return (
    <Dialog title={unit ? `Edit ${unit.tag}` : `Add a unit of ${item.name}`} onClose={onClose}>
      <form
        className="action-form"
        onSubmit={(event) => {
          event.preventDefault();
          if (tag.trim() && !save.isPending) save.mutate();
        }}
      >
        <Field label="Tag" hint="What is written on the piece, for example CAM-04.">
          {(control) => (
            <input
              {...control}
              maxLength={60}
              value={tag}
              onChange={(event) => {
                setTag(event.target.value);
              }}
            />
          )}
        </Field>
        <Field label="Condition" hint="A unit that needs repair is not offered for new bookings.">
          {(control) => (
            <select
              {...control}
              value={condition}
              onChange={(event) => {
                setCondition(event.target.value as UnitCondition);
              }}
            >
              {Object.entries(CONDITION_LABEL).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          )}
        </Field>
        <Field label="Notes" optional>
          {(control) => (
            <textarea
              {...control}
              rows={2}
              maxLength={500}
              value={notes}
              onChange={(event) => {
                setNotes(event.target.value);
              }}
            />
          )}
        </Field>
        {unit && (
          <label className="check-row">
            <input
              type="checkbox"
              checked={!active}
              onChange={(event) => {
                setActive(!event.target.checked);
              }}
            />
            Retired, no longer rented out
          </label>
        )}
        <ErrorNotice error={save.error} />
        <div className="dialog-foot">
          <Button type="submit" variant="primary" busy={save.isPending} disabled={!tag.trim()}>
            Save unit
          </Button>
        </div>
      </form>
    </Dialog>
  );
}
