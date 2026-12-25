import { type ReactNode, useDeferredValue, useId, useRef, useState } from 'react';
import { classes, Field } from './ui';

export interface Option<T> {
  key: string;
  label: string;
  detail?: ReactNode;
  value: T;
}

/** A search field with a list of suggestions. Works with the arrow keys, Enter and Escape. */
export function Combobox<T>({
  label,
  placeholder,
  hint,
  error,
  useOptions,
  onSelect,
}: {
  label: string;
  placeholder?: string;
  hint?: ReactNode;
  error?: string | null;
  /** A hook that finds the options for the typed text. */
  useOptions: (text: string, open: boolean) => { options: Option<T>[]; pending: boolean };
  onSelect: (value: T) => void;
}) {
  const listId = useId();
  const [text, setText] = useState('');
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const input = useRef<HTMLInputElement>(null);
  const { options, pending } = useOptions(useDeferredValue(text.trim()), open);

  const choose = (option: Option<T> | undefined) => {
    if (!option) return;
    onSelect(option.value);
    setText('');
    setOpen(false);
    setActive(0);
  };

  return (
    <Field label={label} hint={hint} error={error}>
      {(control) => (
        <div className="combobox">
          <input
            {...control}
            ref={input}
            role="combobox"
            aria-expanded={open}
            aria-controls={listId}
            aria-autocomplete="list"
            aria-activedescendant={open && options[active] ? `${listId}-${active}` : undefined}
            autoComplete="off"
            placeholder={placeholder}
            value={text}
            onChange={(event) => {
              setText(event.target.value);
              setOpen(true);
              setActive(0);
            }}
            onClick={() => {
              setOpen(true);
            }}
            onBlur={() => {
              setOpen(false);
            }}
            onKeyDown={(event) => {
              if (event.key === 'ArrowDown') {
                event.preventDefault();
                setActive(open ? Math.min(active + 1, options.length - 1) : 0);
                setOpen(true);
              } else if (event.key === 'ArrowUp') {
                event.preventDefault();
                setActive(Math.max(active - 1, 0));
              } else if (event.key === 'Enter') {
                if (open) {
                  event.preventDefault();
                  choose(options[active]);
                }
              } else if (event.key === 'Escape' && open) {
                event.preventDefault();
                event.stopPropagation();
                setOpen(false);
              }
            }}
          />
          <ul id={listId} role="listbox" aria-label={label} hidden={!open}>
            {options.map((option, i) => (
              // Keys are handled by the input, which keeps the focus.
              // eslint-disable-next-line jsx-a11y/click-events-have-key-events
              <li
                key={option.key}
                id={`${listId}-${i}`}
                role="option"
                aria-selected={i === active}
                className={classes(i === active && 'is-active')}
                onMouseDown={(event) => {
                  event.preventDefault();
                }}
                onClick={() => {
                  choose(option);
                }}
              >
                <span>{option.label}</span>
                {option.detail && <span className="muted">{option.detail}</span>}
              </li>
            ))}
            {options.length === 0 && (
              <li role="presentation" className="combobox-none">
                {pending ? 'Searching' : 'Nothing found'}
              </li>
            )}
          </ul>
        </div>
      )}
    </Field>
  );
}
