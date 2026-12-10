import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppRoutes } from '../App';
import type { LiveViewApi, Role, User } from '../api/types';
import { AdminApiProvider, type AdminApi } from '../admin/adminApi';
import { ApiProvider } from '../app/ApiContext';
import { AuthProvider } from '../app/AuthContext';
import { IconSprite } from '../components/IconSprite';
import { demoApi } from '../demo/demoApi';

export const userOf = (role: Role, over: Partial<User> = {}): User => ({
  id: role === 'ADMIN' ? 'u-admin' : 'u-cust', fullName: role === 'ADMIN' ? 'Opalzora Admin' : 'Customer One',
  email: role === 'ADMIN' ? 'admin@opalzora.test' : 'customer@opalzora.test', username: null, role,
  mustChangePassword: false, mustCompleteAccountSetup: false, ...over,
});

/** A customer-facing API whose only signed-in user is `user` (or nobody). */
export function sessionApi(user: User | null): LiveViewApi {
  return { ...demoApi, me: async () => user, listProjects: async () => [], logout: async () => undefined };
}

/** Renders the full route tree at `path` with a chosen signed-in user and a fake admin API. */
export function renderAdminAt(path: string, user: User | null, admin: AdminApi) {
  return render(
    <ApiProvider api={sessionApi(user)}>
      <AuthProvider>
        <AdminApiProvider value={admin}>
          <MemoryRouter initialEntries={[path]}>
            <IconSprite />
            <AppRoutes />
          </MemoryRouter>
        </AdminApiProvider>
      </AuthProvider>
    </ApiProvider>,
  );
}
