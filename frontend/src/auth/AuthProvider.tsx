import { useQueryClient } from '@tanstack/react-query';
import { createContext, type ReactNode, useContext, useEffect, useMemo, useState } from 'react';
import { client } from '../api/client';
import {
  endSession,
  hasStoredSession,
  onSession,
  readRefreshToken,
  refreshSession,
  type Session,
  watchOtherTabs,
} from '../api/session';
import type { Shop } from '../api/types';

type AuthState =
  | { status: 'restoring' }
  | { status: 'unreachable' }
  | { status: 'signed-out'; reason: 'none' | 'expired' | 'chosen' }
  | { status: 'signed-in'; session: Session };

interface Auth {
  state: AuthState;
  restore: () => void;
  signOut: () => void;
  updateShop: (shop: Shop) => void;
}

const AuthContext = createContext<Auth | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [state, setState] = useState<AuthState>(() =>
    hasStoredSession() ? { status: 'restoring' } : { status: 'signed-out', reason: 'none' },
  );

  useEffect(() => {
    let currentUser: string | null = null;
    const stopListening = onSession((event) => {
      const userId = event.type === 'signed-in' ? event.session.user.id : null;
      // Nothing of one person or shop may stay on screen for the next.
      if (currentUser !== null && currentUser !== userId) queryClient.clear();
      currentUser = userId;
      setState(
        event.type === 'signed-in'
          ? { status: 'signed-in', session: event.session }
          : { status: 'signed-out', reason: event.chosen ? 'chosen' : 'expired' },
      );
    });
    const stopWatching = watchOtherTabs();
    return () => {
      stopListening();
      stopWatching();
    };
  }, [queryClient]);

  const auth = useMemo<Auth>(
    () => ({
      state,
      restore: () => {
        setState({ status: 'restoring' });
        refreshSession().catch(() => {
          setState((now) => (now.status === 'restoring' ? { status: 'unreachable' } : now));
        });
      },
      signOut: () => {
        const refreshToken = readRefreshToken();
        endSession(true);
        if (refreshToken) {
          // The person is signed out here whatever the server answers.
          client.POST('/api/v1/auth/logout', { body: { refreshToken } }).catch(() => undefined);
        }
      },
      updateShop: (shop) => {
        setState((now) =>
          now.status === 'signed-in' ? { ...now, session: { ...now.session, shop } } : now,
        );
      },
    }),
    [state],
  );

  const { restore } = auth;
  const restoring = state.status === 'restoring';
  useEffect(() => {
    if (restoring) restore();
    // Runs for the first render only; later calls come from the retry button.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return <AuthContext value={auth}>{children}</AuthContext>;
}

export function useAuth(): Auth {
  const auth = useContext(AuthContext);
  if (!auth) throw new Error('useAuth needs an AuthProvider');
  return auth;
}

export function useSession(): Session & { isOwner: boolean } {
  const { state } = useAuth();
  if (state.status !== 'signed-in') throw new Error('This screen needs a signed in person');
  return { ...state.session, isOwner: state.session.user.role === 'OWNER' };
}
