import { useState } from 'react';
import { ApiClient } from '../../services/apiClient';
import type { TagPatch } from '../../types';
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

  const handleSave = async (patch: TagPatch) => {
    setIsSaving(true);
    try {
      const result = await ApiClient.applyTags(record.jobId, patch);
      toast.success(result.message);
      setSavedCount(count => count + 1);
      onEdited();
    } catch (err) {
      toast.error(err instanceof Error ? err.message : 'Could not save tags.');
    } finally {
      setIsSaving(false);
    }
  };

  return (
    <div className="min-w-0 space-y-2">
      <TagEditor
        key={`${record.jobId}:${record.fileName}:${record.fileSizeBytes}:${savedCount}`}
        initialTags={{
          title: record.tags?.title || record.title,
          artist: record.tags?.artist || record.author,
          album: record.tags?.album || '',
          albumArtist: record.tags?.albumArtist || '',
          year: record.tags?.year || '',
          genre: record.tags?.genre || '',
          trackNumber: record.tags?.trackNumber || '',
          coverUrl: remoteArtwork(record.tags?.coverUrl),
          cleanDescription: record.tags?.cleanDescription ?? true,
          comment: record.tags?.comment || '',
        }}
        defaultVideoTitle={record.title}
        defaultArtist={record.author}
        defaultThumbnail={record.thumbnail}
        sourceThumbnail={record.sourceThumbnail}
        existingArtworkSrc={record.thumbnail}
        onChange={() => {}}
        onSaveToFile={handleSave}
        isSavingToFile={isSaving}
        mode="post-convert"
      />
    </div>
  );
}
