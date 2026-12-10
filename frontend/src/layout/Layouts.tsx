import { Navigate, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { pendingAccountPath } from '../app/accountSetup';
import { useAuth } from '../app/AuthContext';
import { ProjectProvider, useProjects } from '../app/ProjectContext';
import { Header } from '../components/Header';
import { NavBar } from '../components/NavBar';
import { EmptyState, ErrorState, PageLoading } from '../components/ui';
import { COMPANY } from '../config';

/** Requires a signed-in user and directs pending accounts to the appropriate setup screen. */
export function RequireAuth() {
  const { state } = useAuth();
  const location = useLocation();
  if (state.status === 'loading') return <PageLoading />;
  if (state.status === 'anonymous') return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  const pendingPath = pendingAccountPath(state.user);
  if (pendingPath && location.pathname !== pendingPath) {
    return <Navigate to={pendingPath} replace />;
  }
  return <Outlet />;
}

function useSignOut() {
  const { logout } = useAuth();
  const navigate = useNavigate();
  return () => {
    void logout().then(() => navigate('/login', { replace: true }));
  };
}

/** Header only (sign-in, password screens). */
export function PlainLayout() {
  const { state } = useAuth();
  const signOut = useSignOut();
  return (
    <>
      <Header user={state.status === 'authenticated' ? state.user : null} onLogout={signOut} />
      <main>
        <Outlet />
      </main>
    </>
  );
}

/** Customer portal shell: header, navy tab bar, project switcher (only when needed), screen. */
export function CustomerLayout() {
  return (
    <ProjectProvider>
      <CustomerShell />
    </ProjectProvider>
  );
}

function CustomerShell() {
  const { state } = useAuth();
  const { projects, current, select } = useProjects();
  const signOut = useSignOut();
  const user = state.status === 'authenticated' ? state.user : null;
  const list = projects.data ?? [];

  let body: React.ReactNode;
  if (projects.status === 'loading') body = <PageLoading />;
  else if (projects.status === 'error') body = <section className="wrap"><ErrorState error={projects.error} onRetry={projects.reload} /></section>;
  else if (!current)
    body = (
      <section className="wrap" data-view="none">
        <EmptyState icon="building" title="No project is linked to your account yet">
          Once Opalzora links your home’s construction project, its live view, photos, reports and inspections will
          appear here. For help, call {COMPANY.phone}.
        </EmptyState>
      </section>
    );
  else body = <Outlet />;

  return (
    <>
      <Header user={user} onLogout={signOut} />
      <NavBar phone={COMPANY.phone} />
      {list.length > 1 && current && (
        <div className="projbar">
          <div className="wrap">
            <label htmlFor="project-switch">Project</label>
            <select id="project-switch" value={current.id} onChange={(e) => select(e.target.value)}>
              {list.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.projectName} — {p.projectLocation}
                </option>
              ))}
            </select>
          </div>
        </div>
      )}
      <main>{body}</main>
    </>
  );
}
