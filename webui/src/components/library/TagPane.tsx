import { useState } from 'react';
import { ApiClient } from '../../services/apiClient';
import type { ConversionJob, TagPatch } from '../../types';
import { TagEditor } from '../TagEditor';
import { useToast } from '../Toast';
import { useEditPanel } from './LibraryEditPanel';

function remoteArtwork(value: string | undefined): string {
  return value && /^https?:\/\//i.test(value) ? value : '';
}

export function TagPane() {
  const { record, onEdited } = useEditPanel();
  const [isSaving, setIsSaving] = useState(false);
  const toast = useToast();
  const [savedCount, setSavedCount] = useState(0);
  const [lastSaved, setLastSaved] = useState<ConversionJob | null>(null);

  const handleSave = async (patch: TagPatch) => {
    setIsSaving(true);
    try {
      const result = await ApiClient.applyTags(record.jobId, patch);
      toast.success(result.message);
      setLastSaved(result.job);
      setSavedCount(count => count + 1);
      await onEdited(result.job);
    } catch (err) {
      toast.error(err instanceof Error ? err.message : 'Could not save tags.');
    } finally {
      setIsSaving(false);
    }
  };

  const savedTags = lastSaved?.tags;
  const pick = (savedValue: string | undefined, recordValue: string) =>
    savedTags ? savedValue ?? recordValue : recordValue;

  return (
    <div className="min-w-0 space-y-2">
      <TagEditor
        key={`${record.jobId}:${record.fileName}:${record.fileSizeBytes}:${savedCount}`}
        initialTags={{
          title: pick(savedTags?.title, record.tags?.title || record.title),
          artist: pick(savedTags?.artist, record.tags?.artist || record.author),
          album: pick(savedTags?.album, record.tags?.album || ''),
          albumArtist: pick(savedTags?.albumArtist, record.tags?.albumArtist || ''),
          year: pick(savedTags?.year, record.tags?.year || ''),
          genre: pick(savedTags?.genre, record.tags?.genre || ''),
          trackNumber: pick(savedTags?.trackNumber, record.tags?.trackNumber || ''),
          coverUrl: remoteArtwork(savedTags?.coverUrl ?? record.tags?.coverUrl),
          cleanDescription: savedTags?.cleanDescription ?? record.tags?.cleanDescription ?? true,
          comment: pick(savedTags?.comment, record.tags?.comment || ''),
        }}
        defaultVideoTitle={lastSaved?.title || record.title}
        defaultArtist={lastSaved?.author || record.author}
        defaultThumbnail={lastSaved?.thumbnail || record.thumbnail}
        sourceThumbnail={record.sourceThumbnail}
        existingArtworkSrc={lastSaved?.thumbnail || record.thumbnail}
        onChange={() => {}}
        onSaveToFile={handleSave}
        isSavingToFile={isSaving}
        mode="post-convert"
      />
    </div>
  );
}
