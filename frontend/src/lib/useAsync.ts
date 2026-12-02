import { useCallback, useEffect, useState } from 'react';

export type AsyncState<T> = {
  status: 'loading' | 'success' | 'error';
  data: T | undefined;
  error: unknown;
  reload(): void;
};

/**
 * Runs `fn` whenever `deps` change and tracks loading / success / error.
 * Results from an outdated request are ignored, so fast switching (dates, cameras) never shows stale data.
 */
export function useAsync<T>(
  fn: () => Promise<T>,
  deps: readonly unknown[],
  options: { keepPrevious?: boolean } = {},
): AsyncState<T> {
  const [nonce, setNonce] = useState(0);
  const key = JSON.stringify([deps.map((d) => (typeof d === 'object' ? '' : d)), nonce]);
  const [result, setResult] = useState<{ key: string; data?: T; error?: unknown; failed: boolean } | null>(null);

  useEffect(() => {
    let alive = true;
    fn().then(
      (data) => alive && setResult({ key, data, failed: false }),
      (error) => alive && setResult({ key, error, failed: true }),
    );
    return () => {
      alive = false;
    };
    // `key` captures the primitive deps; `fn` is recreated each render by design.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, ...deps]);

  const reload = useCallback(() => setNonce((n) => n + 1), []);
  const fresh = result !== null && result.key === key;
  // keepPrevious: while a reload with the same inputs runs, keep showing the last data (used for polling).
  const sameInputs = result !== null && result.key.slice(0, result.key.lastIndexOf(',')) === key.slice(0, key.lastIndexOf(','));
  const keep = !fresh && options.keepPrevious && sameInputs && !result.failed;
  return {
    status: fresh ? (result.failed ? 'error' : 'success') : keep ? 'success' : 'loading',
    data: fresh || keep ? result?.data : undefined,
    error: fresh ? result.error : undefined,
    reload,
  };
}
