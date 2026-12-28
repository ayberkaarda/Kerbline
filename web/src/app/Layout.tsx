import { type ReactNode, useEffect, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useMatch } from 'react-router';
import { Logo } from '../ui/Logo';
import { clock } from '../ui/time';
import { useConsole, useLive, useMoment } from './console';
import './Layout.css';

/** The header, and the page below it. The last order stays one step away. */
export function Layout() {
  const { pathname } = useLocation();
  const here = useMatch('/orders/:id')?.params.id ?? null;
  const [last, setLast] = useState(here);
  if (here !== null && here !== last) setLast(here);
  const order = here ?? last;

  useEffect(() => {
    window.scrollTo(0, 0);
  }, [pathname]);

  return (
    <>
      <a
        className="skip"
        href="#main"
        onClick={(event) => {
          event.preventDefault();
          document.getElementById('main')?.focus();
        }}
      >
        Skip to content
      </a>
      <header className={here === null ? 'header' : 'header on-order'}>
        <Link to="/" className="header-logo">
          <Logo />
        </Link>
        <Link to="/" className="header-back">
          <svg aria-hidden="true" width="10" height="16" viewBox="0 0 10 16">
            <path d="M8.5 1L2 8L8.5 15" fill="none" stroke="currentColor" strokeWidth="2.4" />
          </svg>
          Live
        </Link>
        <nav aria-label="Views">
          <NavLink to="/" end>
            Live
          </NavLink>
          {order !== null && <NavLink to={`/orders/${order}`}>Assignment #{order}</NavLink>}
        </nav>
        <Connection />
        <Clock />
      </header>
      <Outlet />
    </>
  );
}

function Clock() {
  const { now } = useMoment();
  return (
    <time className="header-clock" dateTime={new Date(now).toISOString()}>
      {clock(now)}
    </time>
  );
}

/** Says where the data is from, and first of all whether it is still true. */
function Connection(): ReactNode {
  const { sample, live } = useConsole();
  const { status } = useLive();
  const lost = status.name === 'lost' || status.name === 'refused';
  return (
    <div className="header-state">
      <p role="status" className={lost || status.name === 'loading' ? 'header-lost' : ''}>
        {status.name === 'lost' && (
          <>
            <b>Connection lost.</b>
            {status.since === null ? (
              <span className="header-more"> {status.reason}</span>
            ) : (
              <span>
                <span className="header-more"> What you see is</span> from {clock(status.since)}.
              </span>
            )}
          </>
        )}
        {status.name === 'refused' && <b>{status.reason}</b>}
        {status.name === 'loading' && (
          <>
            <b>Loading again.</b>
            <span className="header-more"> What you see may be out of date.</span>
          </>
        )}
        {(status.name === 'live' || status.name === 'starting') && sample && 'Sample data'}
      </p>
      {lost && (
        <button type="button" className="text-button" onClick={live.retry}>
          Try now
        </button>
      )}
    </div>
  );
}

const ROLES = {
  READER: 'reader',
  SHOP: 'shop',
  GATEWAY: 'gateway',
  DISPATCHER: 'dispatcher',
  ADMIN: 'admin',
};

/** At the end of each page. */
export function Footer() {
  const { me, signOut } = useConsole();
  return (
    <footer className="footer">
      <p>
        Signed in with {me.keyName}, {ROLES[me.role]}
      </p>
      <button type="button" className="text-button" onClick={signOut}>
        Sign out
      </button>
    </footer>
  );
}
