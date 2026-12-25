import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { client, unwrap } from '../../api/client';
import { ApiError } from '../../api/errors';
import { queries } from '../../api/queries';
import type { Role, User } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { ErrorNotice, QueryView, useToast } from '../../components/feedback';
import { Button, Dialog, Field, Pager, Panel } from '../../components/ui';

const ROLE: Record<Role, string> = { OWNER: 'Owner', STAFF: 'Staff' };

export function Users() {
  const { user: me } = useSession();
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<User | 'new' | null>(null);
  const query = useQuery(queries.users(page));
  return (
    <Panel
      title="People"
      aside={
        <Button
          small
          onClick={() => {
            setEditing('new');
          }}
        >
          Add a person
        </Button>
      }
    >
      <QueryView query={query}>
        {(data) => (
          <>
            <div className="table-wrap">
              <table className="table">
                <thead>
                  <tr>
                    <th scope="col">Name</th>
                    <th scope="col">Email</th>
                    <th scope="col">Role</th>
                    <th scope="col">
                      <span className="visually-hidden">Change</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {data.items.map((user) => (
                    <tr key={user.id} className={user.active ? undefined : 'is-retired'}>
                      <th scope="row">
                        {user.name}
                        {user.id === me.id && <span className="muted"> (you)</span>}
                      </th>
                      <td>{user.email}</td>
                      <td>
                        {ROLE[user.role]}
                        {!user.active && <span className="muted"> (no access)</span>}
                      </td>
                      <td className="number">
                        <Button
                          small
                          variant="quiet"
                          aria-label={`Edit ${user.name}`}
                          onClick={() => {
                            setEditing(user);
                          }}
                        >
                          Edit
                        </Button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pager {...data} noun="people" onPage={setPage} />
          </>
        )}
      </QueryView>
      {editing && (
        <UserForm
          user={editing === 'new' ? null : editing}
          onClose={() => {
            setEditing(null);
          }}
        />
      )}
    </Panel>
  );
}

function UserForm({ user, onClose }: { user: User | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const [name, setName] = useState(user?.name ?? '');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [role, setRole] = useState<Role>(user?.role ?? 'STAFF');
  const [active, setActive] = useState(user?.active ?? true);
  const save = useMutation({
    mutationFn: () =>
      user
        ? unwrap(
            client.PATCH('/api/v1/users/{userId}', {
              params: { path: { userId: user.id } },
              body: { name: name.trim(), role, active, ...(password && { password }) },
            }),
          )
        : unwrap(
            client.POST('/api/v1/users', {
              body: { name: name.trim(), email: email.trim(), password, role },
            }),
          ),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['users'] });
      toast('Person saved');
      onClose();
    },
  });
  const errors = save.error instanceof ApiError ? save.error.fieldErrors : {};
  const passwordOk = password.length >= 8 || (user !== null && password === '');
  const ready = name.trim() !== '' && passwordOk && (user !== null || email.includes('@'));
  return (
    <Dialog title={user ? `Edit ${user.name}` : 'Add a person'} onClose={onClose}>
      <form
        className="action-form"
        onSubmit={(event) => {
          event.preventDefault();
          if (ready && !save.isPending) save.mutate();
        }}
      >
        <Field label="Name" error={errors.name}>
          {(control) => (
            <input
              {...control}
              maxLength={120}
              autoComplete="off"
              value={name}
              onChange={(event) => {
                setName(event.target.value);
              }}
            />
          )}
        </Field>
        {!user && (
          <Field label="Email" error={errors.email}>
            {(control) => (
              <input
                {...control}
                type="email"
                autoComplete="off"
                value={email}
                onChange={(event) => {
                  setEmail(event.target.value);
                }}
              />
            )}
          </Field>
        )}
        <Field
          label={user ? 'New password' : 'Password'}
          optional={user !== null}
          hint={
            user
              ? 'At least 8 characters. A new password signs this person out everywhere.'
              : 'At least 8 characters.'
          }
          error={errors.password}
        >
          {(control) => (
            <input
              {...control}
              type="password"
              autoComplete="new-password"
              maxLength={72}
              value={password}
              onChange={(event) => {
                setPassword(event.target.value);
              }}
            />
          )}
        </Field>
        <Field label="Role" hint="Owners also see revenue and change the catalogue and settings.">
          {(control) => (
            <select
              {...control}
              value={role}
              onChange={(event) => {
                setRole(event.target.value as Role);
              }}
            >
              {Object.entries(ROLE).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          )}
        </Field>
        {user && (
          <label className="check-row">
            <input
              type="checkbox"
              checked={active}
              onChange={(event) => {
                setActive(event.target.checked);
              }}
            />
            Can sign in
          </label>
        )}
        <ErrorNotice error={save.error} />
        <div className="dialog-foot">
          <Button type="submit" variant="primary" busy={save.isPending} disabled={!ready}>
            Save person
          </Button>
        </div>
      </form>
    </Dialog>
  );
}
