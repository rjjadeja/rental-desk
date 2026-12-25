import { http, HttpResponse, type HttpHandler } from 'msw';
import { apiUrl } from '../api/config';
import type {
  BookingSort,
  BookingStatus,
  Customer,
  CustomerInput,
  Item,
  PaymentMethod,
  Role,
  ShopSettings,
  User,
} from '../api/types';
import { addDays, addMonths, rentalDays, toInstant } from '../lib/dates';
import { fromMinor, toMinor } from '../lib/money';
import { parseEnquiry } from './parser';
import { type BookingRecord, iso, type MockShop, type NewLine, Problem } from './shop';

const HOUR = 3_600_000;
const DAY = 24 * HOUR;

interface Context {
  url: URL;
  request: Request;
  params: Record<string, string>;
  user: User;
}

export interface MockBackend {
  db: MockShop;
  handlers: HttpHandler[];
  /** Starts a session without the sign in page and gives its refresh token. */
  signIn: (role: Role) => string;
  /** Ends every access token, as if 15 minutes had passed. */
  expireAccessTokens: () => void;
  /** Ends the session, as if the person had signed in 30 days ago. */
  revokeSessions: () => void;
}

export function createMockBackend(db: MockShop): MockBackend {
  let accessTokens = new Map<string, User>();
  let refreshTokens = new Map<string, User>();
  const replies = new Map<string, { content: string; status: number; body: string }>();
  const passwords = new Map<string, string>();
  let tokenCount = 0;

  const issue = (user: User) => {
    tokenCount += 1;
    const accessToken = `access-${tokenCount}`;
    const refreshToken = `refresh-${tokenCount}-${crypto.randomUUID()}`
      .padEnd(43, 'x')
      .slice(0, 43);
    accessTokens.set(accessToken, user);
    refreshTokens.set(refreshToken, user);
    return {
      accessToken,
      tokenType: 'Bearer',
      expiresIn: 900,
      refreshToken,
      refreshExpiresIn: 604_800,
      user,
      shop: db.shop,
    };
  };

  const problem = (error: Problem, path: string) =>
    HttpResponse.json(
      {
        type: `urn:rental-desk:problem:${error.code.toLowerCase().replaceAll('_', '-')}`,
        title: error.message,
        status: error.status,
        detail: error.message,
        instance: path,
        code: error.code,
        traceId: 'mock',
        ...error.extra,
      },
      { status: error.status, headers: { 'Content-Type': 'application/problem+json' } },
    );

  const route = (
    method: 'get' | 'post' | 'put' | 'patch' | 'delete',
    path: string,
    access: 'PUBLIC' | 'ANY' | 'OWNER',
    status: number,
    run: (context: Context) => unknown,
  ) =>
    http[method](apiUrl(path), async ({ request, params }) => {
      const url = new URL(request.url);
      try {
        const token = request.headers.get('Authorization')?.replace('Bearer ', '');
        const user = token ? accessTokens.get(token) : undefined;
        if (access !== 'PUBLIC') {
          if (!user) {
            throw new Problem(401, token ? 'TOKEN_EXPIRED' : 'UNAUTHENTICATED', 'Sign in again');
          }
          if (access === 'OWNER' && user.role !== 'OWNER') {
            throw new Problem(403, 'FORBIDDEN', 'Only an owner can do this');
          }
        }
        const key = request.headers.get('Idempotency-Key');
        const content = key ? `${url.pathname} ${await request.clone().text()}` : '';
        const stored = key ? replies.get(key) : undefined;
        if (stored) {
          if (stored.content !== content) {
            throw new Problem(422, 'IDEMPOTENCY_KEY_REUSED', 'The key was used before');
          }
          return new HttpResponse(stored.body, {
            status: stored.status,
            headers: { 'Content-Type': 'application/json', 'Idempotent-Replayed': 'true' },
          });
        }
        const result = await run({
          url,
          request,
          params: params as Record<string, string>,
          user: user ?? db.user('OWNER'),
        });
        if (result instanceof Response) return result;
        if (status === 204) return new HttpResponse(null, { status });
        if (key) replies.set(key, { content, status, body: JSON.stringify(result) });
        return HttpResponse.json(result as object, { status });
      } catch (error) {
        if (error instanceof Problem) return problem(error, url.pathname);
        throw error;
      }
    });

  const body = async <T>(context: Context) => (await context.request.json()) as T;

  const paged = <T>(all: T[], url: URL) => {
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Math.min(100, Number(url.searchParams.get('size') ?? 20));
    return {
      items: all.slice(page * size, (page + 1) * size),
      page,
      size,
      totalItems: all.length,
      totalPages: Math.ceil(all.length / size),
    };
  };

  const matches = (needle: string | null, ...values: (string | null | undefined)[]) =>
    !needle || values.some((v) => v?.toLowerCase().includes(needle.toLowerCase()));

  const addCustomer = (input: CustomerInput, source: Customer['source']): Customer => {
    const now = iso(Date.now());
    const customer: Customer = {
      id: db.id(),
      name: input.name,
      phone: input.phone ?? null,
      email: input.email ?? null,
      notes: input.notes ?? null,
      source,
      createdAt: now,
      updatedAt: now,
    };
    db.customers.push(customer);
    return customer;
  };

  const customerFor = (input: { customerId?: string; newCustomer?: CustomerInput }) =>
    input.newCustomer ? addCustomer(input.newCustomer, 'STAFF').id : (input.customerId ?? '');

  const changeBooking = (
    path: string,
    run: (booking: BookingRecord, context: Context) => Promise<void> | void,
    status = 200,
    method: 'post' | 'patch' | 'put' = 'post',
  ) =>
    route(method, path, 'ANY', status, async (context) => {
      const booking = db.booking(context.params.bookingId ?? '');
      await run(booking, context);
      booking.version += 1;
      return db.detail(booking);
    });

  const refundMethodNeeded = (amount: bigint, method?: PaymentMethod) => {
    if (amount > 0n && !method) {
      throw new Problem(422, 'PAYMENT_METHOD_REQUIRED', 'Choose a refund method');
    }
  };

  const overdueEntries = () =>
    db.bookings
      .filter((b) => db.isOverdue(b))
      .sort((a, b) => Date.parse(a.endAt) - Date.parse(b.endAt))
      .map((booking) => {
        const { lateDays, fee } = db.lateFee(booking, Date.now());
        const affected = db.bookings.flatMap((next) => {
          if (!['HOLD', 'CONFIRMED'].includes(next.status)) return [];
          if (Date.parse(next.startAt) > Date.now() + 2 * DAY) return [];
          const shared = next.lines.find((line) =>
            booking.lines.some(
              (late) =>
                late.itemId === line.itemId &&
                (late.unitIds.length === 0 || late.unitIds.some((u) => line.unitIds.includes(u))),
            ),
          );
          if (!shared) return [];
          return [
            {
              id: next.id,
              reference: next.reference,
              startAt: next.startAt,
              itemName: db.item(shared.itemId).name,
            },
          ];
        });
        return {
          booking: db.summary(booking),
          lateDays,
          estimatedLateFee: fee,
          affectedBookings: affected,
        };
      });

  const publicShop = (slug: string | undefined) => {
    if (slug !== db.shop.slug) throw new Problem(404, 'NOT_FOUND', 'Shop not found');
    return db.shop;
  };

  const publicAvailability = (itemIds: string[], from: string, to: string) => {
    const { pickupTime, returnTime } = db.shop.settings;
    const startAt = toInstant(from, pickupTime, db.zone);
    const endAt = toInstant(to, returnTime, db.zone);
    db.checkPeriod(startAt, endAt);
    const days = rentalDays(startAt, endAt, db.zone);
    return {
      from,
      to,
      rentalDays: days,
      items: itemIds.map((itemId) => {
        const item = db.item(itemId);
        return {
          itemId,
          availableQuantity: db.availability(itemId, startAt, endAt).availableQuantity,
          rentalPerUnit: fromMinor(toMinor(item.dailyRate) * BigInt(days)),
          depositPerUnit: item.deposit,
        };
      }),
    };
  };

  const handlers = [
    route('get', '/health', 'PUBLIC', 200, () => ({ status: 'UP', database: 'UP' })),

    route('get', '/api/v1/public/config', 'PUBLIC', 200, () => ({
      demoMode: db.shop.isDemo,
      demo: db.shop.isDemo
        ? {
            shopSlug: db.shop.slug,
            email: 'owner@demo.example',
            password: 'demo-password',
            resetEveryHours: 6,
          }
        : null,
    })),

    route('post', '/api/v1/auth/login', 'PUBLIC', 200, async (context) => {
      const input = await body<{ email: string; password: string }>(context);
      const user = db.users.find((u) => u.email === input.email.toLowerCase() && u.active);
      const expected = passwords.get(input.email.toLowerCase()) ?? 'demo-password';
      if (!user || input.password !== expected) {
        throw new Problem(401, 'INVALID_CREDENTIALS', 'Wrong email or password');
      }
      return issue(user);
    }),
    route('post', '/api/v1/auth/signup', 'PUBLIC', 201, async (context) => {
      const input = await body<{
        shopName: string;
        slug?: string;
        ownerName: string;
        email: string;
        password: string;
        timezone: string;
        currency: typeof db.shop.currency;
      }>(context);
      if (input.slug === db.shop.slug) throw new Problem(409, 'SLUG_TAKEN', 'Slug taken');
      db.items = [];
      db.units = [];
      db.bookings = [];
      db.customers = [];
      db.shop = {
        ...db.shop,
        slug: input.slug ?? input.shopName.toLowerCase().replace(/[^a-z0-9]+/g, '-'),
        timezone: input.timezone,
        currency: input.currency,
        isDemo: false,
        settings: {
          ...db.shop.settings,
          name: input.shopName,
          description: null,
          contactPhone: null,
          contactEmail: null,
        },
      };
      const owner: User = {
        id: db.id(),
        name: input.ownerName,
        email: input.email.toLowerCase(),
        role: 'OWNER',
        active: true,
        createdAt: iso(Date.now()),
      };
      db.users = [owner];
      passwords.set(owner.email, input.password);
      return issue(owner);
    }),
    route('post', '/api/v1/auth/refresh', 'PUBLIC', 200, async (context) => {
      const { refreshToken } = await body<{ refreshToken: string }>(context);
      const user = refreshTokens.get(refreshToken);
      if (!user?.active) throw new Problem(401, 'REFRESH_TOKEN_INVALID', 'Sign in again');
      refreshTokens.delete(refreshToken);
      return issue(user);
    }),
    route('post', '/api/v1/auth/logout', 'PUBLIC', 204, async (context) => {
      const { refreshToken } = await body<{ refreshToken: string }>(context);
      refreshTokens.delete(refreshToken);
    }),
    route('get', '/api/v1/me', 'ANY', 200, ({ user }) => ({ user, shop: db.shop })),

    route('get', '/api/v1/shop', 'ANY', 200, () => db.shop),
    route('put', '/api/v1/shop', 'OWNER', 200, async (context) => {
      const settings = await body<ShopSettings>(context);
      if (settings.returnTime <= settings.pickupTime) {
        throw new Problem(400, 'VALIDATION_FAILED', 'Check the settings', {
          errors: [{ field: 'returnTime', message: 'must be later than pickupTime' }],
        });
      }
      db.shop = { ...db.shop, settings };
      return db.shop;
    }),
    route('get', '/api/v1/users', 'OWNER', 200, ({ url }) =>
      paged(
        [...db.users].sort((a, b) => a.name.localeCompare(b.name)),
        url,
      ),
    ),
    route('post', '/api/v1/users', 'OWNER', 201, async (context) => {
      const input = await body<{ name: string; email: string; password: string; role: Role }>(
        context,
      );
      if (db.users.some((u) => u.email === input.email.toLowerCase())) {
        throw new Problem(409, 'EMAIL_TAKEN', 'Email taken');
      }
      const user: User = {
        id: db.id(),
        name: input.name,
        email: input.email.toLowerCase(),
        role: input.role,
        active: true,
        createdAt: iso(Date.now()),
      };
      passwords.set(user.email, input.password);
      db.users.push(user);
      return user;
    }),
    route('patch', '/api/v1/users/:userId', 'OWNER', 200, async (context) => {
      const { password, ...input } = await body<Partial<User> & { password?: string }>(context);
      const user = db.users.find((u) => u.id === context.params.userId);
      if (!user) throw new Problem(404, 'NOT_FOUND', 'User not found');
      if (user.email.endsWith('@demo.example')) {
        throw new Problem(403, 'DEMO_RESTRICTED', 'Not in the demo shop');
      }
      Object.assign(user, input);
      if (password) passwords.set(user.email, password);
      return user;
    }),

    route('get', '/api/v1/items', 'ANY', 200, ({ url }) => {
      const query = url.searchParams;
      const [field, direction] = (query.get('sort') ?? 'name,asc').split(',');
      const items = db.items
        .filter((i) => i.active === (query.get('active') !== 'false'))
        .filter((i) => !query.get('kind') || i.kind === query.get('kind'))
        .filter((i) => matches(query.get('q'), i.name))
        .map((i) => db.item(i.id))
        .sort((a, b) =>
          field === 'dailyRate'
            ? Number(toMinor(a.dailyRate) - toMinor(b.dailyRate))
            : a.name.localeCompare(b.name),
        );
      return paged(direction === 'desc' ? items.reverse() : items, url);
    }),
    route('post', '/api/v1/items', 'OWNER', 201, async (context) => {
      const input = await body<Item>(context);
      if (db.items.some((i) => i.active && i.name.toLowerCase() === input.name.toLowerCase())) {
        throw new Problem(409, 'ITEM_NAME_TAKEN', 'Name taken');
      }
      const now = iso(Date.now());
      const item: Item = {
        ...input,
        id: db.id(),
        totalQuantity: input.totalQuantity ?? 0,
        active: true,
        version: 0,
        createdAt: now,
        updatedAt: now,
      };
      db.items.push(item);
      return db.item(item.id);
    }),
    route('get', '/api/v1/items/:itemId', 'ANY', 200, ({ params }) => db.item(params.itemId ?? '')),
    route('put', '/api/v1/items/:itemId', 'OWNER', 200, async (context) => {
      const input = await body<Item>(context);
      const item = db.items.find((i) => i.id === context.params.itemId);
      if (!item) throw new Problem(404, 'NOT_FOUND', 'Item not found');
      if (item.version !== input.version) {
        throw new Problem(409, 'STALE_VERSION', 'Changed', { currentVersion: item.version });
      }
      Object.assign(item, input, {
        totalQuantity: input.totalQuantity ?? 0,
        version: item.version + 1,
        updatedAt: iso(Date.now()),
      });
      return db.item(item.id);
    }),
    route('delete', '/api/v1/items/:itemId', 'OWNER', 204, ({ params }) => {
      const busy = db.bookings.filter(
        (b) =>
          b.lines.some((l) => l.itemId === params.itemId) &&
          (b.status === 'HANDED_OVER' ||
            (['HOLD', 'CONFIRMED'].includes(b.status) && Date.parse(b.endAt) > Date.now())),
      );
      if (busy.length > 0) {
        throw new Problem(409, 'HAS_ACTIVE_RESERVATIONS', 'Reserved', {
          bookings: busy.map((b) => ({ id: b.id, reference: b.reference })),
        });
      }
      const item = db.items.find((i) => i.id === params.itemId);
      if (item) item.active = false;
    }),
    route('get', '/api/v1/items/:itemId/units', 'ANY', 200, ({ params, url }) => {
      const active = url.searchParams.get('active');
      return paged(
        db.units
          .filter((u) => u.itemId === params.itemId)
          .filter((u) => active === null || String(u.active) === active)
          .sort((a, b) => a.tag.localeCompare(b.tag)),
        url,
      );
    }),
    route('post', '/api/v1/items/:itemId/units', 'OWNER', 201, async (context) => {
      const input = await body<{ tag: string; condition?: 'GOOD'; notes?: string | null }>(context);
      const itemId = context.params.itemId ?? '';
      if (db.units.some((u) => u.itemId === itemId && u.tag === input.tag)) {
        throw new Problem(409, 'UNIT_TAG_TAKEN', 'Tag taken');
      }
      const unit = {
        id: db.id(),
        itemId,
        tag: input.tag,
        condition: input.condition ?? 'GOOD',
        notes: input.notes ?? null,
        active: true,
      };
      db.units.push(unit);
      return unit;
    }),
    route('put', '/api/v1/items/:itemId/units/:unitId', 'OWNER', 200, async (context) => {
      const unit = db.units.find((u) => u.id === context.params.unitId);
      if (!unit) throw new Problem(404, 'NOT_FOUND', 'Unit not found');
      return Object.assign(unit, await body<object>(context));
    }),
    route('delete', '/api/v1/items/:itemId/units/:unitId', 'OWNER', 204, ({ params }) => {
      const unit = db.units.find((u) => u.id === params.unitId);
      if (unit) unit.active = false;
    }),

    route('get', '/api/v1/availability', 'ANY', 200, ({ url }) => {
      const query = url.searchParams;
      const { periods, ...result } = db.availability(
        query.get('itemId') ?? '',
        query.get('from') ?? '',
        query.get('to') ?? '',
      );
      return result;
    }),
    route('get', '/api/v1/availability/calendar', 'ANY', 200, ({ url }) => {
      const query = url.searchParams;
      return db.calendar(query.get('itemId') ?? '', query.get('from') ?? '', query.get('to') ?? '');
    }),

    route('get', '/api/v1/customers', 'ANY', 200, ({ url }) =>
      paged(
        db.customers
          .filter((c) => matches(url.searchParams.get('q'), c.name, c.phone, c.email))
          .sort((a, b) => a.name.localeCompare(b.name)),
        url,
      ),
    ),
    route('post', '/api/v1/customers', 'ANY', 201, async (context) =>
      addCustomer(await body<CustomerInput>(context), 'STAFF'),
    ),
    route('get', '/api/v1/customers/:customerId', 'ANY', 200, ({ params }) =>
      db.customer(params.customerId ?? ''),
    ),
    route('put', '/api/v1/customers/:customerId', 'ANY', 200, async (context) =>
      Object.assign(
        db.customer(context.params.customerId ?? ''),
        await body<CustomerInput>(context),
        { updatedAt: iso(Date.now()) },
      ),
    ),

    route('post', '/api/v1/enquiries/parse', 'ANY', 200, async (context) =>
      parseEnquiry(db, (await body<{ text: string }>(context)).text),
    ),
    route('post', '/api/v1/quotes', 'ANY', 201, async (context) => {
      const input = await body<{
        enquiryId?: string;
        customerId?: string;
        newCustomer?: CustomerInput;
        startAt: string;
        endAt: string;
        lines: NewLine[];
        notes?: string | null;
      }>(context);
      db.checkPeriod(input.startAt, input.endAt);
      const text = input.enquiryId ? db.enquiries.get(input.enquiryId) : undefined;
      return db.detail(
        db.create({
          ...input,
          status: 'QUOTE',
          source: input.enquiryId ? 'ENQUIRY' : 'STAFF',
          customerId: customerFor(input),
          quote: { sourceText: text ?? null, aiUsed: text !== undefined },
          actor: context.user.name,
        }),
      );
    }),
    changeBooking('/api/v1/quotes/:bookingId/accept', (booking, { user }) => {
      if (booking.status === 'EXPIRED') throw new Problem(409, 'QUOTE_EXPIRED', 'Quote expired');
      db.requireStatus(booking, 'QUOTE');
      db.checkFree(
        booking.startAt,
        booking.endAt,
        booking.lines.map(({ itemId, quantity }) => ({ itemId, quantity })),
      );
      db.reserve(booking);
      booking.status = 'HOLD';
      booking.holdExpiresAt = iso(
        Math.min(
          Date.now() + db.shop.settings.holdHours * HOUR,
          Math.max(Date.parse(booking.startAt), Date.now() + HOUR),
        ),
      );
      db.log(booking, 'QUOTE_ACCEPTED', user.name);
    }),

    route('get', '/api/v1/bookings', 'ANY', 200, ({ url }) => {
      const query = url.searchParams;
      const statuses = query.getAll('status') as BookingStatus[];
      const from = query.get('from');
      const to = query.get('to');
      const sort = (query.get('sort') ?? 'createdAt,desc') as BookingSort;
      const time = (b: { startAt: string; createdAt: string }) =>
        Date.parse(sort.startsWith('startAt') ? b.startAt : b.createdAt);
      const found = db.bookings
        .map((b) => db.summary(b))
        .filter((b) => statuses.length === 0 || statuses.includes(b.status))
        .filter((b) => !query.get('customerId') || b.customer.id === query.get('customerId'))
        .filter((b) => matches(query.get('q'), b.reference, b.customer.name))
        .filter((b) => !from || db.dayOf(b.endAt) >= from)
        .filter((b) => !to || db.dayOf(b.startAt) <= to)
        .sort((a, b) => (sort.endsWith('asc') ? time(a) - time(b) : time(b) - time(a)));
      return paged(found, url);
    }),
    route('post', '/api/v1/bookings', 'ANY', 201, async (context) => {
      const input = await body<{
        customerId?: string;
        newCustomer?: CustomerInput;
        startAt: string;
        endAt: string;
        lines: NewLine[];
        notes?: string | null;
      }>(context);
      db.checkFree(input.startAt, input.endAt, input.lines);
      return db.detail(
        db.create({
          ...input,
          status: 'HOLD',
          source: 'STAFF',
          customerId: customerFor(input),
          actor: context.user.name,
        }),
      );
    }),
    route('get', '/api/v1/bookings/:bookingId', 'ANY', 200, ({ params }) =>
      db.detail(db.booking(params.bookingId ?? '')),
    ),
    route('get', '/api/v1/bookings/:bookingId/history', 'ANY', 200, ({ params, url }) =>
      paged(db.booking(params.bookingId ?? '').history, url),
    ),
    changeBooking(
      '/api/v1/bookings/:bookingId',
      async (booking, context) => {
        const input = await body<{
          version: number;
          customerId?: string;
          startAt?: string;
          endAt?: string;
          lines?: NewLine[];
          notes?: string | null;
        }>(context);
        if (input.version !== booking.version) {
          throw new Problem(409, 'STALE_VERSION', 'Changed', { currentVersion: booking.version });
        }
        const { lines, version, ...fields } = input;
        if (fields.startAt && fields.endAt) db.checkPeriod(fields.startAt, fields.endAt);
        Object.assign(booking, fields);
        if (lines) booking.lines = db.toLines(lines);
        db.log(booking, 'BOOKING_EDITED', context.user.name);
      },
      200,
      'patch',
    ),
    changeBooking('/api/v1/bookings/:bookingId/confirm', async (booking, context) => {
      if (booking.status === 'EXPIRED') throw new Problem(409, 'HOLD_EXPIRED', 'Hold expired');
      db.requireStatus(booking, 'HOLD');
      const { advance } = await body<{
        advance: { amount: string; method?: PaymentMethod; reference?: string };
      }>(context);
      const prices = db.prices(booking);
      const amount = toMinor(advance.amount);
      if (amount < prices.advance || amount > prices.rental) {
        throw new Problem(422, 'ADVANCE_OUT_OF_RANGE', 'Advance out of range', {
          minimum: fromMinor(prices.advance),
          maximum: fromMinor(prices.rental),
        });
      }
      db.post(booking, 'ADVANCE', advance.amount, { ...advance, by: context.user.name });
      booking.status = 'CONFIRMED';
      booking.confirmedAt = iso(Date.now());
      db.log(booking, 'BOOKING_CONFIRMED', context.user.name, { advance: advance.amount });
    }),
    changeBooking('/api/v1/bookings/:bookingId/handover', (booking, { user }) => {
      db.requireStatus(booking, 'CONFIRMED');
      if (Date.parse(booking.endAt) <= Date.now()) {
        throw new Problem(409, 'RENTAL_PERIOD_ENDED', 'Period ended');
      }
      const due = db.prices(booking).deposit - toMinor(db.settlement(booking).depositReceived);
      if (due > 0n) {
        throw new Problem(409, 'DEPOSIT_NOT_COLLECTED', 'Deposit missing', {
          amountDue: fromMinor(due),
        });
      }
      const conflicts = booking.lines.flatMap((line) =>
        db.bookings
          .filter((b) => b.id !== booking.id && b.status === 'HANDED_OVER')
          .flatMap((b) =>
            b.lines
              .filter((l) => l.itemId === line.itemId)
              .flatMap((l) => l.unitIds)
              .filter((unitId) => line.unitIds.includes(unitId))
              .map((unitId) => ({
                itemId: line.itemId,
                itemName: db.item(line.itemId).name,
                unitId,
                unitTag: db.units.find((u) => u.id === unitId)?.tag ?? null,
                requested: line.quantity,
                available: 0,
                periods: [{ from: b.startAt, to: iso(Date.now() + DAY) }],
              })),
          ),
      );
      if (conflicts.length > 0) {
        throw new Problem(409, 'ITEMS_NOT_RETURNED', 'Still out', { conflicts });
      }
      booking.status = 'HANDED_OVER';
      booking.handedOverAt = iso(Date.now());
      if (Date.parse(booking.startAt) > Date.now()) booking.startAt = booking.handedOverAt;
      db.log(booking, 'BOOKING_HANDED_OVER', user.name);
    }),
    changeBooking('/api/v1/bookings/:bookingId/return', async (booking, context) => {
      db.requireStatus(booking, 'HANDED_OVER');
      const input = await body<{
        returnedAt?: string | null;
        note?: string | null;
        lateFeeOverride?: { amount: string; reason: string };
      }>(context);
      const returnedAt = input.returnedAt ? Date.parse(input.returnedAt) : Date.now();
      if (returnedAt > Date.now() || returnedAt <= Date.parse(booking.handedOverAt ?? '')) {
        throw new Problem(422, 'INVALID_RETURN_TIME', 'Return time not possible');
      }
      const { lateDays, fee } = db.lateFee(booking, returnedAt);
      let charged = fee;
      if (input.lateFeeOverride) {
        if (context.user.role !== 'OWNER') throw new Problem(403, 'FORBIDDEN', 'Owner only');
        if (toMinor(input.lateFeeOverride.amount) > toMinor(fee)) {
          throw new Problem(422, 'INVALID_LATE_FEE_OVERRIDE', 'Higher than the late fee');
        }
        charged = input.lateFeeOverride.amount;
      }
      booking.status = 'RETURNED';
      booking.returnedAt = iso(returnedAt);
      if (input.note) booking.notes = [booking.notes, input.note].filter(Boolean).join('\n');
      db.post(booking, 'LATE_FEE', charged, { by: context.user.name });
      db.log(booking, 'BOOKING_RETURNED', context.user.name, { lateDays, lateFee: charged });
    }),
    changeBooking('/api/v1/bookings/:bookingId/close', async (booking, context) => {
      db.requireStatus(booking, 'RETURNED');
      const input = await body<{ refundMethod?: PaymentMethod; writeOff?: { reason: string } }>(
        context,
      );
      if (input.writeOff && context.user.role !== 'OWNER') {
        throw new Problem(403, 'FORBIDDEN', 'Owner only');
      }
      const settlement = db.settlement(booking);
      if (toMinor(settlement.shortfall) > 0n && !input.writeOff) {
        throw new Problem(409, 'BALANCE_OUTSTANDING', 'Money is still owed', {
          amountDue: settlement.shortfall,
        });
      }
      refundMethodNeeded(toMinor(settlement.depositToRefund), input.refundMethod);
      db.post(booking, 'DEPOSIT_REFUND', settlement.depositToRefund, {
        method: input.refundMethod,
        by: context.user.name,
      });
      booking.depositApplied = settlement.depositToApply;
      booking.writtenOff = settlement.shortfall;
      booking.status = 'CLOSED';
      booking.closedAt = iso(Date.now());
      db.log(booking, 'BOOKING_CLOSED', context.user.name);
    }),
    changeBooking('/api/v1/bookings/:bookingId/cancel', async (booking, context) => {
      db.requireStatus(booking, 'QUOTE', 'HOLD', 'CONFIRMED');
      const input = await body<{
        reason: string;
        rentalRefund?: string;
        refundMethod?: PaymentMethod;
      }>(context);
      const settlement = db.settlement(booking);
      const refund = toMinor(input.rentalRefund ?? '0');
      if (refund > toMinor(settlement.rentalPaid)) {
        throw new Problem(422, 'REFUND_EXCEEDS_PAID', 'Refund too high', {
          maximum: settlement.rentalPaid,
        });
      }
      refundMethodNeeded(refund + toMinor(settlement.depositHeld), input.refundMethod);
      const by = context.user.name;
      const method = input.refundMethod;
      db.post(booking, 'RENTAL_REFUND', fromMinor(refund), { method, by });
      db.post(booking, 'DEPOSIT_REFUND', settlement.depositHeld, { method, by });
      booking.status = 'CANCELLED';
      booking.cancelledAt = iso(Date.now());
      booking.cancelReason = input.reason;
      db.log(booking, 'BOOKING_CANCELLED', by);
    }),
    changeBooking(
      '/api/v1/bookings/:bookingId/lines/:lineId/units',
      async (booking, context) => {
        db.requireStatus(booking, 'HOLD', 'CONFIRMED');
        const { unitIds } = await body<{ unitIds: string[] }>(context);
        const line = booking.lines.find((l) => l.id === context.params.lineId);
        if (!line) throw new Problem(404, 'NOT_FOUND', 'Line not found');
        if (unitIds.length !== line.quantity) {
          throw new Problem(422, 'UNIT_SELECTION_INVALID', 'Wrong number of units');
        }
        db.checkFree(
          booking.startAt,
          booking.endAt,
          [{ itemId: line.itemId, quantity: line.quantity, unitIds }],
          booking.id,
        );
        line.unitIds = unitIds;
        db.log(booking, 'UNITS_REASSIGNED', context.user.name);
      },
      200,
      'put',
    ),
    changeBooking(
      '/api/v1/bookings/:bookingId/payments',
      async (booking, context) => {
        const input = await body<{
          type: 'BALANCE' | 'DEPOSIT_IN';
          amount: string;
          method: PaymentMethod;
          reference?: string | null;
        }>(context);
        const settlement = db.settlement(booking);
        const due =
          input.type === 'BALANCE'
            ? toMinor(settlement.outstanding)
            : db.prices(booking).deposit - toMinor(settlement.depositReceived);
        if (toMinor(input.amount) > due) {
          throw new Problem(422, 'PAYMENT_EXCEEDS_DUE', 'More than is due', {
            amountDue: fromMinor(due),
          });
        }
        db.post(booking, input.type, input.amount, { ...input, by: context.user.name });
        db.log(booking, 'PAYMENT_RECORDED', context.user.name, {
          type: input.type,
          amount: input.amount,
        });
      },
      201,
    ),
    changeBooking(
      '/api/v1/bookings/:bookingId/damage-reports',
      async (booking, context) => {
        db.requireStatus(booking, 'RETURNED');
        const input = await body<{
          lineId: string;
          unitId?: string | null;
          note: string;
          charge: string;
          photoIds?: string[];
          markUnitNeedsRepair?: boolean;
        }>(context);
        const line = booking.lines.find((l) => l.id === input.lineId);
        const unit = db.units.find((u) => u.id === input.unitId);
        if (!line) throw new Problem(422, 'UNKNOWN_REFERENCE', 'Unknown line');
        const id = db.id();
        booking.damageReports.push({
          id,
          lineId: line.id,
          itemName: db.item(line.itemId).name,
          unitId: unit?.id ?? null,
          unitTag: unit?.tag ?? null,
          note: input.note,
          charge: fromMinor(toMinor(input.charge)),
          photos: (input.photoIds ?? []).map((photoId) => ({
            id: photoId,
            contentType: 'image/jpeg' as const,
            byteSize: db.photos.get(photoId)?.data.byteLength ?? 0,
            url: `/api/v1/photos/${photoId}`,
          })),
          recordedBy: context.user.name,
          createdAt: iso(Date.now()),
        });
        if (unit && input.markUnitNeedsRepair) unit.condition = 'NEEDS_REPAIR';
        db.post(booking, 'DAMAGE_DEDUCTION', input.charge, {
          by: context.user.name,
          damageReportId: id,
        });
        db.log(booking, 'DAMAGE_RECORDED', context.user.name, { charge: input.charge });
      },
      201,
    ),
    route('post', '/api/v1/photos', 'ANY', 201, async ({ request }) => {
      const file = (await request.formData()).get('file');
      if (!(file instanceof Blob)) throw new Problem(422, 'INVALID_IMAGE', 'Not an image');
      const id = db.id();
      db.photos.set(id, { type: file.type, data: await file.arrayBuffer() });
      return { id, contentType: file.type, byteSize: file.size, url: `/api/v1/photos/${id}` };
    }),
    route('get', '/api/v1/photos/:photoId', 'ANY', 200, ({ params }) => {
      const photo = db.photos.get(params.photoId ?? '');
      if (!photo) throw new Problem(404, 'NOT_FOUND', 'Photo not found');
      return new HttpResponse(photo.data, { headers: { 'Content-Type': photo.type } });
    }),

    route('get', '/api/v1/reports/upcoming', 'ANY', 200, ({ url }) => {
      const until = Date.now() + Number(url.searchParams.get('days') ?? 7) * DAY;
      const entries = db.bookings
        .flatMap((b) => {
          if (b.status === 'CONFIRMED' && Date.parse(b.startAt) <= until) {
            const late = Date.parse(b.startAt) < Date.now();
            return [{ type: 'HANDOVER', dueAt: b.startAt, late, booking: db.summary(b) }];
          }
          const end = Date.parse(b.endAt);
          if (b.status === 'HANDED_OVER' && end >= Date.now() && end <= until) {
            return [{ type: 'RETURN', dueAt: b.endAt, late: false, booking: db.summary(b) }];
          }
          return [];
        })
        .filter((e) => !url.searchParams.get('type') || e.type === url.searchParams.get('type'))
        .sort((a, b) => Date.parse(a.dueAt) - Date.parse(b.dueAt));
      return paged(entries, url);
    }),
    route('get', '/api/v1/reports/overdue', 'ANY', 200, ({ url }) => paged(overdueEntries(), url)),
    route('get', '/api/v1/reports/revenue', 'OWNER', 200, ({ url }) => {
      const to = url.searchParams.get('to') ?? db.today().slice(0, 7);
      const from = url.searchParams.get('from') ?? addMonths(to, -5);
      const figures = (inRange: (time: string) => boolean) => {
        const sum = (...types: string[]) =>
          db.bookings
            .flatMap((b) => b.ledger)
            .filter((e) => types.includes(e.type) && inRange(e.createdAt))
            .reduce((n, e) => n + toMinor(e.amount), 0n);
        const closed = db.bookings.filter((b) => b.closedAt && inRange(b.closedAt));
        const received = sum('ADVANCE', 'BALANCE') - sum('RENTAL_REFUND');
        const retained = closed.reduce((n, b) => n + toMinor(b.depositApplied), 0n);
        return {
          rentalReceived: fromMinor(received),
          depositRetained: fromMinor(retained),
          total: fromMinor(received + retained),
          lateFeesCharged: fromMinor(sum('LATE_FEE')),
          damageCharged: fromMinor(sum('DAMAGE_DEDUCTION')),
          bookingsClosed: closed.length,
        };
      };
      const months = [];
      for (let month = from; month <= to; month = addMonths(month, 1)) {
        months.push({ month, ...figures((time) => db.dayOf(time).startsWith(month)) });
      }
      const inside = (time: string) => {
        const month = db.dayOf(time).slice(0, 7);
        return month >= from && month <= to;
      };
      return { currency: db.shop.currency, timezone: db.zone, months, totals: figures(inside) };
    }),
    route('get', '/api/v1/reports/utilisation', 'OWNER', 200, ({ url }) => {
      const to = url.searchParams.get('to') ?? db.today();
      const from = url.searchParams.get('from') ?? addDays(to, -29);
      const start = Date.parse(toInstant(from, '00:00', db.zone));
      const end = Date.parse(toInstant(addDays(to, 1), '00:00', db.zone));
      const entries = db.items
        .filter((i) => i.active)
        .map((record) => {
          const item = db.item(record.id);
          const used = db.bookings
            .filter((b) => ['CONFIRMED', 'HANDED_OVER', 'RETURNED', 'CLOSED'].includes(b.status))
            .flatMap((b) => {
              const quantity = b.lines.find((l) => l.itemId === item.id)?.quantity ?? 0;
              const overlap =
                Math.min(end, Date.parse(b.returnedAt ?? b.endAt)) -
                Math.max(start, Date.parse(b.startAt));
              return quantity > 0 && overlap > 0 ? [(quantity * overlap) / HOUR] : [];
            });
          const bookedHours = Math.round(used.reduce((n, hours) => n + hours, 0));
          const capacityHours = (item.totalQuantity * (end - start)) / HOUR;
          const share = capacityHours === 0 ? 0 : (bookedHours / capacityHours) * 100;
          return {
            itemId: item.id,
            itemName: item.name,
            kind: item.kind,
            capacity: item.totalQuantity,
            bookedHours,
            capacityHours,
            utilisationPercent: Math.min(100, Math.round(share * 10) / 10),
            bookings: used.length,
          };
        })
        .sort(
          (a, b) =>
            b.utilisationPercent - a.utilisationPercent || a.itemName.localeCompare(b.itemName),
        );
      return paged(entries, url);
    }),

    route('get', '/api/v1/public/shops/:slug', 'PUBLIC', 200, ({ params }) => {
      const shop = publicShop(params.slug);
      const pickup = toInstant(db.today(), shop.settings.pickupTime, db.zone);
      return {
        slug: shop.slug,
        name: shop.settings.name,
        description: shop.settings.description ?? null,
        contactPhone: shop.settings.contactPhone ?? null,
        contactEmail: shop.settings.contactEmail ?? null,
        timezone: shop.timezone,
        currency: shop.currency,
        pickupTime: shop.settings.pickupTime,
        returnTime: shop.settings.returnTime,
        earliestStartDate: Date.parse(pickup) > Date.now() ? db.today() : addDays(db.today(), 1),
        isDemo: shop.isDemo,
      };
    }),
    route('get', '/api/v1/public/shops/:slug/items', 'PUBLIC', 200, ({ params, url }) => {
      publicShop(params.slug);
      const items = db.items
        .filter((i) => i.active && matches(url.searchParams.get('q'), i.name))
        .sort((a, b) => a.name.localeCompare(b.name))
        .map(({ id, name, description, dailyRate, deposit }) => ({
          id,
          name,
          description: description ?? null,
          dailyRate,
          deposit,
        }));
      return paged(items, url);
    }),
    route('get', '/api/v1/public/shops/:slug/availability', 'PUBLIC', 200, ({ params, url }) => {
      publicShop(params.slug);
      const query = url.searchParams;
      return publicAvailability(
        query.getAll('itemId'),
        query.get('from') ?? '',
        query.get('to') ?? '',
      );
    }),
    route('post', '/api/v1/public/shops/:slug/booking-requests', 'PUBLIC', 201, async (context) => {
      const shop = publicShop(context.params.slug);
      const input = await body<{
        name: string;
        phone: string;
        email?: string | null;
        startDate: string;
        endDate: string;
        lines: NewLine[];
        message?: string | null;
      }>(context);
      const startAt = toInstant(input.startDate, shop.settings.pickupTime, db.zone);
      const endAt = toInstant(input.endDate, shop.settings.returnTime, db.zone);
      db.checkPeriod(startAt, endAt);
      db.checkFree(startAt, endAt, input.lines);
      const known = db.customers.find((c) => c.phone === input.phone);
      const booking = db.create({
        status: 'QUOTE',
        source: 'PUBLIC',
        customerId: known?.id ?? addCustomer(input, 'PUBLIC').id,
        startAt,
        endAt,
        lines: input.lines,
        quote: { sourceText: input.message ?? null, aiUsed: false },
        actor: null,
      });
      const summary = db.summary(booking);
      return {
        reference: summary.reference,
        startDate: input.startDate,
        endDate: input.endDate,
        rentalDays: summary.rentalDays,
        estimatedTotal: summary.rentalTotal,
        depositTotal: summary.depositTotal,
        currency: shop.currency,
        validUntil: summary.validUntil,
      };
    }),
  ];

  return {
    db,
    handlers,
    signIn: (role) => issue(db.user(role)).refreshToken,
    expireAccessTokens: () => {
      accessTokens = new Map();
    },
    revokeSessions: () => {
      accessTokens = new Map();
      refreshTokens = new Map();
    },
  };
}
