import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { client, unwrap } from '../api/client';
import { ApiError } from '../api/errors';
import { queries } from '../api/queries';
import type { Customer } from '../api/types';
import { useSession } from '../auth/AuthProvider';
import { ErrorNotice, QueryView, useToast } from '../components/feedback';
import { SearchField } from '../components/SearchField';
import {
  Button,
  ButtonLink,
  Dialog,
  EmptyState,
  Field,
  PageHead,
  Pager,
  Panel,
} from '../components/ui';
import { formatDate, localDate } from '../lib/dates';
import { useUrlFilters } from '../lib/useUrlFilters';
import { BookingTable } from './booking/BookingTable';

const SOURCE = { STAFF: 'Added at the counter', PUBLIC: 'Came through the shop page' };

export function CustomersScreen() {
  const navigate = useNavigate();
  const filters = useUrlFilters();
  const [adding, setAdding] = useState(false);
  const q = filters.get('q');
  const query = useQuery(queries.customers({ page: filters.page, ...(q && { q }) }));
  const add = (
    <Button
      variant="primary"
      onClick={() => {
        setAdding(true);
      }}
    >
      Add a customer
    </Button>
  );
  return (
    <>
      <PageHead title="Customers" actions={add} />
      <div className="filters">
        <SearchField
          label="Search"
          placeholder="Name, phone or email"
          value={q}
          onSearch={(text) => {
            filters.set({ q: text });
          }}
        />
      </div>
      <QueryView query={query} rows={8}>
        {(page) =>
          page.items.length === 0 ? (
            q ? (
              <EmptyState title={`Nobody found for "${q}"`} />
            ) : (
              <EmptyState title="No customers yet" action={add}>
                They are also added when you make a quote or a booking.
              </EmptyState>
            )
          ) : (
            <>
              <div className="table-wrap">
                <table className="table table-cards">
                  <thead>
                    <tr>
                      <th scope="col">Name</th>
                      <th scope="col">Phone</th>
                      <th scope="col">Email</th>
                      <th scope="col">Source</th>
                    </tr>
                  </thead>
                  <tbody>
                    {page.items.map((customer) => (
                      <tr key={customer.id}>
                        <th scope="row">
                          <Link to={`/customers/${customer.id}`}>{customer.name}</Link>
                        </th>
                        <td data-label="Phone">{customer.phone ?? <None />}</td>
                        <td data-label="Email">{customer.email ?? <None />}</td>
                        <td data-label="Source">{SOURCE[customer.source]}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <Pager {...page} noun="customers" onPage={filters.setPage} />
            </>
          )
        }
      </QueryView>
      {adding && (
        <CustomerForm
          onClose={() => {
            setAdding(false);
          }}
          onSaved={(customer) => {
            void navigate(`/customers/${customer.id}`);
          }}
        />
      )}
    </>
  );
}

function None() {
  return <span className="muted">None</span>;
}

export function CustomerScreen() {
  const { customerId = '' } = useParams();
  const { shop } = useSession();
  const [editing, setEditing] = useState(false);
  const [page, setPage] = useState(0);
  const query = useQuery(queries.customer(customerId));
  const bookings = useQuery(queries.bookings({ customerId, page }));
  return (
    <QueryView query={query}>
      {(customer) => (
        <>
          <PageHead
            title={customer.name}
            lead={`${SOURCE[customer.source]} on ${formatDate(localDate(customer.createdAt, shop.timezone), shop.timezone)}`}
            actions={
              <>
                <Button
                  onClick={() => {
                    setEditing(true);
                  }}
                >
                  Edit customer
                </Button>
                <ButtonLink variant="primary" to={`/bookings/new?customer=${customer.id}`}>
                  New booking
                </ButtonLink>
              </>
            }
          />
          <dl className="contact">
            <div>
              <dt>Phone</dt>
              <dd>
                {customer.phone ? <a href={`tel:${customer.phone}`}>{customer.phone}</a> : <None />}
              </dd>
            </div>
            <div>
              <dt>Email</dt>
              <dd>
                {customer.email ? (
                  <a href={`mailto:${customer.email}`}>{customer.email}</a>
                ) : (
                  <None />
                )}
              </dd>
            </div>
            <div>
              <dt>Notes</dt>
              <dd className="prose">{customer.notes ?? <None />}</dd>
            </div>
          </dl>
          <Panel title="Bookings">
            <QueryView query={bookings}>
              {(data) =>
                data.items.length === 0 ? (
                  <EmptyState title="No bookings yet" />
                ) : (
                  <>
                    <BookingTable bookings={data.items} withCustomer={false} />
                    <Pager {...data} noun="bookings" onPage={setPage} />
                  </>
                )
              }
            </QueryView>
          </Panel>
          {editing && (
            <CustomerForm
              customer={customer}
              onClose={() => {
                setEditing(false);
              }}
            />
          )}
        </>
      )}
    </QueryView>
  );
}

function CustomerForm({
  customer,
  onClose,
  onSaved,
}: {
  customer?: Customer;
  onClose: () => void;
  onSaved?: (customer: Customer) => void;
}) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const [values, setValues] = useState({
    name: customer?.name ?? '',
    phone: customer?.phone ?? '',
    email: customer?.email ?? '',
    notes: customer?.notes ?? '',
  });
  const save = useMutation({
    mutationFn: () => {
      const body = {
        name: values.name.trim(),
        phone: values.phone.trim() || null,
        email: values.email.trim() || null,
        notes: values.notes.trim() || null,
      };
      return customer
        ? unwrap(
            client.PUT('/api/v1/customers/{customerId}', {
              params: { path: { customerId: customer.id } },
              body,
            }),
          )
        : unwrap(client.POST('/api/v1/customers', { body }));
    },
    onSuccess: (saved) => {
      void queryClient.invalidateQueries({ queryKey: ['customers'] });
      void queryClient.invalidateQueries({ queryKey: ['bookings'] });
      toast('Customer saved');
      onClose();
      onSaved?.(saved);
    },
  });
  const errors = save.error instanceof ApiError ? save.error.fieldErrors : {};
  const text = (label: string, key: 'name' | 'phone' | 'email', type: string) => (
    <Field label={label} optional={key !== 'name'} error={errors[key]}>
      {(control) => (
        <input
          {...control}
          type={type}
          autoComplete="off"
          value={values[key]}
          onChange={(event) => {
            setValues({ ...values, [key]: event.target.value });
          }}
        />
      )}
    </Field>
  );
  return (
    <Dialog title={customer ? `Edit ${customer.name}` : 'Add a customer'} onClose={onClose}>
      <form
        className="action-form"
        onSubmit={(event) => {
          event.preventDefault();
          if (values.name.trim() && !save.isPending) save.mutate();
        }}
      >
        {text('Name', 'name', 'text')}
        {text('Phone', 'phone', 'tel')}
        {text('Email', 'email', 'email')}
        <Field label="Notes" optional>
          {(control) => (
            <textarea
              {...control}
              rows={3}
              maxLength={2000}
              value={values.notes}
              onChange={(event) => {
                setValues({ ...values, notes: event.target.value });
              }}
            />
          )}
        </Field>
        <ErrorNotice error={save.error} />
        <div className="dialog-foot">
          <Button
            type="submit"
            variant="primary"
            busy={save.isPending}
            disabled={!values.name.trim()}
          >
            Save customer
          </Button>
        </div>
      </form>
    </Dialog>
  );
}
