import { Loader2, Pause, Play, Scissors } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { ApiClient } from '../../services/apiClient';
import { formatSeconds, parseTimeToSeconds } from '../../utils/time';
import { previewStreamUrl } from '../../utils/audioSupport';
import { useEditPanel } from './LibraryEditPanel';

function probeDuration(jobId: string, onSettled: (seconds: number | null) => void): () => void {
  let cancelled = false;
  ApiClient.probeLibraryFile(jobId)
    .then(probe => {
      if (!cancelled) onSettled(probe.durationSeconds);
    })
    .catch(() => {
      if (!cancelled) onSettled(null);
    });
  return () => {
    cancelled = true;
  };
}
export function TrimPane() {
  const { record, onEdited } = useEditPanel();
  const audioRef = useRef<HTMLAudioElement | null>(null);
  const startRef = useRef<HTMLInputElement | null>(null);
  const [duration, setDuration] = useState<number | null>(null);
  const [position, setPosition] = useState(0);
  const [start, setStart] = useState('');
  const [end, setEnd] = useState('');
  const [loopSelection, setLoopSelection] = useState(true);
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [status, setStatus] = useState<string | null>(null);
  const [isProbing, setIsProbing] = useState(true);
  const [isSaving, setIsSaving] = useState(false);
  const [confirmArmed, setConfirmArmed] = useState(false);
  const [mediaNonce, setMediaNonce] = useState(0);
  const [isPlaying, setIsPlaying] = useState(false);

  const [prevJobId, setPrevJobId] = useState(record.jobId);
  useEffect(() => {
    if (record.jobId !== prevJobId) {
      setPrevJobId(record.jobId);
      setIsProbing(true);
    }
  }, [record.jobId, prevJobId]);

  useEffect(() => {
    return probeDuration(record.jobId, seconds => {
      setDuration(seconds);
      setIsProbing(false);
    });
  }, [record.jobId]);

  const parsedStart = start.trim() ? parseTimeToSeconds(start) : 0;
  const parsedEnd = end.trim() ? parseTimeToSeconds(end) : duration;
  const selectionValid =
    parsedStart !== null &&
    (end.trim() === '' || parsedEnd !== null) &&
    (parsedEnd === null || parsedStart < parsedEnd) &&
    (duration === null || parsedStart < duration) &&
    (parsedEnd === null || duration === null || parsedEnd <= duration);
  const startSecs = parsedStart ?? 0;
  const endSecs = parsedEnd;

  const handleTimeUpdate = () => {
    const audio = audioRef.current;
    if (!audio) return;
    setPosition(audio.currentTime);
    if (loopSelection && endSecs !== null && audio.currentTime >= endSecs) {
      audio.currentTime = startSecs;
    }
  };

  const seekTo = (secs: number | null) => {
    const audio = audioRef.current;
    if (!audio || secs === null) return;
    audio.currentTime = Math.max(0, secs);
    void audio.play().catch(() => {});
  };

  const setFromPosition = (which: 'start' | 'end') => {
    const value = formatSeconds(position);
    if (which === 'start') setStart(value);
    else setEnd(value);
    setFieldError(null);
    setConfirmArmed(false);
  };

  const togglePlay = () => {
    const audio = audioRef.current;
    if (!audio) {
      return;
    }
    if (audio.paused) {
      void audio.play().catch(() => {});
    } else {
      audio.pause();
    }
  };

  const handleSeek = (event: { target: { value: string } }) => {
    const audio = audioRef.current;
    const next = Number(event.target.value);
    if (!audio || Number.isNaN(next)) {
      return;
    }
    audio.currentTime = next;
    setPosition(next);
  };

  const handleApply = async () => {
    if (!selectionValid) {
      setFieldError('Check the trim bounds: start must be before end and inside the track.');
      startRef.current?.focus();
      return;
    }
    if (!start.trim() && !end.trim()) {
      setFieldError('Enter a start or end time to trim.');
      startRef.current?.focus();
      return;
    }
    if (!confirmArmed) {
      setConfirmArmed(true);
      return;
    }
    setIsSaving(true);
    setStatus(null);
    try {
      await ApiClient.trimLibraryFile(record.jobId, start.trim() || '0', end.trim());
      setStatus('Trim applied. The file was overwritten.');
      setConfirmArmed(false);
      audioRef.current?.pause();
      setStart('');
      setEnd('');
      setPosition(0);
      setMediaNonce(n => n + 1);
      setIsProbing(true);
      probeDuration(record.jobId, seconds => {
        setDuration(seconds);
        setIsProbing(false);
      });
      onEdited();
    } catch (err) {
      setFieldError(err instanceof Error ? err.message : 'Could not trim the audio file.');
    } finally {
      setIsSaving(false);
    }
  };

  const previewBase = previewStreamUrl(record.jobId, record.format);
  const previewSrc = `${previewBase}${previewBase.includes('?') ? '&' : '?'}v=${mediaNonce}`;

  return (
    <div className="space-y-2">
      <audio
        ref={audioRef}
        key={`${record.jobId}:${mediaNonce}`}
        src={previewSrc}
        preload="metadata"
        onTimeUpdate={handleTimeUpdate}
        onLoadedMetadata={e => {
          const d = e.currentTarget.duration;
          if (Number.isFinite(d)) {
            setDuration(prev => prev ?? d);
          }
        }}
        onPlay={() => setIsPlaying(true)}
        onPause={() => setIsPlaying(false)}
        className="hidden"
        aria-label={`Preview ${record.title}`}
      />

      <div className="flex items-center gap-3 border-2 border-px-line bg-px-panel-2 p-1.5">
        <button
          type="button"
          onClick={togglePlay}
          aria-label={isPlaying ? 'Pause preview' : 'Play preview'}
          aria-pressed={isPlaying}
          className="px-btn flex h-11 w-11 shrink-0 items-center justify-center !p-0"
        >
          {isPlaying ? (
            <Pause className="h-5 w-5" aria-hidden="true" />
          ) : (
            <Play className="h-5 w-5" aria-hidden="true" />
          )}
        </button>
        <span className="px-tabular w-11 shrink-0 text-center text-xs">
          {formatSeconds(position)}
        </span>
        <input
          type="range"
          min={0}
          max={duration ?? 0}
          step={0.1}
          value={position}
          onChange={handleSeek}
          disabled={duration === null}
          aria-label="Seek preview"
          className="min-w-0 flex-1 accent-[#7c5cff]"
        />
        <span className="px-tabular w-11 shrink-0 text-center text-xs text-px-dim">
          {isProbing ? '…' : duration !== null ? formatSeconds(duration) : '--:--'}
        </span>
      </div>

      <div className="flex flex-col gap-2">
        <div>
          <label
            htmlFor={`trim-start-${record.jobId}`}
            className="mb-1 block text-xs font-semibold text-px-text"
          >
            Start <span className="font-normal text-px-dim">(e.g. 0:15)</span>
          </label>
          <div className="flex gap-1.5">
            <input
              ref={startRef}
              id={`trim-start-${record.jobId}`}
              name={`trim-start-${record.jobId}`}
              type="text"
              inputMode="decimal"
              autoComplete="off"
              spellCheck={false}
              value={start}
              onChange={e => {
                setStart(e.target.value);
                setFieldError(null);
                setConfirmArmed(false);
              }}
              placeholder="0:00…"
              className="px-input h-11 min-w-0 flex-1 text-base sm:text-sm"
            />
            <button
              type="button"
              onClick={() => seekTo(parseTimeToSeconds(start))}
              className="px-btn flex min-h-11 min-w-11 shrink-0 items-center justify-center !px-2 text-xs"
              aria-label="Preview from start time"
            >
              <Play className="h-4 w-4" aria-hidden="true" />
            </button>
            <button
              type="button"
              onClick={() => setFromPosition('start')}
              className="px-btn flex min-h-11 min-w-11 shrink-0 items-center justify-center !px-2 text-xs"
              title="Use current playback position as start"
            >
              Set
            </button>
          </div>
        </div>
        <div>
          <label
            htmlFor={`trim-end-${record.jobId}`}
            className="mb-1 block text-xs font-semibold text-px-text"
          >
            End <span className="font-normal text-px-dim">(blank = keep to end)</span>
          </label>
          <div className="flex gap-1.5">
            <input
              id={`trim-end-${record.jobId}`}
              name={`trim-end-${record.jobId}`}
              type="text"
              inputMode="decimal"
              autoComplete="off"
              spellCheck={false}
              value={end}
              onChange={e => {
                setEnd(e.target.value);
                setFieldError(null);
                setConfirmArmed(false);
              }}
              placeholder="2:45…"
              className="px-input h-11 min-w-0 flex-1 text-base sm:text-sm"
            />
            <button
              type="button"
              onClick={() => seekTo(end.trim() ? parseTimeToSeconds(end) : duration)}
              className="px-btn flex min-h-11 min-w-11 shrink-0 items-center justify-center !px-2 text-xs"
              aria-label="Preview from end time"
            >
              <Play className="h-4 w-4" aria-hidden="true" />
            </button>
            <button
              type="button"
              onClick={() => setFromPosition('end')}
              className="px-btn flex min-h-11 min-w-11 shrink-0 items-center justify-center !px-2 text-xs"
              title="Use current playback position as end"
            >
              Set
            </button>
          </div>
        </div>
      </div>

      <label className="flex min-h-11 cursor-pointer items-center gap-2.5 text-sm text-px-text">
        <input
          type="checkbox"
          checked={loopSelection}
          onChange={e => setLoopSelection(e.target.checked)}
          className="h-5 w-5 shrink-0 accent-[#7c5cff]"
        />
        <span>Loop the selected region during preview</span>
      </label>

      {(start.trim() || end.trim()) && (
        <p className="px-tabular text-xs text-px-dim" role="status">
          {selectionValid
            ? `Selection: ${formatSeconds(startSecs)} to ${
                endSecs !== null ? formatSeconds(endSecs) : 'end'
              } (${formatSeconds(Math.max(0, (endSecs ?? duration ?? startSecs) - startSecs))})`
            : 'Selection is outside the track bounds.'}
        </p>
      )}

      {fieldError && (
        <p role="alert" className="border-2 border-px-err bg-px-bg p-2.5 text-sm text-px-err">
          {fieldError}
        </p>
      )}
      {status && (
        <p
          role="status"
          aria-live="polite"
          className="border-2 border-px-ok bg-px-bg p-2.5 text-sm text-px-ok"
        >
          {status}
        </p>
      )}

      <button
        type="button"
        onClick={() => void handleApply()}
        disabled={isSaving}
        className={`px-btn px-btn-primary flex min-h-12 w-full items-center justify-center gap-2 text-base font-bold ${
          confirmArmed ? '!border-px-err !bg-px-err !text-[#0b0b12]' : ''
        }`}
      >
        {isSaving ? (
          <>
            <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
            <span aria-live="polite">Trimming…</span>
          </>
        ) : (
          <>
            <Scissors className="h-4 w-4" aria-hidden="true" />
            <span>{confirmArmed ? 'Confirm trim — this overwrites the file' : 'Apply trim'}</span>
          </>
        )}
      </button>
    </div>
  );
}
