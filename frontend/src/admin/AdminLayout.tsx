import { useEffect, useState } from 'react';
import { Link, NavLink, Navigate, Outlet, useLocation, useNavigate } from 'react-router-dom';
import logo from '../assets/brand/opalzora-logo.png';
import { useAuth } from '../app/AuthContext';
import { Icon, PageLoading, type IconName } from '../components/ui';
import { FeedbackProvider } from './ui/Feedback';

/**
 * Route guard for the dashboard. This is a convenience only: every /api/admin/** call is authorised again by the
 * backend from the database role, so a customer who reached these screens could still not read or change anything.
 */
export function RequireAdmin() {
  const { state } = useAuth();
  if (state.status === 'loading') return <PageLoading />;
  if (state.status !== 'authenticated') return <Navigate to="/login" replace />;
  if (state.user.role !== 'ADMIN') return <Navigate to="/" replace />;
  return <Outlet />;
}

const NAV: { to: string; label: string; icon: IconName; end?: boolean }[] = [
  { to: '/admin', label: 'Dashboard', icon: 'home', end: true },
  { to: '/admin/onboarding', label: 'Guided setup', icon: 'check' },
  { to: '/admin/customers', label: 'Customers', icon: 'users' },
  { to: '/admin/projects', label: 'Projects', icon: 'building' },
  { to: '/admin/cameras', label: 'Cameras', icon: 'cctv' },
  { to: '/admin/photos', label: 'Photos', icon: 'camera' },
  { to: '/admin/reports', label: 'Reports', icon: 'report' },
  { to: '/admin/inspections', label: 'Inspections', icon: 'shield' },
];

export function AdminLayout() {
  const { state, logout } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [open, setOpen] = useState(false);
  const user = state.status === 'authenticated' ? state.user : null;

  // close the drawer after navigating, and with Escape
  useEffect(() => {
    const t = window.setTimeout(() => setOpen(false), 0);
    return () => window.clearTimeout(t);
  }, [location.pathname]);
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [open]);

  const signOut = () => {
    void logout().then(() => navigate('/login', { replace: true }));
  };

  return (
    <FeedbackProvider>
      <div className="ad-shell">
        <div className="ad-top">
          <button aria-label="Open menu" aria-expanded={open} aria-controls="ad-side" onClick={() => setOpen(true)}>
            ☰
          </button>
          <b>OPALZORA ADMIN</b>
          <span style={{ width: 44 }} />
        </div>
        <aside id="ad-side" className={open ? 'ad-side open' : 'ad-side'} aria-label="Admin navigation">
          <div className="ad-brand">
            <img src={logo} alt="" />
            <div>
              <b>OPALZORA</b>
              <span>ADMIN DASHBOARD</span>
            </div>
          </div>
          <nav className="ad-nav" aria-label="Admin sections">
            {NAV.map((n) => (
              <NavLink key={n.to} to={n.to} end={n.end}>
                <Icon name={n.icon} />
                {n.label}
              </NavLink>
            ))}
          </nav>
          <div className="ad-side-foot">
            {user && (
              <div className="me">
                <b>{user.fullName}</b>
                {user.email}
              </div>
            )}
            <Link to="/">
              <Icon name="eye" /> Customer view
            </Link>
            <Link to="/account/password">
              <Icon name="user" /> Account / password
            </Link>
            <button onClick={signOut}>
              <Icon name="arrow" /> Sign out
            </button>
          </div>
        </aside>
        <main className="ad-main" onClick={() => open && setOpen(false)}>
          <div className="ad-content">
            <Outlet />
          </div>
        </main>
      </div>
    </FeedbackProvider>
  );
}

export function PageHeader({ title, lead, crumb, actions }: { title: string; lead?: string; crumb?: React.ReactNode; actions?: React.ReactNode }) {
  const navigate = useNavigate();
  const location = useLocation();
  const showBack = location.pathname !== '/admin';
  return (
    <div className="ad-page-h">
      <div>
        {showBack && (
          <button type="button" className="ad-back" onClick={() => navigate(-1)}>
            <Icon name="left" /> Back
          </button>
        )}
        {crumb && <div className="ad-crumb">{crumb}</div>}
        <h1>{title}</h1>
        {lead && <p>{lead}</p>}
      </div>
      {actions && <div className="ad-actions">{actions}</div>}
    </div>
  );
}
