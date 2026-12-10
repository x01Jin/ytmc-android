export interface YtmcNativeBridge {
  pasteFromClipboard: () => string;
  copyToClipboard: (text: string) => boolean;
  pickDirectory: () => void;
  openExternalUrl: (url: string) => boolean;
  openUnknownSourcesSettings: () => boolean;
}

declare global {
  interface Window {
    ytmcNative?: YtmcNativeBridge;
    __ytmcPickedDirectory?: (uri: string) => void;
  }
}

/**
 * Android native bridge (MainActivity NativeBridge, added as
 * window.ytmcNative). WebView denies navigator.clipboard by default,
 * so clipboard and the SAF folder picker go through native APIs on
 * Android and fall back to web APIs on desktop browsers.
 */
export const NativeBridge = {
  pasteText(): string | null {
    try {
      const text = window.ytmcNative?.pasteFromClipboard();
      if (text) {
        return text;
      }
    } catch {}
    return null;
  },

  async copyText(text: string): Promise<boolean> {
    try {
      if (window.ytmcNative?.copyToClipboard(text)) {
        return true;
      }
    } catch {}
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      return false;
    }
  },

  pickDirectory(): boolean {
    if (window.ytmcNative?.pickDirectory) {
      window.ytmcNative.pickDirectory();
      return true;
    }
    return false;
  },

  openUnknownSourcesSettings(): boolean {
    try {
      return window.ytmcNative?.openUnknownSourcesSettings() === true;
    } catch {}
    return false;
  },

  openExternalUrl(url: string): boolean {
    try {
      if (window.ytmcNative?.openExternalUrl(url)) {
        return true;
      }
    } catch {}
    return false;
  },
};
