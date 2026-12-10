import { useEffect } from 'react';
import { BrowserRouter, Navigate, Route, Routes, useNavigate } from 'react-router-dom';
import type { LiveViewApi } from './api/types';
import { ACCOUNT_SETUP_PATH } from './app/accountSetup';
import { ApiProvider } from './app/ApiContext';
import { AuthProvider } from './app/AuthContext';
import { IconSprite } from './components/IconSprite';
import { AdminLayout, RequireAdmin } from './admin/AdminLayout';
import { CustomersPage } from './admin/pages/CustomersPage';
import { CustomerDetailPage } from './admin/pages/CustomerDetailPage';
import { DashboardPage } from './admin/pages/DashboardPage';
import { AdminCamerasPage } from './admin/pages/AdminCamerasPage';
import { AdminInspectionsPage } from './admin/pages/AdminInspectionsPage';
import { AdminPhotosPage } from './admin/pages/AdminPhotosPage';
import { AdminReportsPage } from './admin/pages/AdminReportsPage';
import { OnboardingPage } from './admin/pages/OnboardingPage';
import { ProjectDetailPage } from './admin/pages/ProjectDetailPage';
import { ProjectsPage } from './admin/pages/ProjectsPage';
import { CustomerLayout, PlainLayout, RequireAuth } from './layout/Layouts';
import { AccountSetupPage } from './pages/AccountSetupPage';
import { ChangePasswordPage } from './pages/ChangePasswordPage';
import { HomePage } from './pages/HomePage';
import { InspectionsPage } from './pages/InspectionsPage';
import { LivePage } from './pages/LivePage';
import { LoginPage } from './pages/LoginPage';
import { PhotosPage } from './pages/PhotosPage';
import { ReportsPage } from './pages/ReportsPage';

/** Old links from the single-file prototype used #live, #photos… — send them to the new routes. */
function LegacyHashRedirect() {
  const navigate = useNavigate();
  useEffect(() => {
    const map: Record<string, string> = { '#home': '/', '#live': '/live', '#photos': '/photos', '#reports': '/reports', '#inspections': '/inspections' };
    const to = map[window.location.hash];
    if (to) navigate(to, { replace: true });
  }, [navigate]);
  return null;
}

export function AppRoutes() {
  return (
    <Routes>
      <Route element={<PlainLayout />}>
        <Route path="/login" element={<LoginPage />} />
      </Route>
      <Route element={<RequireAuth />}>
        <Route element={<PlainLayout />}>
          <Route path="/account/password" element={<ChangePasswordPage />} />
          <Route path={ACCOUNT_SETUP_PATH} element={<AccountSetupPage />} />
        </Route>
        <Route element={<CustomerLayout />}>
          <Route index element={<HomePage />} />
          <Route path="/live" element={<LivePage />} />
          <Route path="/photos" element={<PhotosPage />} />
          <Route path="/reports" element={<ReportsPage />} />
          <Route path="/inspections" element={<InspectionsPage />} />
        </Route>
        {/* Admin dashboard: guarded here for convenience, and again by the backend on every /api/admin call */}
        <Route element={<RequireAdmin />}>
          <Route element={<AdminLayout />}>
            <Route path="/admin" element={<DashboardPage />} />
            <Route path="/admin/onboarding" element={<OnboardingPage />} />
            <Route path="/admin/onboarding/:customerId" element={<OnboardingPage />} />
            <Route path="/admin/customers" element={<CustomersPage />} />
            <Route path="/admin/customers/:id" element={<CustomerDetailPage />} />
            <Route path="/admin/projects" element={<ProjectsPage />} />
            <Route path="/admin/projects/:id" element={<ProjectDetailPage />} />
            <Route path="/admin/cameras" element={<AdminCamerasPage />} />
            <Route path="/admin/photos" element={<AdminPhotosPage />} />
            <Route path="/admin/reports" element={<AdminReportsPage />} />
            <Route path="/admin/inspections" element={<AdminInspectionsPage />} />
          </Route>
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

export function App({ api }: { api: LiveViewApi }) {
  return (
    <ApiProvider api={api}>
      <AuthProvider>
        <BrowserRouter>
          <IconSprite />
          {import.meta.env.MODE === 'demo' && api.isDemo && (
            <div className="demo-bar" role="note">
              <b>DEMO MODE</b> · Sample data for UI development only — not real customer data. CAM 01 is a test video, not CCTV.
            </div>
          )}
          <LegacyHashRedirect />
          <AppRoutes />
        </BrowserRouter>
      </AuthProvider>
    </ApiProvider>
  );
}
