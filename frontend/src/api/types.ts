import type { components, operations } from './schema';

type Schemas = components['schemas'];

export type Availability = Schemas['Availability'];
export type AvailabilityCalendar = Schemas['AvailabilityCalendar'];
export type BookingAction = Schemas['BookingAction'];
export type BookingCreate = Schemas['BookingCreate'];
export type BookingDetail = Schemas['BookingDetail'];
export type BookingLine = Schemas['BookingLine'];
export type BookingSource = Schemas['BookingSource'];
export type BookingStatus = Schemas['BookingStatus'];
export type BookingSummary = Schemas['BookingSummary'];
export type BookingUpdate = Schemas['BookingUpdate'];
export type Currency = Schemas['Currency'];
export type Customer = Schemas['Customer'];
export type CustomerInput = Schemas['CustomerInput'];
export type DamageReportCreate = Schemas['DamageReportCreate'];
export type EnquiryLine = Schemas['EnquiryLine'];
export type EnquiryParseResult = Schemas['EnquiryParseResult'];
export type ErrorCode = Schemas['ErrorCode'];
export type HistoryEntry = Schemas['HistoryEntry'];
export type Item = Schemas['Item'];
export type ItemKind = Schemas['ItemKind'];
export type ItemUnit = Schemas['ItemUnit'];
export type LateFeeRule = Schemas['LateFeeRule'];
export type LedgerEntryType = Schemas['LedgerEntryType'];
export type OverdueEntry = Schemas['OverdueEntry'];
export type PaymentMethod = Schemas['PaymentMethod'];
export type ProblemDetail = Schemas['ProblemDetail'];
export type PublicBookingReceipt = Schemas['PublicBookingReceipt'];
export type PublicItem = Schemas['PublicItem'];
export type PublicShop = Schemas['PublicShop'];
export type QuoteCreate = Schemas['QuoteCreate'];
export type RevenueReport = Schemas['RevenueReport'];
export type Role = Schemas['Role'];
export type Shop = Schemas['Shop'];
export type ShopSettings = Schemas['ShopSettings'];
export type StockConflict = Schemas['StockConflict'];
export type TokenResponse = Schemas['TokenResponse'];
export type UnitCondition = Schemas['UnitCondition'];
export type UpcomingEntry = Schemas['UpcomingEntry'];
export type User = Schemas['User'];
export type UtilisationEntry = Schemas['UtilisationEntry'];

export type BookingSort = NonNullable<
  NonNullable<operations['listBookings']['parameters']['query']>['sort']
>;

/** What every paged list has in common. */
export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}
