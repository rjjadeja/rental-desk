import { useEffect, useRef, useState } from 'react';
import { Link, Navigate, NavLink, Outlet, useLocation } from 'react-router';
import { useAuth } from '../auth/AuthProvider';
import { Button, EmptyState, Loading } from '../components/ui';
import { formatDate, formatTime, today } from '../lib/dates';

const TABS = [
  { to: '/', label: 'Today', end: true },
  { to: '/bookings', label: 'Bookings' },
  { to: '/calendar', label: 'Calendar' },
  { to: '/catalogue', label: 'Catalogue' },
  { to: '/customers', label: 'Customers' },
  { to: '/reports', label: 'Reports' },
  { to: '/settings', label: 'Settings' },
];

/** The frame of the staff screens. The tabs are cut like the ones of a card index. */
export function Layout() {
  const { state, restore, signOut } = useAuth();
  const { pathname, search } = useLocation();
  const main = useRef<HTMLElement>(null);
  const firstPath = useRef(pathname);
  useEffect(() => {
    if (firstPath.current === pathname) return;
    firstPath.current = pathname;
    window.scrollTo(0, 0);
    main.current?.focus({ preventScroll: true });
  }, [pathname]);

  if (state.status === 'restoring') {
    return (
      <div className="page">
        <Loading rows={6} label="Opening your shop" />
      </div>
    );
  }
  if (state.status === 'unreachable') {
    return (
      <div className="page">
        <EmptyState
          title="Your shop could not be opened"
          action={<Button onClick={restore}>Try again</Button>}
        >
          You are still signed in. The server did not answer.
        </EmptyState>
      </div>
    );
  }
  if (state.status === 'signed-out') {
    const from = state.reason === 'chosen' ? undefined : pathname + search;
    return <Navigate to="/login" replace state={{ from }} />;
  }

  const { shop, user } = state.session;
  return (
    <>
      <a className="skip-link" href="#main">
        Skip to the content
      </a>
      <header className="top">
        <div className="top-line">
          <Link to="/" className="shop-sign">
            {shop.settings.name}
          </Link>
          <Clock zone={shop.timezone} />
          <div className="who">
            <span>
              {user.name}
              <small>{user.role === 'OWNER' ? 'Owner' : 'Staff'}</small>
            </span>
            <Button small variant="quiet" onClick={signOut}>
              Sign out
            </Button>
          </div>
        </div>
        <nav className="tabs" aria-label="Main">
          {TABS.map((tab) => (
            <NavLink key={tab.to} to={tab.to} end={tab.end ?? false}>
              {tab.label}
            </NavLink>
          ))}
        </nav>
      </header>
      {shop.isDemo && (
        <p className="demo-banner">
          Demo data. Every name, booking and figure here is made up, and the shop is reset
          regularly.
        </p>
      )}
      <main id="main" ref={main} className="page" tabIndex={-1}>
        <Outlet />
      </main>
    </>
  );
}

/** The time on the wall of the shop, wherever the person sits. */
function Clock({ zone }: { zone: string }) {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const timer = setInterval(() => {
      setNow(new Date());
    }, 10_000);
    return () => {
      clearInterval(timer);
    };
  }, []);
  return (
    <p className="clock" title={zone}>
      <span className="visually-hidden">Shop time </span>
      {formatDate(today(zone, now.getTime()), zone)} <b>{formatTime(now.toISOString(), zone)}</b>
    </p>
  );
}
