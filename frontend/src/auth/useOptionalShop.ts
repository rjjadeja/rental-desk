import type { Shop } from '../api/types';
import { useAuth } from './AuthProvider';

/** The signed in shop, or null on public pages. */
export function useOptionalShop(): Shop | null {
  const { state } = useAuth();
  return state.status === 'signed-in' ? state.session.shop : null;
}
