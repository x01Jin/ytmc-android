import { ArrowLeft, Scissors, Settings2, Tag } from 'lucide-react';
import { TrackArtwork } from '../TrackArtwork';
import { formatFileSize } from '../../utils/format';
import React, { createContext, use, useCallback, useId, useRef, useState } from 'react';
import type { ConversionJob, LibraryRecord } from '../../types';
import { AdvancedPane } from './AdvancedPane';
import { TagPane } from './TagPane';
import { TrimPane } from './TrimPane';

export type EditTabId = 'trim' | 'tags' | 'advanced';

const TABS: { id: EditTabId; label: string; icon: typeof Scissors }[] = [
  { id: 'trim', label: 'Trimmer', icon: Scissors },
  { id: 'tags', label: 'Tagger', icon: Tag },
  { id: 'advanced', label: 'Advanced', icon: Settings2 },
];

interface EditPanelContextValue {
  record: LibraryRecord;
  tab: EditTabId;
  baseId: string;
  onEdited: (job?: ConversionJob) => Promise<void>;
}

const EditPanelContext = createContext<EditPanelContextValue | null>(null);

export function useEditPanel(): EditPanelContextValue {
  const ctx = use(EditPanelContext);
  if (!ctx) throw new Error('Edit panel parts must render inside <LibraryEditPanel>');
  return ctx;
}

interface LibraryEditPanelProps {
  record: LibraryRecord;
  initialTab?: EditTabId;
  onEdited: (job?: ConversionJob) => Promise<void>;
  onClose?: () => void;
}

function EditTabs({
  tab,
  onTabChange,
  baseId,
}: {
  tab: EditTabId;
  onTabChange: (t: EditTabId) => void;
  baseId: string;
}) {
  const tabRefs = useRef<(HTMLButtonElement | null)[]>([]);

  const focusTab = useCallback(
    (index: number) => {
      const next = (index + TABS.length) % TABS.length;
      tabRefs.current[next]?.focus();
      onTabChange(TABS[next].id);
    },
    [onTabChange]
  );

  const handleKeyDown = (e: React.KeyboardEvent, index: number) => {
    if (e.key === 'ArrowRight' || e.key === 'ArrowDown') {
      e.preventDefault();
      focusTab(index + 1);
    } else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') {
      e.preventDefault();
      focusTab(index - 1);
    } else if (e.key === 'Home') {
      e.preventDefault();
      focusTab(0);
    } else if (e.key === 'End') {
      e.preventDefault();
      focusTab(TABS.length - 1);
    }
  };

  return (
    <div
      role="tablist"
      aria-label={`Edit ${tab}`}
      className="flex gap-1 border-b-2 border-px-line pb-2"
    >
      {TABS.map((t, i) => {
        const selected = t.id === tab;
        const Icon = t.icon;
        return (
          <button
            key={t.id}
            ref={el => {
              tabRefs.current[i] = el;
            }}
            type="button"
            role="tab"
            id={`${baseId}-tab-${t.id}`}
            aria-selected={selected}
            aria-controls={`${baseId}-panel-${t.id}`}
            tabIndex={selected ? 0 : -1}
            onClick={() => onTabChange(t.id)}
            onKeyDown={e => handleKeyDown(e, i)}
            className={`px-btn flex flex-1 items-center justify-center gap-1 !border-0 !py-1.5 text-xs sm:flex-none sm:gap-1.5 ${
              selected ? '!bg-px-acc !text-[#0b0b12]' : ''
            }`}
          >
            <Icon className="h-3.5 w-3.5" aria-hidden="true" />
            <span>{t.label}</span>
          </button>
        );
      })}
    </div>
  );
}

export function LibraryEditPanel({
  record,
  initialTab = 'trim',
  onEdited,
  onClose,
}: LibraryEditPanelProps) {
  const [tab, setTab] = useState<EditTabId>(initialTab);
  const baseId = useId().replace(/[^a-zA-Z0-9]/g, '');

  return (
    <EditPanelContext value={{ record, tab, baseId, onEdited }}>
      <div className="min-w-0 border-t-2 border-px-line bg-px-bg">
        <div className="sticky top-0 z-10 space-y-2 bg-px-bg p-2.5 pb-2 pt-[max(0.85rem,env(safe-area-inset-top))] sm:p-2 sm:pt-2">
        <div className="flex items-center gap-2.5">
          {onClose && (
            <button
              type="button"
              onClick={onClose}
              aria-label="Back to library"
              className="px-btn flex h-9 shrink-0 items-center gap-1 !px-2.5 text-xs sm:hidden"
            >
              <ArrowLeft className="h-4 w-4" aria-hidden="true" />
              <span>Library</span>
            </button>
          )}
          <TrackArtwork
            src={record.thumbnail}
            className="h-10 w-10 shrink-0 border-2 border-px-line bg-px-bg object-cover"
          />
          <div className="min-w-0 flex-1">
            <p className="line-clamp-1 break-words text-sm font-semibold leading-snug">
              {record.title}
            </p>
            <p className="px-tabular mt-0.5 truncate text-xs text-px-dim">
              {record.author} • {record.format.toUpperCase()} •{' '}
              {formatFileSize(record.fileSizeBytes)}
            </p>
          </div>
        </div>
        <EditTabs tab={tab} onTabChange={setTab} baseId={baseId} />
        </div>
        <div className="space-y-2 px-2.5 pb-2.5 pt-1 sm:px-2 sm:pb-2">
          <div
            role="tabpanel"
            id={`${baseId}-panel-trim`}
            aria-labelledby={`${baseId}-tab-trim`}
            hidden={tab !== 'trim'}
          >
            <TrimPane />
          </div>
          <div
            role="tabpanel"
            id={`${baseId}-panel-tags`}
            aria-labelledby={`${baseId}-tab-tags`}
            hidden={tab !== 'tags'}
          >
            <TagPane />
          </div>
          <div
            role="tabpanel"
            id={`${baseId}-panel-advanced`}
            aria-labelledby={`${baseId}-tab-advanced`}
            hidden={tab !== 'advanced'}
          >
            <AdvancedPane />
          </div>
        </div>
      </div>
    </EditPanelContext>
  );
}
