import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, Navigate, useLocation } from 'react-router';
import { client, unwrap } from '../../api/client';
import { hasCode } from '../../api/errors';
import { queries } from '../../api/queries';
import { startSession } from '../../api/session';
import { useAuth } from '../../auth/AuthProvider';
import { ErrorNotice } from '../../components/feedback';
import { Button, Field } from '../../components/ui';
import { AuthFrame } from './AuthFrame';

interface Credentials {
  email: string;
  password: string;
  shopSlug?: string;
}

export function LoginScreen() {
  const { state } = useAuth();
  const from = (useLocation().state as { from?: string } | null)?.from ?? '/';
  const config = useQuery(queries.publicConfig());
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const login = useMutation({
    mutationFn: (credentials: Credentials) =>
      unwrap(client.POST('/api/v1/auth/login', { body: credentials })),
    onSuccess: startSession,
  });

  if (state.status === 'signed-in') return <Navigate to={from} replace />;

  const demo = config.data?.demo;
  const shops = hasCode(login.error, 'SHOP_REQUIRED') ? (login.error.problem.shops ?? []) : [];
  const usingDemo = login.isPending && login.variables.email === demo?.email;
  return (
    <AuthFrame title="Sign in">
      {state.status === 'signed-out' && state.reason === 'expired' && (
        <p className="notice" role="status">
          Your session ended. Sign in and you go back to where you were.
        </p>
      )}
      {demo && (
        <div className="demo-ticket">
          <p>
            <strong>Just looking?</strong> Open the demo shop with made up data. It is reset every{' '}
            {demo.resetEveryHours} hours.
          </p>
          <Button
            variant="primary"
            busy={usingDemo}
            onClick={() => {
              login.mutate({
                email: demo.email,
                password: demo.password,
                shopSlug: demo.shopSlug,
              });
            }}
          >
            Open the demo shop
          </Button>
        </div>
      )}
      <form
        className="action-form"
        onSubmit={(event) => {
          event.preventDefault();
          if (!login.isPending) login.mutate({ email: email.trim(), password });
        }}
      >
        <Field label="Email">
          {(control) => (
            <input
              {...control}
              type="email"
              required
              autoComplete="username"
              value={email}
              onChange={(event) => {
                setEmail(event.target.value);
              }}
            />
          )}
        </Field>
        <Field label="Password">
          {(control) => (
            <input
              {...control}
              type="password"
              required
              autoComplete="current-password"
              value={password}
              onChange={(event) => {
                setPassword(event.target.value);
              }}
            />
          )}
        </Field>
        {shops.length > 0 ? (
          <fieldset className="shop-choice">
            <legend>You work in more than one shop. Which one?</legend>
            {shops.map((shop) => (
              <Button
                key={shop.slug}
                onClick={() => {
                  login.mutate({ email: email.trim(), password, shopSlug: shop.slug });
                }}
              >
                {shop.name}
              </Button>
            ))}
          </fieldset>
        ) : (
          <ErrorNotice error={login.error} />
        )}
        <div>
          <Button type="submit" busy={login.isPending && !usingDemo}>
            Sign in
          </Button>
        </div>
      </form>
      <p>
        New here? <Link to="/signup">Set up your shop</Link>
      </p>
    </AuthFrame>
  );
}
