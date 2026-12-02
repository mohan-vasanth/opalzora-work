import { createContext, useContext, type ReactNode } from 'react';
import type { LiveViewApi } from '../api/types';

const ApiContext = createContext<LiveViewApi | null>(null);

export function ApiProvider({ api, children }: { api: LiveViewApi; children: ReactNode }) {
  return <ApiContext.Provider value={api}>{children}</ApiContext.Provider>;
}

export function useApi(): LiveViewApi {
  const api = useContext(ApiContext);
  if (!api) throw new Error('useApi must be used inside <ApiProvider>');
  return api;
}
