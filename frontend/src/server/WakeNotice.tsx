import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider';
import { Button } from '../components/ui';
import { useWakeState, waitForServer } from './wake';

/**
 * Explains a cold start. The host puts the server to sleep when nobody uses it, so the first
 * visitor waits for about a minute.
 */
export function WakeNotice() {
  const state = useWakeState();
  const queryClient = useQueryClient();
  const auth = useAuth();
  const tryAgain = async () => {
    if (!(await waitForServer())) return;
    if (auth.state.status === 'unreachable') auth.restore();
    await queryClient.refetchQueries({ predicate: (query) => query.state.status === 'error' });
  };
  if (state === 'awake') return null;
  return (
    <div className="wake" role={state === 'waking' ? 'status' : 'alert'}>
      <Shutter raised={state === 'waking'} />
      {state === 'waking' ? (
        <div>
          <p className="wake-title">Waking the server, this can take about a minute</p>
          <Elapsed />
        </div>
      ) : (
        <div>
          <p className="wake-title">The server did not wake up</p>
          <p>It may be down, or your connection is. Nothing you typed is lost.</p>
          <Button
            variant="primary"
            onClick={() => {
              void tryAgain();
            }}
          >
            Try again
          </Button>
        </div>
      )}
    </div>
  );
}

const USUAL_SECONDS = 90;

function Elapsed() {
  const [seconds, setSeconds] = useState(0);
  useEffect(() => {
    const timer = setInterval(() => {
      setSeconds((s) => s + 1);
    }, 1_000);
    return () => {
      clearInterval(timer);
    };
  }, []);
  return (
    <>
      <p>
        {seconds < USUAL_SECONDS
          ? 'It sleeps when nobody is at the counter. The page goes on by itself, no need to reload.'
          : 'It takes longer than usual today. Please leave this page open, it goes on by itself.'}
      </p>
      <span className="wake-meter" aria-hidden="true">
        <span style={{ width: `${Math.min(95, (seconds / USUAL_SECONDS) * 100)}%` }} />
      </span>
    </>
  );
}

function Shutter({ raised }: { raised: boolean }) {
  return (
    <svg
      className={raised ? 'shutter is-raising' : 'shutter'}
      viewBox="0 0 96 72"
      aria-hidden="true"
    >
      <rect x="4" y="14" width="88" height="54" className="shutter-room" />
      <rect x="14" y="50" width="68" height="18" className="shutter-counter" />
      <g className="shutter-slats">
        {[14, 23, 32, 41, 50, 59].map((y) => (
          <rect key={y} x="4" y={y} width="88" height="8.4" />
        ))}
      </g>
      <rect x="0" y="6" width="96" height="9" rx="2" className="shutter-box" />
    </svg>
  );
}
