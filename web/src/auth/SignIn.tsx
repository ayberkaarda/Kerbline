import { type SyntheticEvent, useState } from 'react';
import { AnswerLost, Refused } from '../api/client';
import { Logo } from '../ui/Logo';
import { KeyRefused } from './session';
import './SignIn.css';

interface Props {
  open: (key: string) => Promise<void>;
  /** The key to the invented city, or empty if this server has none. */
  sampleKey: string;
  /** Why somebody is here again. */
  notice: string;
}

export function SignIn({ open, sampleKey, notice }: Props) {
  const [key, setKey] = useState('');
  const [busy, setBusy] = useState<'key' | 'sample' | null>(null);
  const [problem, setProblem] = useState('');

  const enter = async (which: 'key' | 'sample') => {
    setBusy(which);
    setProblem('');
    try {
      await open(which === 'sample' ? sampleKey : key);
    } catch (error) {
      setBusy(null);
      setProblem(
        error instanceof KeyRefused || error instanceof Refused
          ? error.message
          : error instanceof AnswerLost
            ? 'The server did not answer. Try again in a moment.'
            : 'The console could not be opened. Try again in a moment.',
      );
      document.getElementById('key')?.focus();
    }
  };
  const message = busy === null ? problem || notice : '';

  return (
    <div className="sign-in">
      <header className="sign-in-street">
        <Logo line="var(--damson-light)" />
        <p>Every order, kerb to kerb.</p>
        <KerbLine />
      </header>
      <main>
        <form
          noValidate
          onSubmit={(event: SyntheticEvent) => {
            event.preventDefault();
            if (key.trim() === '') {
              setProblem('Enter a key first.');
              document.getElementById('key')?.focus();
            } else void enter('key');
          }}
        >
          <h1>Open the console</h1>
          <p className="muted">The console can do what your key can do.</p>
          <label htmlFor="key">API key</label>
          <input
            id="key"
            type="password"
            value={key}
            aria-invalid={problem !== ''}
            aria-describedby="key-hint key-problem"
            autoCapitalize="none"
            autoComplete="off"
            spellCheck={false}
            onChange={(event) => {
              setKey(event.target.value);
            }}
          />
          <p id="key-hint" className="muted sign-in-hint">
            It stays in this tab and is forgotten when you close it.
          </p>
          <button type="submit" className="button primary" disabled={busy !== null}>
            {busy === 'key' ? 'Opening' : 'Open'}
          </button>
          <p id="key-problem" role="alert" className="sign-in-problem">
            {message}
          </p>
        </form>
        {sampleKey !== '' && (
          <section>
            <h2>No key at hand?</h2>
            <p className="muted">
              This server has a city with invented couriers and orders. You can change everything in it.
            </p>
            <button
              type="button"
              className="button"
              disabled={busy !== null}
              onClick={() => void enter('sample')}
            >
              {busy === 'sample' ? 'Opening' : 'Open the sample city'}
            </button>
          </section>
        )}
      </main>
    </div>
  );
}

/** The line of the identity. It crosses the page and pulls in once for every stop. */
function KerbLine() {
  const stops = [250, 680, 1110];
  const line = stops.map((x) => `H${x} l55 -54.5 h55 l54 54.5`).join(' ');
  return (
    <svg className="kerb-line" viewBox="0 0 1440 160" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
      {stops.map((x) => (
        <path key={x} d={`M${x + 7} 10h147v34h-147z`} fill="var(--chalk)" />
      ))}
      <path d={`M-400 132 ${line} H1840`} fill="none" stroke="var(--damson-light)" strokeWidth="34" />
    </svg>
  );
}
