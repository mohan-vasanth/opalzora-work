import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { setUnauthorizedListener } from '../api/httpApi';
import type { User } from '../api/types';
import { useApi } from './ApiContext';

type AuthState =
  | { status: 'loading'; user: null }
  | { status: 'anonymous'; user: null; error?: unknown }
  | { status: 'authenticated'; user: User };

interface AuthValue {
  state: AuthState;
  login(identifier: string, password: string): Promise<User>;
  logout(): Promise<void>;
  changePassword(currentPassword: string, newPassword: string): Promise<User>;
  completeAccountSetup(username: string, newPassword: string, confirmNewPassword: string): Promise<User>;
}

const AuthContext = createContext<AuthValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const api = useApi();
  const [state, setState] = useState<AuthState>({ status: 'loading', user: null });

  useEffect(() => {
    let alive = true;
    api.me().then(
      (user) => alive && setState(user ? { status: 'authenticated', user } : { status: 'anonymous', user: null }),
      (error) => alive && setState({ status: 'anonymous', user: null, error }),
    );
    // Any API call that comes back 401 (expired or revoked session) signs the user out locally.
    setUnauthorizedListener(() => setState({ status: 'anonymous', user: null }));
    return () => {
      alive = false;
      setUnauthorizedListener(null);
    };
  }, [api]);

  const login = useCallback(
    async (identifier: string, password: string) => {
      const user = await api.login(identifier, password);
      setState({ status: 'authenticated', user });
      return user;
    },
    [api],
  );

  const logout = useCallback(async () => {
    try {
      await api.logout();
    } finally {
      try {
        localStorage.removeItem('opalzora-project');
      } catch {
        /* ignore */
      }
      setState({ status: 'anonymous', user: null });
    }
  }, [api]);

  const changePassword = useCallback(
    async (currentPassword: string, newPassword: string) => {
      const user = await api.changePassword(currentPassword, newPassword);
      setState({ status: 'authenticated', user });
      return user;
    },
    [api],
  );

  const completeAccountSetup = useCallback(
    async (username: string, newPassword: string, confirmNewPassword: string) => {
      const user = await api.completeAccountSetup(username, newPassword, confirmNewPassword);
      setState({ status: 'authenticated', user });
      return user;
    },
    [api],
  );

  const value = useMemo(
    () => ({ state, login, logout, changePassword, completeAccountSetup }),
    [state, login, logout, changePassword, completeAccountSetup],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthValue {
  const v = useContext(AuthContext);
  if (!v) throw new Error('useAuth must be used inside <AuthProvider>');
  return v;
}
