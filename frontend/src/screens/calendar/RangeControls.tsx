import { useSession } from '../../auth/AuthProvider';
import { Button, Segmented } from '../../components/ui';
import { addDays, formatDate, today } from '../../lib/dates';

interface Range {
  from: string;
  days: number;
}

export function RangeControls({
  from,
  days,
  onChange,
}: Range & { onChange: (range: Range) => void }) {
  const { shop } = useSession();
  const zone = shop.timezone;
  const move = (by: number) => () => {
    onChange({ from: addDays(from, by), days });
  };
  return (
    <div className="range-controls">
      <Segmented
        label="Days shown"
        value={String(days)}
        options={[
          { value: '14', label: '2 weeks' },
          { value: '28', label: '4 weeks' },
        ]}
        onChange={(value) => {
          onChange({ from, days: Number(value) });
        }}
      />
      <Button aria-label="Earlier" onClick={move(-7)}>
        ←
      </Button>
      <Button
        onClick={() => {
          onChange({ from: addDays(today(zone), -4), days });
        }}
      >
        Today
      </Button>
      <Button aria-label="Later" onClick={move(7)}>
        →
      </Button>
      <span className="range-name" aria-live="polite">
        {formatDate(from, zone)} to {formatDate(addDays(from, days - 1), zone)}
      </span>
    </div>
  );
}
