import { createContext, useCallback, useContext, useRef, useState } from 'react';
import type { ReactNode } from 'react';

export type ToastKind = 'success' | 'error';

interface ToastItem {
  id: number;
  kind: ToastKind;
  text: string;
}

export interface ToastApi {
  success: (text: string) => void;
  error: (text: string) => void;
}

const ToastContext = createContext<ToastApi>({
  success: () => {},
  error: () => {},
});

export function useToast(): ToastApi {
  return useContext(ToastContext);
}

/**
 * App-wide transient result messages. Toasts render fixed at the top
 * outside the document flow, so appearing and dismissing them never
 * rearranges the screen underneath.
 */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const nextId = useRef(1);

  const push = useCallback((kind: ToastKind, text: string) => {
    const trimmed = text.trim();
    if (!trimmed) {
      return;
    }
    const id = nextId.current;
    nextId.current += 1;
    setToasts(prev => [...prev.slice(-2), { id, kind, text: trimmed }]);
    window.setTimeout(() => {
      setToasts(prev => prev.filter(t => t.id !== id));
    }, kind === 'error' ? 6000 : 4000);
  }, []);

  const success = useCallback((text: string) => push('success', text), [push]);
  const error = useCallback((text: string) => push('error', text), [push]);

  const dismiss = useCallback((id: number) => {
    setToasts(prev => prev.filter(t => t.id !== id));
  }, []);

  return (
    <ToastContext.Provider value={{ success, error }}>
      {children}
      <div className="pointer-events-none fixed inset-x-0 top-[max(0.75rem,env(safe-area-inset-top))] z-[60] flex flex-col items-center gap-2 px-3">
        {toasts.map(toast => (
          <button
            key={toast.id}
            type="button"
            role={toast.kind === 'error' ? 'alert' : 'status'}
            aria-live="polite"
            onClick={() => dismiss(toast.id)}
            className={`pointer-events-auto w-full max-w-md border-2 bg-px-bg p-2.5 text-center text-sm shadow-lg ${
              toast.kind === 'error'
                ? 'border-px-err text-px-err'
                : 'border-px-ok text-px-ok'
            }`}
          >
            {toast.text}
          </button>
        ))}
      </div>
    </ToastContext.Provider>
  );
}
