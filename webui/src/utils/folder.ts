/**
 * Human-readable names for the library folder setting.
 * Android SAF tree URIs look like
 * content://com.android.externalstorage.documents/tree/45C3-1A04%3AMemory_%20Music
 * where the part before the colon is the storage volume and after it
 * the folder path inside that volume. The app also uses a built-in
 * internal downloads folder as the default.
 */
export function friendlyFolderName(dir: string | undefined | null): string {
  if (!dir) {
    return 'Library folder';
  }
  if (!dir.startsWith('content://')) {
    if (dir.includes('/files/downloads')) {
      return 'App downloads folder';
    }
    const parts = dir.split('/').filter(Boolean);
    return parts.length > 0 ? parts[parts.length - 1] : dir;
  }
  try {
    const decoded = decodeURIComponent(dir);
    const treePart = decoded.split('/tree/')[1] ?? decoded;
    const afterColon = treePart.includes(':')
      ? treePart.slice(treePart.lastIndexOf(':') + 1)
      : treePart;
    const segments = afterColon.split('/').filter(Boolean);
    return segments.length > 0 ? segments[segments.length - 1] : 'Library folder';
  } catch {
    return 'Library folder';
  }
}

export function friendlyFolderDetail(dir: string | undefined | null): string {
  if (!dir) {
    return '';
  }
  if (!dir.startsWith('content://')) {
    return 'App folder';
  }
  try {
    const decoded = decodeURIComponent(dir);
    const treePart = decoded.split('/tree/')[1] ?? decoded;
    const volume = treePart.includes(':') ? treePart.slice(0, treePart.indexOf(':')) : '';
    if (/^[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$/.test(volume)) {
      return 'SD card';
    }
    if (volume === 'primary') {
      return 'Internal storage';
    }
    return 'Picked folder';
  } catch {
    return 'Picked folder';
  }
}
