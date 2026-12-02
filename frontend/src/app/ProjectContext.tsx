import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';
import type { ProjectListItem } from '../api/types';
import { useAsync, type AsyncState } from '../lib/useAsync';
import { useApi } from './ApiContext';

const STORAGE_KEY = 'opalzora-project';

interface ProjectValue {
  projects: AsyncState<ProjectListItem[]>;
  current: ProjectListItem | null;
  select(id: string): void;
}

const ProjectContext = createContext<ProjectValue | null>(null);

function readStored(): string | null {
  try {
    return localStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
}

export function ProjectProvider({ children }: { children: ReactNode }) {
  const api = useApi();
  const projects = useAsync(() => api.listProjects(), [api]);
  const [chosen, setChosen] = useState<string | null>(readStored);

  // The stored id is only a preference; it is honoured only if it is in the list the backend returned.
  const list = projects.data ?? [];
  const current = list.find((p) => p.id === chosen) ?? list[0] ?? null;

  const select = useCallback((id: string) => {
    setChosen(id);
    try {
      localStorage.setItem(STORAGE_KEY, id);
    } catch {
      /* ignore */
    }
  }, []);

  const value = useMemo(() => ({ projects, current, select }), [projects, current, select]);
  return <ProjectContext.Provider value={value}>{children}</ProjectContext.Provider>;
}

export function useProjects(): ProjectValue {
  const v = useContext(ProjectContext);
  if (!v) throw new Error('useProjects must be used inside <ProjectProvider>');
  return v;
}

/** The selected project; only call inside screens rendered after the layout confirmed one exists. */
export function useCurrentProject(): ProjectListItem {
  const { current } = useProjects();
  if (!current) throw new Error('No project selected');
  return current;
}
