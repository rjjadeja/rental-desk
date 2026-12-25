import { useState } from 'react';
import { useElementWidth } from '../../lib/useElementWidth';
import type { RevenueReport } from '../../api/types';
import { formatMonth } from '../../lib/dates';
import { formatMoney, toMinor } from '../../lib/money';

const HEIGHT = 240;
const PLOT_TOP = 24;
const LEFT = 64;
const NARROWEST_COLUMN = 74;
const BAR = 24;
const GAP = 2;

type Month = RevenueReport['months'][number];

/** Lengths on the screen may be rounded; the figures beside them never are. */
const size = (amount: string) => Number(toMinor(amount)) / 100;

function niceStep(top: number): number {
  const rough = top / 4;
  const power = 10 ** Math.floor(Math.log10(rough));
  return ([1, 2, 2.5, 5, 10].find((n) => n * power >= rough) ?? 10) * power;
}

export function RevenueChart({ report }: { report: RevenueReport }) {
  const [active, setActive] = useState<Month | null>(null);
  const [frame, available] = useElementWidth<HTMLDivElement>();
  const { months, currency } = report;
  const parts = months.map((month) => [size(month.rentalReceived), size(month.depositRetained)]);
  const highest = Math.max(1, ...parts.map((p) => p.reduce((n, v) => n + Math.max(0, v), 0)));
  const lowest = Math.min(0, ...parts.map((p) => p.reduce((n, v) => n + Math.min(0, v), 0)));
  const step = niceStep(Math.max(highest, -lowest));
  const top = Math.ceil(highest / step) * step;
  const bottom = Math.floor(lowest / step) * step;
  const y = (value: number) =>
    PLOT_TOP + ((top - value) / (top - bottom)) * (HEIGHT - PLOT_TOP - 4);
  const ticks = Array.from(
    { length: Math.round((top - bottom) / step) + 1 },
    (_, i) => bottom + i * step,
  );
  const compact = new Intl.NumberFormat('en', { notation: 'compact', maximumFractionDigits: 1 });
  const band = Math.max(NARROWEST_COLUMN, (available - LEFT) / months.length);
  const width = LEFT + months.length * band;
  const best = months.reduce<Month | undefined>(
    (a, b) => (!a || size(b.total) > size(a.total) ? b : a),
    undefined,
  );

  return (
    <figure className="chart">
      <ul className="chart-legend">
        <li>
          <span className="key series-1" /> Rent received
        </li>
        <li>
          <span className="key series-2" /> Kept from deposits
        </li>
      </ul>
      <div className="chart-scroll" ref={frame}>
        <svg
          viewBox={`0 0 ${width} ${HEIGHT + 28}`}
          width={width}
          height={HEIGHT + 28}
          role="img"
          aria-label="Revenue by month. The table below has the same figures."
        >
          {ticks.map((tick) => (
            <g key={tick}>
              <line
                x1={LEFT}
                x2={width}
                y1={y(tick)}
                y2={y(tick)}
                className={tick === 0 ? 'axis' : 'grid'}
              />
              <text x={LEFT - 10} y={y(tick) + 4} textAnchor="end">
                {compact.format(tick)}
              </text>
            </g>
          ))}
          {months.map((month, i) => {
            const x = LEFT + i * band + (band - BAR) / 2;
            const rent = size(month.rentalReceived);
            const kept = size(month.depositRetained);
            const keptFrom = Math.max(0, rent);
            const rentHeight = Math.abs(y(0) - y(rent));
            const keptHeight = Math.max(0, y(keptFrom) - y(keptFrom + kept));
            return (
              <g
                key={month.month}
                onMouseEnter={() => {
                  setActive(month);
                }}
                onMouseLeave={() => {
                  setActive(null);
                }}
              >
                <rect
                  x={LEFT + i * band}
                  y={0}
                  width={band}
                  height={HEIGHT}
                  className={active === month ? 'band is-on' : 'band'}
                />
                {rentHeight > 0 && (
                  <path
                    className="series-1"
                    d={column(x, y(Math.max(0, rent)), rentHeight, kept > 0 || rent < 0)}
                  />
                )}
                {keptHeight > GAP && (
                  <path
                    className="series-2"
                    d={column(x, y(keptFrom + kept), keptHeight - GAP, false)}
                  />
                )}
                {month === best && size(month.total) > 0 && (
                  <text
                    x={x + BAR / 2}
                    y={y(keptFrom + kept) - 8}
                    textAnchor="middle"
                    className="value"
                  >
                    {formatMoney(month.total, currency)}
                  </text>
                )}
                <text x={x + BAR / 2} y={HEIGHT + 18} textAnchor="middle">
                  {formatMonth(month.month)}
                </text>
              </g>
            );
          })}
        </svg>
      </div>
      <p className="chart-readout" aria-hidden="true">
        {active ? (
          <>
            <strong>{formatMonth(active.month, 'long')}</strong>{' '}
            {formatMoney(active.rentalReceived, currency)} rent,{' '}
            {formatMoney(active.depositRetained, currency)} from deposits,{' '}
            {formatMoney(active.total, currency)} in total
          </>
        ) : (
          'Point at a month for its figures.'
        )}
      </p>
    </figure>
  );
}

/** A column with rounded top corners, unless something stands on it. */
function column(x: number, top: number, height: number, flat: boolean): string {
  const r = flat ? 0 : Math.min(4, height);
  const base = top + height;
  return `M${x} ${base}V${top + r}q0 ${-r} ${r} ${-r}h${BAR - 2 * r}q${r} 0 ${r} ${r}V${base}z`;
}
