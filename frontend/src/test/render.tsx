import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppRoutes } from '../App';
import type { LiveViewApi } from '../api/types';
import { ApiProvider } from '../app/ApiContext';
import { AuthProvider } from '../app/AuthContext';
import { IconSprite } from '../components/IconSprite';
import { DEMO_PASSWORD, demoApi } from '../demo/demoApi';

/** Renders the full route tree at `path` with the given data source (demo fixture by default). */
export function renderAt(path: string, api: LiveViewApi = demoApi) {
  return render(
    <ApiProvider api={api}>
      <AuthProvider>
        <MemoryRouter initialEntries={[path]}>
          <IconSprite />
          <AppRoutes />
        </MemoryRouter>
      </AuthProvider>
    </ApiProvider>,
  );
}

export async function signIn(email = 'demo@opalzora.test') {
  await demoApi.login(email, DEMO_PASSWORD);
}

export async function signOut() {
  await demoApi.logout();
}
