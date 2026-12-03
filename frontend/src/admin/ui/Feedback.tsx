import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode } from 'react';
import { Icon } from '../../components/ui';
import { Modal } from './Modal';

// ------------------------------------------------------------------ toasts

type ToastKind = 'success' | 'error' | 'info';
interface ToastItem {
  id: number;
  kind: ToastKind;
  text: string;
}
interface ToastApi {
  success(text: string): void;
  error(text: string): void;
  info(text: string): void;
}

const ToastContext = createContext<ToastApi | null>(null);

export function useToast(): ToastApi {
  const v = useContext(ToastContext);
  if (!v) throw new Error('useToast must be used inside <FeedbackProvider>');
  return v;
}

// ------------------------------------------------------------------ confirmation dialogs

export interface ConfirmOptions {
  title: string;
  message: ReactNode;
  confirmLabel: string;
  danger?: boolean;
}
type Confirm = (o: ConfirmOptions) => Promise<boolean>;
const ConfirmContext = createContext<Confirm | null>(null);

export function useConfirm(): Confirm {
  const v = useContext(ConfirmContext);
  if (!v) throw new Error('useConfirm must be used inside <FeedbackProvider>');
  return v;
}

/** Toast notifications and promise-based confirmation dialogs for the whole admin area. */
export function FeedbackProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const seq = useRef(0);
  const [pending, setPending] = useState<{ opts: ConfirmOptions; resolve(v: boolean): void } | null>(null);

  const push = useCallback((kind: ToastKind, text: string) => {
    const id = ++seq.current;
    setToasts((t) => [...t, { id, kind, text }]);
    window.setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), kind === 'error' ? 8000 : 5000);
  }, []);

  const api = useMemo<ToastApi>(
    () => ({ success: (t) => push('success', t), error: (t) => push('error', t), info: (t) => push('info', t) }),
    [push],
  );

  const confirm = useCallback<Confirm>((opts) => new Promise<boolean>((resolve) => setPending({ opts, resolve })), []);

  const answer = (v: boolean) => {
    pending?.resolve(v);
    setPending(null);
  };

  return (
    <ToastContext.Provider value={api}>
      <ConfirmContext.Provider value={confirm}>
        {children}
        <div className="ad-toasts" aria-live="polite" aria-atomic="false">
          {toasts.map((t) => (
            <div key={t.id} className={`ad-toast ${t.kind}`} role={t.kind === 'error' ? 'alert' : 'status'}>
              <Icon name={t.kind === 'error' ? 'x' : 'check'} />
              <span>{t.text}</span>
              <button aria-label="Dismiss" onClick={() => setToasts((all) => all.filter((x) => x.id !== t.id))}>
                <Icon name="x" />
              </button>
            </div>
          ))}
        </div>
        {pending && (
          <Modal
            title={pending.opts.title}
            onClose={() => answer(false)}
            footer={
              <>
                <button className="ad-btn ghost" onClick={() => answer(false)}>
                  Cancel
                </button>
                <button className={pending.opts.danger ? 'ad-btn danger' : 'ad-btn'} data-autofocus onClick={() => answer(true)}>
                  {pending.opts.confirmLabel}
                </button>
              </>
            }
          >
            <div className="ad-confirm">{pending.opts.message}</div>
          </Modal>
        )}
      </ConfirmContext.Provider>
    </ToastContext.Provider>
  );
}
