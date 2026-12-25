import { Route, Routes } from 'react-router';
import { BookingScreen } from './screens/booking/BookingScreen';
import { BookingsScreen } from './screens/booking/BookingsScreen';
import { ReturnScreen } from './screens/booking/ReturnScreen';
import { CalendarScreen } from './screens/calendar/CalendarScreen';
import { CatalogueScreen } from './screens/catalogue/CatalogueScreen';
import { ItemScreen } from './screens/catalogue/ItemScreen';
import { CustomerScreen, CustomersScreen } from './screens/CustomersScreen';
import { DashboardScreen } from './screens/DashboardScreen';
import { Layout } from './screens/Layout';
import { NotFoundScreen } from './screens/NotFoundScreen';
import { EnquiryScreen } from './screens/order/EnquiryScreen';
import { NewBookingScreen } from './screens/order/NewBookingScreen';
import { ReportsScreen } from './screens/reports/ReportsScreen';
import { SettingsScreen } from './screens/settings/SettingsScreen';

export default function StaffApp() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<DashboardScreen />} />
        <Route path="bookings" element={<BookingsScreen />} />
        <Route path="bookings/new" element={<NewBookingScreen />} />
        <Route path="bookings/:bookingId" element={<BookingScreen />} />
        <Route path="bookings/:bookingId/return" element={<ReturnScreen />} />
        <Route path="enquiries/new" element={<EnquiryScreen />} />
        <Route path="calendar" element={<CalendarScreen />} />
        <Route path="catalogue" element={<CatalogueScreen />} />
        <Route path="catalogue/:itemId" element={<ItemScreen />} />
        <Route path="customers" element={<CustomersScreen />} />
        <Route path="customers/:customerId" element={<CustomerScreen />} />
        <Route path="reports/:report?" element={<ReportsScreen />} />
        <Route path="settings" element={<SettingsScreen />} />
        <Route path="*" element={<NotFoundScreen />} />
      </Route>
    </Routes>
  );
}
