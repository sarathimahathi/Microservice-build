import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { cn } from '../../utils/cn';

export type ToastTone = 'info' | 'success' | 'warning' | 'danger';

export interface ToastInput {
  tone?: ToastTone;
  title: string;
  message?: string;
  durationMs?: number;
}

interface ToastItem {
  id: string;
  tone: ToastTone;
  title: string;
  message?: string;
  durationMs: number;
}

interface ToastContextValue {
  pushToast: (input: ToastInput) => string;
  dismissToast: (id: string) => void;
}

const ToastContext = createContext<ToastContextValue | null>(null);

const MAX_VISIBLE_TOASTS = 4;

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const timersRef = useRef<Map<string, number>>(new Map());
  const pausedIdsRef = useRef<Set<string>>(new Set());

  const dismissToast = useCallback((id: string) => {
    const existingTimer = timersRef.current.get(id);
    if (existingTimer !== undefined) {
      window.clearTimeout(existingTimer);
      timersRef.current.delete(id);
    }
    pausedIdsRef.current.delete(id);
    setToasts((prev) => prev.filter((item) => item.id !== id));
  }, []);

  const scheduleDismiss = useCallback(
    (id: string, delayMs: number) => {
      if (delayMs <= 0 || pausedIdsRef.current.has(id)) {
        return;
      }
      const prevTimer = timersRef.current.get(id);
      if (prevTimer !== undefined) {
        window.clearTimeout(prevTimer);
      }
      const timerId = window.setTimeout(() => {
        dismissToast(id);
      }, delayMs);
      timersRef.current.set(id, timerId);
    },
    [dismissToast],
  );

  const pushToast = useCallback(
    ({ tone = 'info', title, message, durationMs = 5200 }: ToastInput) => {
      const id =
        typeof globalThis.crypto?.randomUUID === 'function'
          ? globalThis.crypto.randomUUID()
          : `toast-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;

      setToasts((prev) => [...prev.slice(-(MAX_VISIBLE_TOASTS - 1)), { id, tone, title, message, durationMs }]);
      scheduleDismiss(id, durationMs);
      return id;
    },
    [scheduleDismiss],
  );

  useEffect(() => {
    const timers = timersRef.current;
    return () => {
      timers.forEach((timerId) => window.clearTimeout(timerId));
      timers.clear();
    };
  }, []);

  const value = useMemo(
    () => ({
      pushToast,
      dismissToast,
    }),
    [pushToast, dismissToast],
  );

  return (
    <ToastContext.Provider value={value}>
      {children}
      <div
        className="cu-toast-region"
        role="region"
        aria-label="Notifications"
        aria-live="polite"
      >
        {toasts.map((toast) => (
          <div
            key={toast.id}
            role={toast.tone === 'danger' ? 'alert' : 'status'}
            className={cn('cu-toast', `cu-toast-${toast.tone}`)}
            onMouseEnter={() => {
              pausedIdsRef.current.add(toast.id);
              const timer = timersRef.current.get(toast.id);
              if (timer !== undefined) {
                window.clearTimeout(timer);
                timersRef.current.delete(toast.id);
              }
            }}
            onMouseLeave={() => {
              pausedIdsRef.current.delete(toast.id);
              scheduleDismiss(toast.id, toast.durationMs);
            }}
            onFocusCapture={() => {
              pausedIdsRef.current.add(toast.id);
              const timer = timersRef.current.get(toast.id);
              if (timer !== undefined) {
                window.clearTimeout(timer);
                timersRef.current.delete(toast.id);
              }
            }}
            onBlurCapture={() => {
              pausedIdsRef.current.delete(toast.id);
              scheduleDismiss(toast.id, toast.durationMs);
            }}
          >
            <div className="cu-toast-body">
              <strong className="cu-toast-title">{toast.title}</strong>
              {toast.message ? <p className="cu-toast-message">{toast.message}</p> : null}
            </div>
            <button
              type="button"
              className="cu-toast-close"
              aria-label={`Dismiss notification: ${toast.title}`}
              onClick={() => dismissToast(toast.id)}
            >
              &times;
            </button>
          </div>
        ))}
      </div>
    </ToastContext.Provider>
  );
}

export function useToast(): ToastContextValue {
  const ctx = useContext(ToastContext);
  if (!ctx) {
    throw new Error('useToast must be used inside ToastProvider.');
  }
  return ctx;
}
