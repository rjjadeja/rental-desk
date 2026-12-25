import { useEffect, useState } from 'react';
import { Field } from './ui';

/** Waits until the person stops typing before it searches. */
export function SearchField({
  label,
  placeholder,
  value,
  onSearch,
}: {
  label: string;
  placeholder?: string;
  value: string;
  onSearch: (text: string) => void;
}) {
  const [text, setText] = useState(value);
  const [searched, setSearched] = useState(value);
  if (value !== searched) {
    setSearched(value);
    // The filters were cleared from outside.
    if (value === '') setText('');
  }
  useEffect(() => {
    if (text.trim() === value) return undefined;
    const timer = setTimeout(() => {
      onSearch(text.trim());
    }, 300);
    return () => {
      clearTimeout(timer);
    };
  }, [text, value, onSearch]);
  return (
    <Field label={label} className="search-field">
      {(control) => (
        <input
          {...control}
          type="search"
          placeholder={placeholder}
          value={text}
          onChange={(event) => {
            setText(event.target.value);
          }}
        />
      )}
    </Field>
  );
}
