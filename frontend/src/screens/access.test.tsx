import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { apiUrl } from '../api/config';
import { openApp } from '../test/app';
import { server } from '../test/server';

const address = () => screen.getByTestId('address').textContent;

describe('signing in', () => {
  it('opens the demo shop with one button and labels its data', async () => {
    const { user } = openApp('/login', null);
    await user.click(await screen.findByRole('button', { name: 'Open the demo shop' }));
    expect(await screen.findByText(/Demo data\. Every name/)).toBeVisible();
    expect(await screen.findByText('Should be back already')).toBeVisible();
  });

  it('goes back to the intended page after the session ended', async () => {
    const { user, revokeSessions } = openApp('/customers?q=asha');
    expect(await screen.findByText('Asha Demo')).toBeVisible();
    revokeSessions();
    await user.click(screen.getByRole('link', { name: 'Asha Demo' }));
    expect(await screen.findByText(/Your session ended/)).toBeVisible();

    await user.type(screen.getByLabelText('Email'), 'staff@demo.example');
    await user.type(screen.getByLabelText('Password'), 'demo-password');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Asha Demo' })).toBeVisible();
    expect(address()).toMatch(/^\/customers\/[\w-]+$/);
  });

  it('asks for the shop when the account belongs to several', async () => {
    const { user } = openApp('/login', null);
    server.use(
      http.post(
        apiUrl('/api/v1/auth/login'),
        () =>
          HttpResponse.json(
            {
              type: 'urn:rental-desk:problem:shop-required',
              title: 'Choose a shop',
              status: 409,
              detail: 'Choose a shop',
              instance: '/api/v1/auth/login',
              code: 'SHOP_REQUIRED',
              traceId: 'test',
              shops: [
                { slug: 'demo-rentals', name: 'Demo Rentals' },
                { slug: 'second-shop', name: 'Second Shop' },
              ],
            },
            { status: 409, headers: { 'Content-Type': 'application/problem+json' } },
          ),
        { once: true },
      ),
    );
    await user.type(await screen.findByLabelText('Email'), 'owner@demo.example');
    await user.type(screen.getByLabelText('Password'), 'demo-password');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    await user.click(await screen.findByRole('button', { name: 'Demo Rentals' }));
    await waitFor(() => {
      expect(address()).toBe('/');
    });
  });

  it('signs out', async () => {
    const { user } = openApp('/settings');
    await user.click(await screen.findByRole('button', { name: 'Sign out' }));
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeVisible();
    expect(screen.queryByText(/Your session ended/)).toBeNull();
    expect(localStorage).toHaveLength(0);
  });
});

describe('roles', () => {
  it('hides figures and changes from staff', async () => {
    openApp('/reports', 'STAFF');
    const reports = await screen.findByRole('navigation', { name: 'Reports' });
    expect(
      within(reports)
        .getAllByRole('link')
        .map((link) => link.textContent),
    ).toEqual(['Upcoming', 'Overdue']);
  });

  it('tells staff who can see a report they opened by its address', async () => {
    openApp('/reports/revenue', 'STAFF');
    expect(await screen.findByText('Owners only')).toBeVisible();
  });

  it('shows the settings to staff without letting them change anything', async () => {
    openApp('/settings', 'STAFF');
    expect(await screen.findByLabelText('Shop name')).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Save settings' })).toBeNull();
  });
});

describe('screens for owners', () => {
  it.each([
    ['/bookings', 'Bookings', 'RD-1001'],
    ['/catalogue', 'Catalogue', 'Banquet Chair'],
    ['/customers', 'Customers', 'Asha Demo'],
    ['/reports/overdue', 'Reports', '1200.00'],
    ['/reports/revenue', 'Reports', 'All months'],
    ['/reports/utilisation', 'Reports', 'Banquet Chair'],
    ['/settings', 'Settings', 'Demo Staff'],
  ])('%s opens', async (path, heading, content) => {
    openApp(path);
    expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeVisible();
    if (content !== '1200.00') expect(await screen.findByText(content)).toBeVisible();
    else expect(await screen.findAllByRole('link', { name: 'Take back' })).toHaveLength(2);
  });

  it('shows an empty shop its first step', async () => {
    const { db } = openApp('/');
    db.items = [];
    db.bookings = [];
    expect(await screen.findByText('Your counter is ready')).toBeVisible();
    expect(await screen.findByText('Nobody picks up today.')).toBeVisible();
  });

  it('offers another try when a list cannot be loaded', async () => {
    const { user } = openApp('/customers');
    server.use(
      http.get(
        apiUrl('/api/v1/customers'),
        () =>
          HttpResponse.json(
            {
              type: 'urn:rental-desk:problem:internal-error',
              title: 'Unexpected failure',
              status: 500,
              detail: 'Unexpected failure',
              instance: '/api/v1/customers',
              code: 'INTERNAL_ERROR',
              traceId: 'abc',
            },
            { status: 500, headers: { 'Content-Type': 'application/problem+json' } },
          ),
        { once: true },
      ),
    );
    await user.click(await screen.findByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Asha Demo')).toBeVisible();
  });
});
