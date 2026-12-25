import { keepPreviousData, queryOptions } from '@tanstack/react-query';
import { client, unwrap } from './client';
import type { BookingSort, BookingStatus, ItemKind } from './types';

/** Changes that touch bookings or stock refresh everything that shows either of them. */
export const STOCK_KEYS = ['bookings', 'reports', 'availability', 'calendar'] as const;

export interface BookingFilters {
  page?: number;
  size?: number;
  status?: BookingStatus[];
  customerId?: string;
  q?: string;
  from?: string;
  to?: string;
  sort?: BookingSort;
}

export interface ItemFilters {
  page?: number;
  size?: number;
  q?: string;
  kind?: ItemKind;
  active?: boolean;
  sort?: 'name,asc' | 'name,desc' | 'dailyRate,asc' | 'dailyRate,desc';
}

const HALF_MINUTE = 30_000;

export const queries = {
  shop: () =>
    queryOptions({ queryKey: ['shop'], queryFn: () => unwrap(client.GET('/api/v1/shop')) }),

  users: (page: number) =>
    queryOptions({
      queryKey: ['users', page],
      queryFn: () => unwrap(client.GET('/api/v1/users', { params: { query: { page } } })),
      placeholderData: keepPreviousData,
    }),

  items: (filters: ItemFilters = {}) =>
    queryOptions({
      queryKey: ['items', 'list', filters],
      queryFn: () => unwrap(client.GET('/api/v1/items', { params: { query: filters } })),
      placeholderData: keepPreviousData,
      staleTime: HALF_MINUTE,
    }),

  item: (itemId: string) =>
    queryOptions({
      queryKey: ['items', 'one', itemId],
      queryFn: () => unwrap(client.GET('/api/v1/items/{itemId}', { params: { path: { itemId } } })),
    }),

  units: (itemId: string, query: { page?: number; size?: number; active?: boolean } = {}) =>
    queryOptions({
      queryKey: ['items', 'units', itemId, query],
      queryFn: () =>
        unwrap(client.GET('/api/v1/items/{itemId}/units', { params: { path: { itemId }, query } })),
    }),

  availability: (itemId: string, from: string, to: string) =>
    queryOptions({
      queryKey: ['availability', itemId, from, to],
      queryFn: () =>
        unwrap(client.GET('/api/v1/availability', { params: { query: { itemId, from, to } } })),
      staleTime: 10_000,
    }),

  calendar: (itemId: string, from: string, to: string) =>
    queryOptions({
      queryKey: ['calendar', itemId, from, to],
      queryFn: () =>
        unwrap(
          client.GET('/api/v1/availability/calendar', { params: { query: { itemId, from, to } } }),
        ),
      staleTime: HALF_MINUTE,
    }),

  customers: (query: { page?: number; size?: number; q?: string } = {}) =>
    queryOptions({
      queryKey: ['customers', 'list', query],
      queryFn: () => unwrap(client.GET('/api/v1/customers', { params: { query } })),
      placeholderData: keepPreviousData,
    }),

  customer: (customerId: string) =>
    queryOptions({
      queryKey: ['customers', 'one', customerId],
      queryFn: () =>
        unwrap(client.GET('/api/v1/customers/{customerId}', { params: { path: { customerId } } })),
    }),

  bookings: (filters: BookingFilters = {}) =>
    queryOptions({
      queryKey: ['bookings', 'list', filters],
      queryFn: () => unwrap(client.GET('/api/v1/bookings', { params: { query: filters } })),
      placeholderData: keepPreviousData,
    }),

  booking: (bookingId: string) =>
    queryOptions({
      queryKey: ['bookings', 'one', bookingId],
      queryFn: () =>
        unwrap(client.GET('/api/v1/bookings/{bookingId}', { params: { path: { bookingId } } })),
    }),

  history: (bookingId: string, page: number) =>
    queryOptions({
      queryKey: ['bookings', 'history', bookingId, page],
      queryFn: () =>
        unwrap(
          client.GET('/api/v1/bookings/{bookingId}/history', {
            params: { path: { bookingId }, query: { page, size: 10 } },
          }),
        ),
      placeholderData: keepPreviousData,
    }),

  upcoming: (query: {
    days?: number;
    type?: 'HANDOVER' | 'RETURN';
    page?: number;
    size?: number;
  }) =>
    queryOptions({
      queryKey: ['reports', 'upcoming', query],
      queryFn: () => unwrap(client.GET('/api/v1/reports/upcoming', { params: { query } })),
      placeholderData: keepPreviousData,
    }),

  overdue: (query: { page?: number; size?: number } = {}) =>
    queryOptions({
      queryKey: ['reports', 'overdue', query],
      queryFn: () => unwrap(client.GET('/api/v1/reports/overdue', { params: { query } })),
      placeholderData: keepPreviousData,
    }),

  revenue: (from: string, to: string) =>
    queryOptions({
      queryKey: ['reports', 'revenue', from, to],
      queryFn: () =>
        unwrap(client.GET('/api/v1/reports/revenue', { params: { query: { from, to } } })),
      placeholderData: keepPreviousData,
    }),

  utilisation: (from: string, to: string, page: number) =>
    queryOptions({
      queryKey: ['reports', 'utilisation', from, to, page],
      queryFn: () =>
        unwrap(
          client.GET('/api/v1/reports/utilisation', { params: { query: { from, to, page } } }),
        ),
      placeholderData: keepPreviousData,
    }),

  photo: (photoId: string) =>
    queryOptions({
      queryKey: ['photos', photoId],
      queryFn: () =>
        unwrap(
          client.GET('/api/v1/photos/{photoId}', {
            params: { path: { photoId } },
            parseAs: 'blob',
          }),
        ),
      staleTime: Infinity,
    }),

  publicConfig: () =>
    queryOptions({
      queryKey: ['public', 'config'],
      queryFn: () => unwrap(client.GET('/api/v1/public/config')),
      staleTime: Infinity,
    }),

  publicShop: (slug: string) =>
    queryOptions({
      queryKey: ['public', 'shop', slug],
      queryFn: () =>
        unwrap(client.GET('/api/v1/public/shops/{slug}', { params: { path: { slug } } })),
    }),

  publicItems: (slug: string, query: { page?: number; size?: number; q?: string }) =>
    queryOptions({
      queryKey: ['public', 'items', slug, query],
      queryFn: () =>
        unwrap(
          client.GET('/api/v1/public/shops/{slug}/items', { params: { path: { slug }, query } }),
        ),
      placeholderData: keepPreviousData,
    }),

  publicAvailability: (slug: string, itemId: string[], from: string, to: string) =>
    queryOptions({
      queryKey: ['public', 'availability', slug, itemId, from, to],
      queryFn: () =>
        unwrap(
          client.GET('/api/v1/public/shops/{slug}/availability', {
            params: { path: { slug }, query: { itemId, from, to } },
          }),
        ),
      staleTime: 10_000,
    }),
};
