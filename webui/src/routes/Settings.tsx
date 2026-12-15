import { Check, FolderOpen } from 'lucide-react';
import { Suspense, lazy, useEffect, useRef, useState } from 'react';
import { AppUpdatePanel } from '../components/AppUpdatePanel';
import { NativeBridge } from '../services/nativeBridge';
import { useLibrary, useSession, useSettings } from '../store/appStore';
import { formatFileSize } from '../utils/format';
import { friendlyFolderDetail, friendlyFolderName } from '../utils/folder';

const CookieModal = lazy(() =>
  import('../components/CookieModal').then(m => ({ default: m.CookieModal }))
);

export function SettingsRoute() {
  const { state, actions } = useSettings();
  const { settings, isLoading, error } = state;
  const { state: session, actions: sessionActions } = useSession();
  const { actions: libraryActions } = useLibrary();

  const [folder, setFolder] = useState('');
  const [isSaving, setIsSaving] = useState(false);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [savedTick, setSavedTick] = useState(false);
  const [pendingFolder, setPendingFolder] = useState<string | null>(null);
  const [canTypePath] = useState(
    () =>
      typeof window !== 'undefined' && !window.ytmcNative && !window.desktop
  );
  const [isCookieModalOpen, setIsCookieModalOpen] = useState(false);
  const errorRef = useRef<HTMLDivElement | null>(null);

  const [prevSettings, setPrevSettings] = useState(settings);
  useEffect(() => {
    if (settings !== prevSettings) {
      setPrevSettings(settings);
      setFolder(settings?.downloadsDir ?? '');
    }
  }, [settings, prevSettings]);

  const pickFolder = async () => {
    setSaveError(null);
    if (window.desktop?.pickFolder) {
      const picked = await window.desktop.pickFolder();
      if (picked) setPendingFolder(picked);
      return;
    }
    if (NativeBridge.pickDirectory()) {
      window.__ytmcPickedDirectory = uri => setPendingFolder(uri);
      return;
    }
    const input = window.prompt('Library folder (absolute path):', folder);
    if (input !== null) setFolder(input);
  };

  const handleSave = async () => {
    const trimmedFolder = (pendingFolder ?? folder).trim();
    if (!trimmedFolder) {
      setSaveError('Library folder is required. Pick a folder first.');
      return;
    }
    if (!/^(?:[a-zA-Z]:\\|\\\\|\/|content:\/\/)/.test(trimmedFolder)) {
      setSaveError('Library folder must be an absolute path or a picked folder.');
      return;
    }
    setIsSaving(true);
    setSaveError(null);
    setSavedTick(false);
    try {
      await actions.save({ downloadsDir: trimmedFolder });
      await libraryActions.refresh();
      setPendingFolder(null);
      setSavedTick(true);
    } catch (err) {
      setSaveError(err instanceof Error ? err.message : 'Could not save settings.');
      requestAnimationFrame(() => errorRef.current?.focus());
    } finally {
      setIsSaving(false);
    }
  };

  const handleReset = async () => {
    setIsSaving(true);
    setSaveError(null);
    try {
      await actions.reset();
      await libraryActions.refresh();
      setPendingFolder(null);
    } catch (err) {
      setSaveError(err instanceof Error ? err.message : 'Could not reset settings.');
    } finally {
      setIsSaving(false);
    }
  };

  if (isLoading && !settings) {
    return (
      <section className="px-panel p-2" aria-label="Settings">
        <p className="text-sm text-px-dim">Loading settings…</p>
      </section>
    );
  }

  if (error && !settings) {
    return (
      <section className="px-panel border-px-err p-2" role="alert" aria-label="Settings">
        <p className="text-sm font-semibold">Settings did not load</p>
        <p className="mt-1 text-sm text-px-dim">{error}</p>
      </section>
    );
  }

  return (
    <div className="space-y-2">
      <section className="px-panel space-y-2 p-2" aria-label="Library folder">
        <h2 className="font-display text-[11px]">LIBRARY FOLDER</h2>
        <p className="text-sm text-px-dim">
          Finished tracks save straight to the active folder. On this phone you pick
          the folder, there is nothing to type.
        </p>

        <div className="flex items-center gap-2.5 border-2 border-px-line bg-px-panel-2 p-2.5">
          <span className="flex h-11 w-11 shrink-0 items-center justify-center border-2 border-px-line bg-px-bg text-px-acc">
            <FolderOpen className="h-5 w-5" aria-hidden="true" />
          </span>
          <div className="min-w-0 flex-1">
            <p className="truncate text-sm font-semibold">
              {friendlyFolderName(settings?.downloadsDir)}
            </p>
            <p className="px-tabular truncate text-xs text-px-dim">
              {friendlyFolderDetail(settings?.downloadsDir)}
              {typeof settings?.folderFileCount === 'number'
                ? ` • ${settings.folderFileCount} files`
                : ''}
              {typeof settings?.folderSizeBytes === 'number'
                ? ` • ${formatFileSize(settings.folderSizeBytes)}`
                : ''}
            </p>
          </div>
          <span className="flex shrink-0 items-center gap-1.5 text-[11px] font-bold text-px-ok">
            <span className="h-2 w-2 rounded-full bg-px-ok" aria-hidden="true" />
            Active
          </span>
        </div>

        {pendingFolder && pendingFolder !== settings?.downloadsDir && (
          <div className="space-y-2 border-2 border-px-warn bg-px-bg p-2.5">
            <p className="text-sm">
              <span className="font-semibold">New folder picked:</span>{' '}
              {friendlyFolderName(pendingFolder)}
            </p>
            <p className="text-xs text-px-dim">
              Not active yet. Saving makes it the folder finished tracks go to.
              Files already finished stay where they are.
            </p>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                className="px-btn px-btn-primary text-sm"
                disabled={isSaving}
                onClick={() => void handleSave()}
              >
                <Check className="h-4 w-4" aria-hidden="true" />
                {isSaving ? 'Saving…' : 'Save as Active Folder'}
              </button>
              <button
                type="button"
                className="px-btn text-sm"
                disabled={isSaving}
                onClick={() => setPendingFolder(null)}
              >
                Cancel
              </button>
            </div>
          </div>
        )}

        {canTypePath && (
          <div>
            <label htmlFor="settings-folder" className="mb-1 block text-xs text-px-dim">
              Folder path (browser fallback, no native picker on this device)
            </label>
            <div className="flex flex-col gap-2 sm:flex-row">
              <input
                id="settings-folder"
                name="library-folder"
                type="text"
                autoComplete="off"
                spellCheck={false}
                value={folder}
                onChange={e => setFolder(e.target.value)}
                placeholder="Absolute path…"
                className="px-input min-w-0 flex-1 text-sm"
              />
              <button type="button" className="px-btn text-sm" onClick={() => void pickFolder()}>
                Browse…
              </button>
            </div>
          </div>
        )}

        {saveError && (
          <div
            ref={errorRef}
            tabIndex={-1}
            role="alert"
            className="border-2 border-px-err p-2 text-sm"
          >
            <span className="font-semibold">Could not save: </span>
            <span className="text-px-dim">{saveError}</span>
          </div>
        )}
        {savedTick && !saveError && (
          <p role="status" className="text-sm text-px-ok">
            Library folder saved.
          </p>
        )}

        <div className="flex flex-col gap-2 sm:flex-row">
          <button
            type="button"
            className="px-btn px-btn-primary text-sm"
            disabled={isSaving}
            onClick={() => void pickFolder()}
          >
            <FolderOpen className="h-4 w-4" aria-hidden="true" />
            Choose Folder on This Phone
          </button>
          {settings?.isCustom !== false && (
            <button
              type="button"
              className="px-btn text-sm"
              disabled={isSaving}
              onClick={() => void handleReset()}
            >
              Reset to App Folder
            </button>
          )}
          {canTypePath && !pendingFolder && (
            <button
              type="button"
              className="px-btn text-sm"
              disabled={isSaving}
              onClick={() => void handleSave()}
            >
              Save Typed Path
            </button>
          )}
        </div>
      </section>

      <section className="px-panel space-y-2 p-2" aria-label="YouTube session">
        <h2 className="font-display text-[11px]">YOUTUBE SESSION</h2>
        <p className="text-sm text-px-dim" aria-live="polite">
          {session.status.configured
            ? 'Session cookies are set. Age-restricted and protected tracks work.'
            : 'No session set. Some tracks may ask for verification.'}
        </p>
        <button type="button" className="px-btn text-sm" onClick={() => setIsCookieModalOpen(true)}>
          Manage Session Cookies
        </button>
      </section>

      <AppUpdatePanel />

      {isCookieModalOpen && (
        <Suspense fallback={null}>
          <CookieModal
            isOpen={isCookieModalOpen}
            onClose={() => {
              setIsCookieModalOpen(false);
            }}
            status={session.status}
            onStatusUpdated={next => sessionActions.update(next)}
          />
        </Suspense>
      )}
    </div>
  );
}
