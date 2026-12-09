import { ArrowRight, Clipboard, Loader2, X } from 'lucide-react';
import { NativeBridge } from '../services/nativeBridge';
import React, { useState } from 'react';

interface UrlInputProps {
  value: string;
  onChange: (val: string) => void;
  onSubmit: () => void;
  isLoading: boolean;
}

export const UrlInput: React.FC<UrlInputProps> = ({ value, onChange, onSubmit, isLoading }) => {
  const [copiedNotification, setCopiedNotification] = useState(false);
  const trimmed = value.trim();
  const isPlausible =
    /^[a-zA-Z0-9_-]{11}$/.test(trimmed) ||
    /(?:youtube\.com\/(?:watch|embed|shorts|live)|youtu\.be\/)/i.test(trimmed);

  const handlePaste = async () => {
    let text: string | null = NativeBridge.pasteText();
    if (!text) {
      try {
        text = await navigator.clipboard.readText();
      } catch {}
    }
    if (text) {
      onChange(text);
      setCopiedNotification(true);
      setTimeout(() => setCopiedNotification(false), 2000);
    }
  };

  const handleKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter' && trimmed && isPlausible && !isLoading) {
      onSubmit();
    }
  };

  return (
    <section id="url-input-section" className="w-full space-y-2" aria-label="Video source">
      <div className="px-panel-raised flex flex-col gap-2 p-2 focus-within:border-px-acc sm:flex-row sm:items-center sm:gap-0 sm:p-0">
        <label htmlFor="youtube-url-input" className="sr-only">
          YouTube link or video ID
        </label>
        <div className="flex min-w-0 flex-1 items-center">
        <input
          id="youtube-url-input"
          name="youtube-url"
          type="url"
          autoComplete="off"
          spellCheck={false}
          value={value}
          onChange={e => onChange(e.target.value)}
          onKeyDown={handleKeyDown}
          placeholder="Paste YouTube link or video ID…"
          disabled={isLoading}
          className="w-full min-w-0 flex-1 bg-transparent px-3 py-3 text-base text-px-text placeholder:text-px-dim focus:outline-none sm:text-sm"
        />
        {value && (
          <button
            id="clear-url-btn"
            type="button"
            onClick={() => onChange('')}
            aria-label="Clear input"
            title="Clear input"
            className="px-btn min-h-11 min-w-11 shrink-0 !border-0 !p-2.5 sm:min-h-0 sm:min-w-0 sm:!p-1.5"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        )}
        </div>

        <div className="flex shrink-0 items-center gap-1.5 max-sm:w-full sm:pr-2">
          <button
            id="paste-clipboard-btn"
            type="button"
            onClick={handlePaste}
            title="Paste from clipboard"
            className="px-btn inline-flex min-h-11 flex-1 items-center justify-center gap-1 !py-1.5 text-xs sm:min-h-0 sm:flex-none"
          >
            <Clipboard className="h-3.5 w-3.5" aria-hidden="true" />
            <span aria-live="polite">{copiedNotification ? 'Pasted!' : 'Paste'}</span>
          </button>

          <button
            id="submit-url-btn"
            type="button"
            onClick={onSubmit}
            disabled={!trimmed || !isPlausible || isLoading}
            className="px-btn px-btn-primary inline-flex min-h-11 flex-1 items-center justify-center gap-1.5 !py-2 text-xs sm:min-h-0 sm:flex-none md:text-sm"
          >
            {isLoading ? (
              <>
                <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
                <span className="hidden sm:inline">Loading…</span>
              </>
            ) : (
              <>
                <span>Inspect</span>
                <ArrowRight className="h-4 w-4" aria-hidden="true" />
              </>
            )}
          </button>
        </div>
      </div>
    </section>
  );
};
