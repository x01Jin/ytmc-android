import { Loader2, Settings2 } from 'lucide-react';
import { useState } from 'react';
import { ApiClient } from '../../services/apiClient';
import type { AudioBitrate } from '../../types';
import { useEditPanel } from './LibraryEditPanel';

const FORMATS = ['mp3', 'm4a', 'opus', 'flac', 'wav'] as const;

export function AdvancedPane() {
  const { record, onEdited } = useEditPanel();
  const currentFormat = FORMATS.includes(record.format as (typeof FORMATS)[number])
    ? record.format
    : 'mp3';
  const [format, setFormat] = useState<string>(currentFormat);
  const [bitrate, setBitrate] = useState<AudioBitrate>('native');
  const [volumeBoost, setVolumeBoost] = useState(100);
  const [title, setTitle] = useState(record.title);
  const [artist, setArtist] = useState(record.author);
  const [isSaving, setIsSaving] = useState(false);
  const [confirmArmed, setConfirmArmed] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const touchesAudio =
    format !== record.format || (format === 'mp3' && bitrate !== 'native') || volumeBoost !== 100;
  const touchesName = title.trim() !== record.title || artist.trim() !== record.author;
  const dirty = touchesAudio || touchesName;

  const markDirty = () => {
    setConfirmArmed(false);
    setNotice(null);
    setError(null);
  };

  const handleApply = async () => {
    if (!dirty) return;
    if (!confirmArmed) {
      setConfirmArmed(true);
      return;
    }
    setIsSaving(true);
    try {
      const result = await ApiClient.editLibraryFile(record.jobId, {
        ...(touchesAudio
          ? {
              format,
              bitrate: format === 'mp3' ? bitrate : undefined,
              volumeBoost,
            }
          : {}),
        ...(touchesName ? { title: title.trim(), artist: artist.trim() } : {}),
      });
      setNotice(
        result && result.coverDropped
          ? 'Changes applied. Note: cover art could not be carried to the new container — audio and tags are intact.'
          : 'Changes applied. Tags and cover art are preserved across the rewrite.'
      );
      setConfirmArmed(false);
      onEdited();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not update the audio file.');
    } finally {
      setIsSaving(false);
    }
  };

  return (
    <div className="space-y-3">
      <div>
        <span className="mb-2 block text-xs font-semibold text-px-text">
          File Extension and Codec
        </span>
        <div className="grid grid-cols-3 gap-2" role="radiogroup" aria-label="File extension and codec">
          {FORMATS.map(f => {
            const selected = format === f;
            return (
              <button
                key={f}
                type="button"
                role="radio"
                aria-checked={selected}
                onClick={() => {
                  setFormat(f);
                  markDirty();
                }}
                className={`flex min-h-11 items-center justify-center border-2 px-2 text-sm font-bold transition-colors ${
                  selected
                    ? 'border-px-acc bg-px-panel-2 text-px-acc'
                    : 'border-px-line bg-px-bg text-px-text hover:border-px-dim'
                }`}
              >
                .{f}
                {f === record.format ? <span className="ml-1 text-[10px] font-normal">now</span> : null}
              </button>
            );
          })}
        </div>
        {touchesAudio && (
          <p className="mt-2 text-xs text-px-warn" role="note">
            Changing the container re-encodes the audio. Quality cannot exceed the source.
          </p>
        )}
      </div>

      {format === 'mp3' && (
        <div>
          <span className="mb-2 block text-xs font-semibold text-px-text">MP3 Bitrate</span>
          <div className="flex flex-wrap gap-2" role="radiogroup" aria-label="MP3 bitrate">
            {(
              [
                ['native', 'Native ~160k'],
                ['128k', '128k'],
                ['192k', '192k'],
                ['256k', '256k'],
                ['320k', '320k'],
              ] as [AudioBitrate, string][]
            ).map(([value, label]) => {
              const selected = bitrate === value;
              return (
                <button
                  key={value}
                  type="button"
                  role="radio"
                  aria-checked={selected}
                  onClick={() => {
                    setBitrate(value);
                    markDirty();
                  }}
                  className={`flex min-h-11 items-center justify-center border-2 px-3 text-sm font-bold transition-colors ${
                    selected
                      ? 'border-px-acc bg-px-panel-2 text-px-acc'
                      : 'border-px-line bg-px-bg text-px-text hover:border-px-dim'
                  }`}
                >
                  {label}
                </button>
              );
            })}
          </div>
        </div>
      )}

      <div className="border-t border-px-line pt-3">
        <span className="block text-xs font-semibold text-px-text">Volume gain</span>
        {volumeBoost !== 100 && (
          <p className="mt-1 text-xs text-px-dim" role="note">
            Requires re-encode. Existing tags and cover art are preserved.
          </p>
        )}
        <div className="mt-2 flex gap-2" role="radiogroup" aria-label="Volume gain">
          {[100, 125, 150].map(value => {
            const selected = volumeBoost === value;
            return (
              <button
                key={value}
                type="button"
                role="radio"
                aria-checked={selected}
                onClick={() => {
                  setVolumeBoost(value);
                  markDirty();
                }}
                className={`flex min-h-11 flex-1 items-center justify-center border-2 px-2 text-sm font-bold transition-colors ${
                  selected
                    ? 'border-px-acc bg-px-panel-2 text-px-acc'
                    : 'border-px-line bg-px-bg text-px-text hover:border-px-dim'
                }`}
              >
                {value}%
              </button>
            );
          })}
        </div>
      </div>

      <div className="grid grid-cols-1 gap-2 border-t border-px-line pt-2 sm:grid-cols-2">
        <div>
          <label
            htmlFor={`adv-title-${record.jobId}`}
            className="mb-1 block text-xs font-semibold text-px-text"
          >
            Title <span className="font-normal text-px-dim">(renames file)</span>
          </label>
          <input
            id={`adv-title-${record.jobId}`}
            name={`adv-title-${record.jobId}`}
            type="text"
            autoComplete="off"
            spellCheck={false}
            value={title}
            onChange={e => {
              setTitle(e.target.value);
              markDirty();
            }}
            placeholder="Track title…"
            className="px-input h-11 w-full text-base sm:text-sm"
          />
        </div>
        <div>
          <label
            htmlFor={`adv-artist-${record.jobId}`}
            className="mb-1 block text-xs font-semibold text-px-text"
          >
            Artist <span className="font-normal text-px-dim">(renames file)</span>
          </label>
          <input
            id={`adv-artist-${record.jobId}`}
            name={`adv-artist-${record.jobId}`}
            type="text"
            autoComplete="off"
            spellCheck={false}
            value={artist}
            onChange={e => {
              setArtist(e.target.value);
              markDirty();
            }}
            placeholder="Artist name…"
            className="px-input h-11 w-full text-base sm:text-sm"
          />
        </div>
      </div>

      {error && (
        <p role="alert" className="border-2 border-px-err bg-px-bg p-2.5 text-sm text-px-err">
          {error}
        </p>
      )}
      {notice && (
        <p
          role="status"
          aria-live="polite"
          className="border-2 border-px-ok bg-px-bg p-2.5 text-sm text-px-ok"
        >
          {notice}
        </p>
      )}

      <button
        type="button"
        onClick={() => void handleApply()}
        disabled={isSaving || !dirty}
        className={`px-btn px-btn-primary flex min-h-12 w-full items-center justify-center gap-2 text-base font-bold ${
          confirmArmed ? '!border-px-err !bg-px-err !text-[#0b0b12]' : ''
        }`}
      >
        {isSaving ? (
          <>
            <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
            <span aria-live="polite">Applying…</span>
          </>
        ) : (
          <>
            <Settings2 className="h-4 w-4" aria-hidden="true" />
            <span>{confirmArmed ? 'Confirm — this rewrites the file' : 'Apply changes'}</span>
          </>
        )}
      </button>
    </div>
  );
}
