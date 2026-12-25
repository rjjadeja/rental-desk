import type { BookingDetail } from '../../api/types';
import { useSession } from '../../auth/AuthProvider';
import { Money } from '../../components/domain';
import { classes, Panel } from '../../components/ui';
import { formatDateTime } from '../../lib/dates';
import { LEDGER_LABEL, METHOD_LABEL } from '../../lib/labels';
import { isPositive } from '../../lib/money';

/** Every movement of money, in the order in which it was written down. */
export function Ledger({ booking }: { booking: BookingDetail }) {
  const { shop } = useSession();
  return (
    <Panel title="Ledger" className="ledger">
      {booking.ledger.length === 0 ? (
        <p className="muted">No money has moved yet.</p>
      ) : (
        <table className="table">
          <thead>
            <tr>
              <th scope="col">Entry</th>
              <th scope="col" className="number">
                In
              </th>
              <th scope="col" className="number">
                Out
              </th>
              <th scope="col" className="number">
                Charge
              </th>
            </tr>
          </thead>
          <tbody>
            {booking.ledger.map((entry) => {
              const cell = (direction: typeof entry.direction) => (
                <td className={classes('number', `ledger-${direction.toLowerCase()}`)}>
                  {entry.direction === direction && <Money amount={entry.amount} />}
                </td>
              );
              return (
                <tr key={entry.id}>
                  <th scope="row">
                    {LEDGER_LABEL[entry.type]}
                    <span className="muted entry-detail">
                      {formatDateTime(entry.createdAt, shop.timezone)}
                      {entry.method && `, ${METHOD_LABEL[entry.method]}`}
                      {entry.reference && ` ${entry.reference}`}, {entry.recordedBy}
                    </span>
                  </th>
                  {cell('IN')}
                  {cell('OUT')}
                  {cell('CHARGE')}
                </tr>
              );
            })}
          </tbody>
        </table>
      )}
    </Panel>
  );
}

export function SettlementSheet({ booking }: { booking: BookingDetail }) {
  const s = booking.settlement;
  const row = (
    label: string,
    amount: string,
    options: { strong?: boolean; hide?: boolean } = {},
  ) =>
    options.hide ? null : (
      <div className={classes(options.strong && 'is-total')}>
        <dt>{label}</dt>
        <dd>
          <Money amount={amount} />
        </dd>
      </div>
    );
  const isReturned = booking.status === 'RETURNED';
  return (
    <Panel title="Settlement" className="settlement">
      <dl className="totals">
        {row('Rent', s.rentalTotal)}
        {row('Late fee', s.lateFee, { hide: !isPositive(s.lateFee) })}
        {row('Damage', s.damage, { hide: !isPositive(s.damage) })}
        {row('Total due', s.totalDue, { strong: true })}
        {row('Rent paid', s.rentalPaid)}
        {row('Taken from the deposit', s.depositApplied, { hide: !isPositive(s.depositApplied) })}
        {row('Written off', s.writtenOff, { hide: !isPositive(s.writtenOff) })}
        {row('Still owed', s.outstanding, { strong: true })}
      </dl>
      <dl className="totals deposit-box">
        {row('Deposit held', s.depositHeld)}
        {row('Deposit given back', s.depositRefunded, { hide: !isPositive(s.depositRefunded) })}
        {isReturned && row('Used for what is owed', s.depositToApply)}
        {isReturned && row('To give back', s.depositToRefund, { strong: true })}
        {isReturned &&
          row('Not covered', s.shortfall, { strong: true, hide: !isPositive(s.shortfall) })}
      </dl>
    </Panel>
  );
}
