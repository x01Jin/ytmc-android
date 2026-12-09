import { useEffect, useState } from 'react';
import { ApiClient } from '../services/apiClient';
import type { AppUpdateStatus } from '../services/apiClient';

type NativeWithExternal = {
  ytmcNative?: { openExternalUrl?: (url: string) => boolean };
};

export function AppUpdatePanel() {
  const [status, setStatus] = useState<AppUpdateStatus | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    ApiClient.getAppUpdateStatus()
      .then(next => {
        if (!cancelled) {
          setStatus(next);
        }
      })
      .catch(err => {
        if (!cancelled) {
          setLoadError(err instanceof Error ? err.message : 'Could not read update status.');
        }
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const handleCheck = async () => {
    setBusy(true);
    setNotice(null);
    setLoadError(null);
    try {
      setStatus(await ApiClient.checkAppUpdate());
    } catch (err) {
      setLoadError(err instanceof Error ? err.message : 'Could not check for updates.');
    } finally {
      setBusy(false);
    }
  };

  const handleDownload = async () => {
    setBusy(true);
    setNotice(null);
    setLoadError(null);
    try {
      await ApiClient.downloadAppUpdate();
      setNotice(
        'Downloading in the background. When the system notification says the download is complete, tap it to install the update.'
      );
    } catch (err) {
      setLoadError(err instanceof Error ? err.message : 'Could not start the update download.');
    } finally {
      setBusy(false);
    }
  };

  const handleOpenRelease = () => {
    const url = status?.releaseUrl;
    if (!url) {
      return;
    }
    const nativeOpen = (window as unknown as NativeWithExternal).ytmcNative?.openExternalUrl;
    if (nativeOpen && nativeOpen(url)) {
      return;
    }
    window.open(url, '_blank', 'noopener,noreferrer');
  };

  return (
    <section className="px-panel space-y-2 p-2" aria-label="App updates">
      <h2 className="font-display text-[11px]">APP UPDATES</h2>
      {status ? (
        <div className="space-y-1 text-sm">
          <p className="text-px-dim">
            Installed version <span className="px-tabular text-px-text">{status.currentVersion}</span>
          </p>
          {status.latestVersion && (
            <p className={status.updateAvailable ? 'text-px-acc' : 'text-px-ok'} aria-live="polite">
              {status.updateAvailable
                ? `Version ${status.latestVersion} is available.`
                : `Up to date (latest ${status.latestVersion}).`}
            </p>
          )}
          {status.lastCheckedAt > 0 && (
            <p className="text-xs text-px-dim">
              Last checked {new Date(status.lastCheckedAt).toLocaleString()}. The app also checks
              once a day on launch and notifies you when an update exists.
            </p>
          )}
          {status.error && <p className="text-sm text-px-err">{status.error}</p>}
        </div>
      ) : (
        <p className="text-sm text-px-dim" aria-live="polite">
          {loadError ? 'Update status unavailable.' : 'Loading update status…'}
        </p>
      )}

      {loadError && (
        <p role="alert" className="border-2 border-px-err bg-px-bg p-2.5 text-sm text-px-err">
          {loadError}
        </p>
      )}
      {notice && (
        <p role="status" className="border-2 border-px-ok bg-px-bg p-2.5 text-sm text-px-ok">
          {notice}
        </p>
      )}

      <div className="flex flex-wrap gap-2">
        <button
          type="button"
          className="px-btn text-sm"
          disabled={busy}
          onClick={() => void handleCheck()}
        >
          {busy ? 'Checking…' : 'Check for Updates'}
        </button>
        <button
          type="button"
          className="px-btn px-btn-primary text-sm"
          disabled={busy || !status?.updateAvailable}
          onClick={() => void handleDownload()}
        >
          Download Update
        </button>
        {status?.releaseUrl && (
          <button type="button" className="px-btn text-sm" onClick={handleOpenRelease}>
            View Release
          </button>
        )}
      </div>
    </section>
  );
}
