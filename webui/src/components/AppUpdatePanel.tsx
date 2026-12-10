import { useEffect, useRef, useState } from 'react';
import { ApiClient } from '../services/apiClient';
import type { AppUpdateStatus } from '../services/apiClient';
import { NativeBridge } from '../services/nativeBridge';
import { useToast } from './Toast';
import { formatFileSize } from '../utils/format';

const ACTIVE_STATES = new Set(['downloading', 'verifying', 'installing']);

export function AppUpdatePanel() {
  const [status, setStatus] = useState<AppUpdateStatus | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const toast = useToast();
  const [busy, setBusy] = useState(false);
  const pollRef = useRef<number | null>(null);

  const refresh = async () => {
    try {
      const next = await ApiClient.getAppUpdateStatus();
      setStatus(next);
      setLoadError(null);
      return next;
    } catch (err) {
      const message =
        err instanceof Error ? err.message : 'Could not read update status.';
      setLoadError(message);
      toast.error(message);
      return null;
    }
  };

  useEffect(() => {
    void refresh();
  }, []);

  useEffect(() => {
    const active =
      status !== null &&
      (ACTIVE_STATES.has(status.downloadState) ||
        (status.downloadState === 'downloaded' && !status.canRequestInstalls));
    if (!active) {
      if (pollRef.current !== null) {
        window.clearInterval(pollRef.current);
        pollRef.current = null;
      }
      return;
    }
    if (pollRef.current === null) {
      pollRef.current = window.setInterval(() => {
        void refresh();
      }, 2000);
    }
  }, [status?.downloadState]);

  useEffect(
    () => () => {
      if (pollRef.current !== null) {
        window.clearInterval(pollRef.current);
      }
    },
    []
  );

  const runAction = async (action: () => Promise<void>) => {
    setBusy(true);
    setLoadError(null);
    try {
      await action();
      await refresh();
    } catch (err) {
      const message = err instanceof Error ? err.message : 'That update action failed.';
      setLoadError(message);
      toast.error(message);
    } finally {
      setBusy(false);
    }
  };

  const handleOpenRelease = () => {
    const url = status?.releaseUrl;
    if (!url) {
      return;
    }
    if (NativeBridge.openExternalUrl(url)) {
      return;
    }
    window.open(url, '_blank', 'noopener,noreferrer');
  };

  const state = status?.downloadState ?? 'idle';
  const downloading = state === 'downloading' || state === 'verifying';
  const percent = status?.downloadPercent ?? 0;

  return (
    <section className="px-panel space-y-2 p-2" aria-label="App updates">
      <h2 className="font-display text-[11px]">APP UPDATES</h2>
      {status ? (
        <div className="space-y-1 text-sm">
          <p className="text-px-dim">
            Installed version{' '}
            <span className="px-tabular text-px-text">{status.currentVersion}</span>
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

      {downloading && (
        <div className="space-y-1.5">
          <p className="text-sm text-px-dim" aria-live="polite">
            {state === 'verifying'
              ? 'Verifying the downloaded file…'
              : `Downloading ${status?.latestVersion ?? ''} (${formatFileSize(
                  status?.downloadBytes ?? 0
                )}${status?.downloadTotalBytes ? ` of ${formatFileSize(status.downloadTotalBytes)}` : ''})`}
          </p>
          <div
            role="progressbar"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={percent}
            className="h-2 w-full border-2 border-px-dim/40"
          >
            <div className="h-full bg-[#7c5cff]" style={{ width: `${percent}%` }} />
          </div>
        </div>
      )}

      {state === 'downloaded' && (
        <p role="status" className="text-sm text-px-ok">
          {status?.canRequestInstalls
            ? 'Update downloaded and verified. Tap Install Update and confirm in the system dialog.'
            : 'Update downloaded and verified. Android needs your one-time permission for this app to install updates.'}
        </p>
      )}
      {state === 'installing' && (
        <p role="status" className="text-sm text-px-dim" aria-live="polite">
          Waiting for the system install confirmation. If no dialog appeared, check the
          notification shade for the update notification.
        </p>
      )}
      {state === 'installed' && (
        <p role="status" className="text-sm text-px-ok">
          Update installed. Reopen the app on the new version.
        </p>
      )}
      {status?.downloadError && <p className="text-sm text-px-dim">{status.downloadError}</p>}

      <div className="flex flex-wrap gap-2">
        <button
          type="button"
          className="px-btn text-sm"
          disabled={busy || downloading}
          onClick={() =>
            void runAction(async () => {
              setStatus(await ApiClient.checkAppUpdate());
            })
          }
        >
          {busy && !downloading ? 'Checking…' : 'Check for Updates'}
        </button>

        {status?.updateAvailable && (state === 'idle' || state === 'error') && (
          <button
            type="button"
            className="px-btn px-btn-primary text-sm"
            disabled={busy}
            onClick={() => void runAction(() => ApiClient.downloadAppUpdate())}
          >
            Download Update
            {status.apkSizeBytes > 0 ? ` (${formatFileSize(status.apkSizeBytes)})` : ''}
          </button>
        )}

        {downloading && (
          <button
            type="button"
            className="px-btn text-sm"
            disabled={busy}
            onClick={() => void runAction(() => ApiClient.cancelAppUpdateDownload())}
          >
            Cancel Download
          </button>
        )}

        {state === 'downloaded' && !status?.canRequestInstalls && (
          <button
            type="button"
            className="px-btn text-sm"
            onClick={() => NativeBridge.openUnknownSourcesSettings()}
          >
            Allow Installs for This App
          </button>
        )}

        {state === 'downloaded' && (
          <button
            type="button"
            className="px-btn px-btn-primary text-sm"
            disabled={busy || !status?.canRequestInstalls}
            onClick={() => void runAction(() => ApiClient.installAppUpdate())}
          >
            Install Update
          </button>
        )}

        {status?.releaseUrl && (
          <button type="button" className="px-btn text-sm" onClick={handleOpenRelease}>
            View Release
          </button>
        )}
      </div>
    </section>
  );
}

export function UpdatePill({ onOpen }: { onOpen: () => void }) {
  const [status, setStatus] = useState<AppUpdateStatus | null>(null);

  useEffect(() => {
    let cancelled = false;
    ApiClient.getAppUpdateStatus()
      .then(next => {
        if (!cancelled) {
          setStatus(next);
        }
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, []);

  if (!status?.updateAvailable) {
    return null;
  }
  const downloaded = status.downloadState === 'downloaded';
  return (
    <button type="button" className="px-btn px-btn-primary text-xs" onClick={onOpen}>
      {downloaded
        ? `Install update ${status.latestVersion}`
        : `Update ${status.latestVersion} available`}
    </button>
  );
}
