import { Link } from 'react-router';
import type { BookingSummary } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { Money, StatusMark } from '../../components/domain';
import { formatDateTime, formatRelative } from '../../lib/dates';

export function BookingTable({
  bookings,
  withCustomer = true,
}: {
  bookings: BookingSummary[];
  withCustomer?: boolean;
}) {
  const { shop } = useSession();
  const zone = shop.timezone;
  return (
    <div className="table-wrap">
      <table className="table table-cards">
        <thead>
          <tr>
            <th scope="col">Booking</th>
            {withCustomer && <th scope="col">Customer</th>}
            <th scope="col">Items</th>
            <th scope="col">Pickup</th>
            <th scope="col">Return</th>
            <th scope="col">Status</th>
            <th scope="col" className="number">
              Rent
            </th>
          </tr>
        </thead>
        <tbody>
          {bookings.map((booking) => {
            const deadline = booking.status === 'HOLD' ? booking.holdExpiresAt : booking.validUntil;
            return (
              <tr key={booking.id}>
                <th scope="row">
                  <Link to={`/bookings/${booking.id}`}>{booking.reference}</Link>
                </th>
                {withCustomer && <td data-label="Customer">{booking.customer.name}</td>}
                <td data-label="Items" className="cell-items">
                  {booking.itemSummary}
                </td>
                <td data-label="Pickup" className="nowrap">
                  {formatDateTime(booking.startAt, zone)}
                </td>
                <td data-label="Return" className="nowrap">
                  {formatDateTime(booking.endAt, zone)}
                </td>
                <td data-label="Status">
                  <StatusMark status={booking.status} overdue={booking.overdue} />
                  {(booking.status === 'HOLD' || booking.status === 'QUOTE') && deadline && (
                    <span className="muted deadline"> ends {formatRelative(deadline)}</span>
                  )}
                </td>
                <td data-label="Rent" className="number">
                  <Money amount={booking.rentalTotal} />
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
