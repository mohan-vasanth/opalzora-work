import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import logo from '../assets/brand/opalzora-logo.png';
import type { User } from '../api/types';
import { Icon } from './ui';

/** Pamphlet header: logo + wordmark, "LIVE VIEW" label, green-accent rule. */
export function Header({ user, onLogout }: { user?: User | null; onLogout?: () => void }) {
  return (
    <header className="top">
      <div className="wrap">
        <div className="brand">
          <img src={logo} alt="Opalzora logo" />
          <div>
            <div className="wm">OPALZORA</div>
            <div className="sub">Infrastructures Private Limited</div>
          </div>
        </div>
        <div className="r">
          <div className="txt">
            <div className="k">LIVE VIEW</div>
            <div className="v">{user ? user.fullName.toUpperCase() : 'CUSTOMER SERVICE'}</div>
          </div>
          {user && onLogout && <AccountMenu user={user} onLogout={onLogout} />}
        </div>
      </div>
      <div className="wrap">
        <div className="rule" />
      </div>
    </header>
  );
}

function AccountMenu({ user, onLogout }: { user: User; onLogout: () => void }) {
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onDoc = (e: MouseEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    document.addEventListener('mousedown', onDoc);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('mousedown', onDoc);
      document.removeEventListener('keydown', onKey);
    };
  }, [open]);

  return (
    <div className="acct" ref={ref}>
      <button aria-label="Account menu" aria-haspopup="menu" aria-expanded={open} onClick={() => setOpen((o) => !o)}>
        <Icon name="user" />
      </button>
      {open && (
        <div className="acct-menu" role="menu">
          <div className="who">
            <b>{user.fullName}</b>
            <span>{user.email}</span>
          </div>
          {user.role === 'ADMIN' && (
            <Link role="menuitem" to="/admin" onClick={() => setOpen(false)}>
              <Icon name="building" /> Admin dashboard
            </Link>
          )}
          <Link role="menuitem" to="/account/password" onClick={() => setOpen(false)}>
            <Icon name="shield" /> Change password
          </Link>
          <button
            role="menuitem"
            onClick={() => {
              setOpen(false);
              onLogout();
            }}
          >
            <Icon name="arrow" /> Sign out
          </button>
        </div>
      )}
    </div>
  );
}
