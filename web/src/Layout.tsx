import { useState } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router';
import { useSessionState, useSessionStore } from './auth/SessionContext';
import { AccountIcon, BrandMark, EventsIcon, LocationIcon, ManageIcon, TicketIcon } from './icons';
import { LocationGate } from './location/LocationGate';

export function Layout() {
  const session = useSessionState();
  const store = useSessionStore();
  const [leaving, setLeaving] = useState(false);
  const { pathname } = useLocation();

  async function signOut() {
    setLeaving(true);
    try {
      await store.logout();
    } finally {
      setLeaving(false);
    }
  }

  // A new page element for each path, so the page slides in (the animation is in styles.css and off for people who
  // asked their device for less motion). Only the path counts: a page change inside one list keeps its state.
  const page = (
    <div key={pathname} className="page">
      <Outlet />
    </div>
  );

  return (
    <>
      <header className="site-header">
        <Link to="/" className="brand">
          <BrandMark />
          <span>TicketFlow</span>
        </Link>
        {session.status === 'signedIn' && (
          // On a phone this is the bar at the bottom of the screen; on a wide screen it sits in the header.
          <nav aria-label="Main" className="tab-bar">
            <NavLink to="/" end>
              <EventsIcon />
              <span className="tab-label">Events</span>
            </NavLink>
            <NavLink to="/bookings">
              <TicketIcon />
              <span className="tab-label">My tickets</span>
            </NavLink>
            {session.user.roles.includes('ORGANIZER') && (
              <NavLink to="/organizer">
                <ManageIcon />
                <span className="tab-label">My events</span>
              </NavLink>
            )}
            {session.user.roles.includes('ADMIN') && (
              <NavLink to="/admin/locations">
                <LocationIcon />
                <span className="tab-label">Locations</span>
              </NavLink>
            )}
            <NavLink to="/account">
              <AccountIcon />
              <span className="tab-label">{session.user.displayName}</span>
            </NavLink>
          </nav>
        )}
        <div className="header-actions">
          {session.status === 'signedIn' && (
            <button type="button" className="quiet" onClick={() => void signOut()} disabled={leaving}>
              Sign out
            </button>
          )}
          {session.status === 'signedOut' && (
            <>
              <Link to="/login">Sign in</Link>
              <Link to="/register" className="button-link">
                Create account
              </Link>
            </>
          )}
        </div>
      </header>
      <main>
        {session.status === 'signedIn' ? (
          // One per signed-in user: sends positions in the background once they have opted in (ADR-0015).
          <LocationGate key={session.user.id}>{page}</LocationGate>
        ) : (
          page
        )}
      </main>
    </>
  );
}
