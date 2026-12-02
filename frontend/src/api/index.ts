import { httpApi } from './httpApi';
import type { LiveViewApi } from './types';

/**
 * Chooses the data source once at start-up.
 * `import.meta.env.MODE` is replaced at build time, so in a production build the demo branch is
 * dead code and the demo module (data + sample photos) is not bundled at all.
 */
export async function loadApi(): Promise<LiveViewApi> {
  if (import.meta.env.MODE === 'demo') {
    const { demoApi } = await import('../demo/demoApi');
    return demoApi;
  }
  return httpApi;
}

export type * from './types';
