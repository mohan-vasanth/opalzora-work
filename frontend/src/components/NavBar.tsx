import { useLocation, useNavigate } from 'react-router-dom';
import { Icon, type IconName } from './ui';

export const NAV_ITEMS: { path: string; label: string; icon: IconName }[] = [
  { path: '/', label: 'Home', icon: 'home' },
  { path: '/live', label: 'Live CCTV', icon: 'cctv' },
  { path: '/photos', label: 'Photos', icon: 'camera' },
  { path: '/reports', label: 'Reports', icon: 'report' },
  { path: '/inspections', label: 'Inspections', icon: 'shield' },
];

/** Navy tab bar: sticky under the header on laptops, fixed to the bottom on phones (approved CSS). */
export function NavBar({ phone }: { phone: string }) {
  const { pathname } = useLocation();
  const navigate = useNavigate();
  return (
    <nav className="nav" aria-label="Live View sections">
      <div className="wrap">
        {NAV_ITEMS.map((item) => (
          <button
            key={item.path}
            aria-current={pathname === item.path ? 'page' : undefined}
            onClick={() => {
              navigate(item.path);
              window.scrollTo(0, 0);
            }}
          >
            <Icon name={item.icon} />
            {item.label}
          </button>
        ))}
        <div className="call">
          <Icon name="phone" style={{ fontSize: 18 }} />
          <div>
            <i>DISCUSS YOUR PROJECT</i>
            <b>{phone}</b>
          </div>
        </div>
      </div>
    </nav>
  );
}
