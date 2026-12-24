import { MessageKind } from '@prisma/client';

/** Largest file accepted by the media endpoint (25 MiB). */
export const MAX_MEDIA_BYTES = 25 * 1024 * 1024;

export interface SniffedMedia {
  kind: MessageKind;
  contentType: string;
  extension: string;
}

function startsWith(buffer: Buffer, bytes: number[], offset = 0): boolean {
  if (buffer.length < offset + bytes.length) return false;
  for (let i = 0; i < bytes.length; i += 1) {
    if (buffer[offset + i] !== bytes[i]) return false;
  }
  return true;
}

function ascii(buffer: Buffer, start: number, end: number): string {
  return buffer.length >= end ? buffer.subarray(start, end).toString('ascii') : '';
}

/**
 * Detects the file type from its bytes. Only an allowlist of safe media and
 * document types is accepted; client-supplied names and MIME types are ignored.
 */
export function sniffContent(buffer: Buffer): SniffedMedia | null {
  if (buffer.length === 0) return null;

  if (startsWith(buffer, [0xff, 0xd8, 0xff])) {
    return { kind: 'IMAGE', contentType: 'image/jpeg', extension: 'jpg' };
  }
  if (startsWith(buffer, [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) {
    return { kind: 'IMAGE', contentType: 'image/png', extension: 'png' };
  }
  const gif = ascii(buffer, 0, 6);
  if (gif === 'GIF87a' || gif === 'GIF89a') {
    return { kind: 'IMAGE', contentType: 'image/gif', extension: 'gif' };
  }
  if (ascii(buffer, 0, 4) === 'RIFF' && ascii(buffer, 8, 12) === 'WEBP') {
    return { kind: 'IMAGE', contentType: 'image/webp', extension: 'webp' };
  }
  if (ascii(buffer, 0, 5) === '%PDF-') {
    return { kind: 'FILE', contentType: 'application/pdf', extension: 'pdf' };
  }
  if (ascii(buffer, 0, 4) === 'OggS') {
    return { kind: 'AUDIO', contentType: 'audio/ogg', extension: 'ogg' };
  }
  if (ascii(buffer, 0, 4) === 'fLaC') {
    return { kind: 'AUDIO', contentType: 'audio/flac', extension: 'flac' };
  }
  if (startsWith(buffer, [0x1a, 0x45, 0xdf, 0xa3])) {
    return { kind: 'AUDIO', contentType: 'audio/webm', extension: 'webm' };
  }
  if (ascii(buffer, 0, 3) === 'ID3' || startsWith(buffer, [0xff, 0xfb]) || startsWith(buffer, [0xff, 0xf3])) {
    return { kind: 'AUDIO', contentType: 'audio/mpeg', extension: 'mp3' };
  }
  if (ascii(buffer, 4, 8) === 'ftyp') {
    const brand = ascii(buffer, 8, 12).trim().toLowerCase();
    if (brand.startsWith('m4a')) {
      return { kind: 'AUDIO', contentType: 'audio/mp4', extension: 'm4a' };
    }
    return { kind: 'VIDEO', contentType: 'video/mp4', extension: 'mp4' };
  }
  return null;
}

/** Keeps a printable base name for display. The path is never used for storage. */
export function sanitizeFileName(name: string | undefined, fallback: string): string {
  if (!name) return fallback;
  const base = name.split(/[\\/]/).pop() ?? '';
  const cleaned = base
    .replace(/[\u0000-\u001f\u007f]/g, '')
    .replace(/[^A-Za-z0-9._ -]/g, '_')
    .replace(/^\.+/, '')
    .trim()
    .slice(0, 100);
  return cleaned.length > 0 ? cleaned : fallback;
}
