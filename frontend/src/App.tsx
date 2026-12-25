import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { lazy, Suspense } from 'react';
import { Route, Routes } from 'react-router';
import { hasCode } from './api/errors';
import { AuthProvider } from './auth/AuthProvider';
import { ToastProvider } from './components/feedback';
import { Loading } from './components/ui';
import { LoginScreen } from './screens/auth/LoginScreen';
import { SignupScreen } from './screens/auth/SignupScreen';
import { WakeNotice } from './server/WakeNotice';

const StaffApp = lazy(() => import('./StaffApp'));
const PublicShopScreen = lazy(() => import('./public-shop/PublicShopScreen'));

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        // A sleeping server is handled in the API client, so only a busy row is worth a retry.
        retry: (count, error) => count < 2 && hasCode(error, 'LOCK_TIMEOUT'),
        staleTime: 5_000,
      },
    },
  });
}

/** Needs a router around it. */
export function App({ queryClient }: { queryClient: QueryClient }) {
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <ToastProvider>
          <WakeNotice />
          <Suspense
            fallback={
              <div className="page">
                <Loading rows={6} />
              </div>
            }
          >
            <Routes>
              <Route path="/login" element={<LoginScreen />} />
              <Route path="/signup" element={<SignupScreen />} />
              <Route path="/s/:shopSlug" element={<PublicShopScreen />} />
              <Route path="*" element={<StaffApp />} />
            </Routes>
          </Suspense>
        </ToastProvider>
      </AuthProvider>
    </QueryClientProvider>
  );
}
