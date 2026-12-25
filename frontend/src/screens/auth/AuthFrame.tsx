import type { ReactNode } from 'react';
import { ItemPicture } from '../../components/ItemPicture';

const SHELF = ['Camera', 'Speaker', 'Chair', 'Lens', 'Mixer', 'Light', 'Microphone', 'Table'];

/** The page around signing in and signing up: a shelf of things to rent, and the form. */
export function AuthFrame({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="auth">
      <div className="auth-shelf">
        <p className="wordmark">Rental Desk</p>
        <p className="auth-line">
          Bookings, deposits and returns for shops that rent things by the day.
        </p>
        <div className="shelf" aria-hidden="true">
          {SHELF.map((name) => (
            <span key={name}>
              <ItemPicture name={name} />
            </span>
          ))}
        </div>
      </div>
      <main className="auth-form">
        <h1>{title}</h1>
        {children}
      </main>
    </div>
  );
}
